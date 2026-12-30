import { createClient } from "npm:@supabase/supabase-js@2";

const supabaseUrl = Deno.env.get("SUPABASE_URL")!;
const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const webhookSecret = Deno.env.get("PULSE_WEBHOOK_SECRET")!;
const serviceAccountJson = Deno.env.get("FIREBASE_SERVICE_ACCOUNT")!;

const adminDb = createClient(supabaseUrl, serviceRoleKey, {
  auth: { persistSession: false, autoRefreshToken: false },
});

let cachedAccessToken: { token: string; expiresAt: number } | null = null;

function base64Url(value: string | Uint8Array): string {
  const bytes = typeof value === "string" ? new TextEncoder().encode(value) : value;
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/g, "");
}

async function getFcmAccessToken(serviceAccount: Record<string, string>): Promise<string> {
  if (cachedAccessToken && cachedAccessToken.expiresAt > Date.now() + 60_000) {
    return cachedAccessToken.token;
  }
  const now = Math.floor(Date.now() / 1000);
  const unsignedJwt = `${base64Url(JSON.stringify({ alg: "RS256", typ: "JWT" }))}.${base64Url(JSON.stringify({
    iss: serviceAccount.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  }))}`;
  const pem = serviceAccount.private_key.replace(/-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\s/g, "");
  const keyBytes = Uint8Array.from(atob(pem), (char) => char.charCodeAt(0));
  const privateKey = await crypto.subtle.importKey(
    "pkcs8",
    keyBytes,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = new Uint8Array(await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    privateKey,
    new TextEncoder().encode(unsignedJwt),
  ));
  const assertion = `${unsignedJwt}.${base64Url(signature)}`;
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  const data = await response.json();
  if (!response.ok || !data.access_token) throw new Error("Unable to obtain Firebase OAuth access token");
  cachedAccessToken = { token: data.access_token as string, expiresAt: Date.now() + Number(data.expires_in ?? 3600) * 1000 };
  return data.access_token as string;
}

function notificationBody(message: Record<string, unknown>) {
  const type = String(message.message_type ?? "text");
  const body = String(message.body ?? "").trim();
  if (body) return body.slice(0, 180);
  switch (type) {
    case "image": return "📷 Фотография";
    case "video": return "🎬 Видео";
    case "audio": return "🎵 Аудио";
    case "voice": return "🎤 Голосовое сообщение";
    case "file": return "📎 Файл";
    default: return "Новое сообщение";
  }
}

type PushTarget = {
  token: string;
  soundEnabled: boolean;
  vibrationEnabled: boolean;
  importance: number;
  quietHours?: QuietHoursSchedule;
  notificationMasterUpdatedAtMs: number;
};

type QuietHoursSchedule = {
  enabled?: boolean;
  start_time?: string;
  end_time?: string;
  days_mask?: number;
  allow_calls?: boolean;
  allow_high_priority?: boolean;
  time_zone?: string;
};

function clockMinutes(value: unknown): number | null {
  const match = String(value ?? "").match(/^(\d{2}):(\d{2})(?::\d{2}(?:\.\d+)?)?$/);
  if (!match) return null;
  const hour = Number(match[1]);
  const minute = Number(match[2]);
  if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return null;
  return hour * 60 + minute;
}

// Monday is bit 0 and Sunday is bit 6. The saved IANA time zone keeps a
// user's schedule consistent across devices and handles daylight-saving changes.
function isWithinQuietHours(schedule: QuietHoursSchedule | undefined, now = new Date()): boolean {
  if (!schedule || schedule.enabled !== true) return false;
  const start = clockMinutes(schedule.start_time);
  const end = clockMinutes(schedule.end_time);
  if (start === null || end === null || start === end) return false;
  const mask = Number(schedule.days_mask ?? 127);
  if (!Number.isInteger(mask) || mask < 1 || mask > 127) return false;
  const timeZone = String(schedule.time_zone || "UTC");
  let parts: Record<string, string> = {};
  try {
    for (const part of new Intl.DateTimeFormat("en-US", {
      timeZone, weekday: "short", hour: "2-digit", minute: "2-digit", hourCycle: "h23",
    }).formatToParts(now)) {
      if (part.type !== "literal") parts[part.type] = part.value;
    }
  } catch {
    // Invalid/missing time zones must never accidentally suppress all push.
    return false;
  }
  const dayIndexes: Record<string, number> = { Mon: 0, Tue: 1, Wed: 2, Thu: 3, Fri: 4, Sat: 5, Sun: 6 };
  const today = dayIndexes[parts.weekday];
  const minute = Number(parts.hour) * 60 + Number(parts.minute);
  if (!Number.isInteger(today) || !Number.isFinite(minute)) return false;
  const selected = (day: number) => (mask & (1 << day)) !== 0;
  if (start < end) return selected(today) && minute >= start && minute < end;
  if (minute >= start) return selected(today);
  if (minute < end) return selected((today + 6) % 7);
  return false;
}

async function sendToTokens(
  targets: PushTarget[],
  data: Record<string, string>,
  serviceAccount: Record<string, string>,
  ttlSeconds = 3600,
) {
  if (!targets.length) return { sent: 0, invalidTokens: [] as string[] };
  const accessToken = await getFcmAccessToken(serviceAccount);
  const invalidTokens: string[] = [];
  let sent = 0;
  for (let offset = 0; offset < targets.length; offset += 100) {
    const batch = targets.slice(offset, offset + 100);
    const results = await Promise.all(batch.map(async (target) => {
      const token = target.token;
      const response = await fetch(
        `https://fcm.googleapis.com/v1/projects/${encodeURIComponent(serviceAccount.project_id)}/messages:send`,
        {
          method: "POST",
          headers: {
            authorization: `Bearer ${accessToken}`,
            "content-type": "application/json",
          },
          body: JSON.stringify({
            message: {
              token,
              data: {
                ...data,
                notification_master_enabled: "true",
                notification_master_updated_at_ms: String(target.notificationMasterUpdatedAtMs),
                sound_enabled: String(target.soundEnabled),
                vibration_enabled: String(target.vibrationEnabled),
                importance: String(target.importance),
                ...(target.quietHours ? {
                  quiet_hours_enabled: String(target.quietHours.enabled === true),
                  quiet_hours_start_time: String(target.quietHours.start_time ?? "22:00").slice(0, 5),
                  quiet_hours_end_time: String(target.quietHours.end_time ?? "07:00").slice(0, 5),
                  quiet_hours_days_mask: String(target.quietHours.days_mask ?? 127),
                  quiet_hours_allow_calls: String(target.quietHours.allow_calls !== false),
                  quiet_hours_allow_high_priority: String(target.quietHours.allow_high_priority === true),
                  quiet_hours_time_zone: String(target.quietHours.time_zone ?? "UTC"),
                } : {}),
              },
              android: {
                priority: "HIGH",
                ttl: `${ttlSeconds}s`,
              },
            },
          }),
        },
      );
      const responseBody = await response.text();
      if (response.ok) return { ok: true, token };
      if (responseBody.includes("UNREGISTERED") || responseBody.includes("registration-token-not-registered")) {
        return { ok: false, invalid: true, token };
      }
      console.error("FCM send failed", response.status, responseBody.slice(0, 250));
      return { ok: false, token };
    }));
    for (const result of results) {
      if (result.ok) sent++;
      else if ("invalid" in result && result.invalid) invalidTokens.push(String(result.token));
    }
  }
  if (invalidTokens.length) await adminDb.from("push_tokens").delete().in("token", invalidTokens);
  return { sent, invalidTokens };
}

// Preferences are account-scoped and default to enabled until the user changes them.
// This helper is intentionally server-side: webhook payloads cannot choose recipients.
async function usersWithEnabledPreference(userIds: string[], eventType: string): Promise<string[]> {
  const uniqueIds = [...new Set(userIds.filter(Boolean))];
  if (!uniqueIds.length) return [];
  const [{ data, error }, masterResult] = await Promise.all([
    adminDb.from("app_notification_preferences")
      .select("user_id,enabled")
      .in("user_id", uniqueIds)
      .eq("event_type", eventType),
    adminDb.from("user_notification_settings")
      .select("user_id,notifications_enabled")
      .in("user_id", uniqueIds),
  ]);
  if (error) throw error;
  if (masterResult.error) {
    const code = String((masterResult.error as { code?: string }).code ?? "");
    const missingRelation = code === "42P01" || code === "PGRST205";
    if (!missingRelation) throw masterResult.error;
  }
  const disabledByCategory = new Set((data ?? []).filter((row) => row.enabled === false).map((row) => String(row.user_id)));
  const disabledMaster = new Set((masterResult.data ?? [])
    .filter((row) => row.notifications_enabled === false)
    .map((row) => String(row.user_id)));
  return uniqueIds.filter((userId) => !disabledByCategory.has(userId) && !disabledMaster.has(userId));
}

async function tokensForUsers(userIds: string[], eventType: string): Promise<PushTarget[]> {
  const uniqueIds = [...new Set(userIds.filter(Boolean))];
  if (!uniqueIds.length) return [];
  const [
    { data: tokens, error: tokenError },
    { data: preferences, error: preferenceError },
    { data: schedules, error: scheduleError },
    masterResult,
  ] = await Promise.all([
    adminDb.from("push_tokens").select("user_id,token").in("user_id", uniqueIds),
    adminDb.from("app_notification_preferences")
      .select("user_id,sound_enabled,vibration_enabled,importance")
      .in("user_id", uniqueIds)
      .eq("event_type", eventType),
    adminDb.from("user_notification_quiet_hours")
      .select("user_id,enabled,start_time,end_time,days_mask,allow_calls,allow_high_priority,time_zone")
      .in("user_id", uniqueIds),
    adminDb.from("user_notification_settings")
      .select("user_id,updated_at")
      .in("user_id", uniqueIds),
  ]);
  if (tokenError) throw tokenError;
  // Older deployments can continue to send with defaults until each additive migration is applied.
  const preferenceColumnsAvailable = !preferenceError;
  if (preferenceError && !String(preferenceError.message ?? "").toLowerCase().includes("column")) {
    throw preferenceError;
  }
  if (masterResult.error) {
    const code = String((masterResult.error as { code?: string }).code ?? "");
    if (code !== "42P01" && code !== "PGRST205") throw masterResult.error;
  }
  const masterUpdatedAtByUser = new Map<string, number>();
  for (const row of masterResult.data ?? []) {
    const parsed = Date.parse(String(row.updated_at ?? ""));
    masterUpdatedAtByUser.set(String(row.user_id), Number.isFinite(parsed) ? parsed : 0);
  }
  const scheduleTableAvailable = !scheduleError;
  if (scheduleError) {
    const code = String((scheduleError as { code?: string }).code ?? "");
    if (code !== "42P01" && code !== "PGRST205") throw scheduleError;
  }
  const byUser = new Map<string, Record<string, unknown>>();
  for (const row of preferences ?? []) byUser.set(String(row.user_id), row as Record<string, unknown>);
  const schedulesByUser = new Map<string, QuietHoursSchedule>();
  if (scheduleTableAvailable) {
    for (const row of schedules ?? []) schedulesByUser.set(String(row.user_id), row as QuietHoursSchedule);
  }
  const targets: PushTarget[] = [];
  const seen = new Set<string>();
  for (const row of tokens ?? []) {
    const token = String(row.token ?? "");
    if (!token || seen.has(token)) continue;
    seen.add(token);
    const userId = String(row.user_id ?? "");
    const prefs = byUser.get(userId);
    const importance = preferenceColumnsAvailable
      ? (Number.isFinite(Number(prefs?.importance ?? 3)) ? Math.max(1, Math.min(3, Number(prefs?.importance ?? 3))) : 3)
      : 3;
    const schedule = schedulesByUser.get(userId);
    if (isWithinQuietHours(schedule)) {
      const exceptionAllowed = eventType === "incoming_call"
        ? schedule?.allow_calls === true
        : importance >= 3 && schedule?.allow_high_priority === true;
      if (!exceptionAllowed) continue;
    }
    targets.push({
      token,
      soundEnabled: preferenceColumnsAvailable ? prefs?.sound_enabled !== false : true,
      vibrationEnabled: preferenceColumnsAvailable ? prefs?.vibration_enabled !== false : true,
      importance,
      notificationMasterUpdatedAtMs: masterUpdatedAtByUser.get(userId) ?? 0,
      quietHours: scheduleTableAvailable ? (schedule ?? {
        enabled: false, start_time: "22:00", end_time: "07:00", days_mask: 127,
        allow_calls: true, allow_high_priority: false, time_zone: "UTC",
      }) : undefined,
    });
  }
  return targets;
}

Deno.serve(async (request) => {
  if (request.method !== "POST") return new Response("Method not allowed", { status: 405 });
  if (!webhookSecret || request.headers.get("x-pulse-webhook-secret") !== webhookSecret) {
    return new Response("Unauthorized", { status: 401 });
  }

  try {
    const event = await request.json();
    if (event?.type !== "INSERT" || !event?.record) return Response.json({ ignored: true });
    const record = event.record as Record<string, unknown>;
    const serviceAccount = JSON.parse(serviceAccountJson) as Record<string, string>;

    if (event.table === "call_sessions") {
      if (record.status !== "ringing" || !record.caller_id || !record.callee_id || !record.call_type) {
        return Response.json({ ignored: true });
      }
      const callerId = String(record.caller_id);
      const calleeId = String(record.callee_id);
      if (callerId === calleeId) return Response.json({ ignored: true });
      const eligibleRecipients = await usersWithEnabledPreference([calleeId], "incoming_call");
      if (!eligibleRecipients.length) return Response.json({ sent: 0, suppressed: "preference_disabled" });
      const [{ data: caller }, tokens] = await Promise.all([
        adminDb.from("profiles").select("display_name,username").eq("id", callerId).maybeSingle(),
        tokensForUsers(eligibleRecipients, "incoming_call"),
      ]);
      const callerName = String(caller?.display_name || caller?.username || "Пользователь").slice(0, 80);
      const isVideo = record.call_type === "video";
      const result = await sendToTokens(tokens, {
        event_type: "incoming_call",
        call_id: String(record.id),
        caller_id: callerId,
        call_type: isVideo ? "video" : "audio",
        title: callerName,
        body: isVideo ? "Входящий видеозвонок" : "Входящий аудиозвонок",
      }, serviceAccount, 65);
      return Response.json({ sent: result.sent, invalidTokensRemoved: result.invalidTokens.length, event: "incoming_call" });
    }

    // Social and community notifications. All recipient lists are resolved server-side
    // with the service-role client; the client never chooses arbitrary recipients.
    if (event.table === "social_post_comments" || event.table === "social_post_likes") {
      const postId = String(record.post_id ?? "");
      const actorId = String(record.author_id ?? record.user_id ?? "");
      if (!postId || !actorId) return Response.json({ ignored: true });
      const [{ data: post }, { data: actor }] = await Promise.all([
        adminDb.from("social_posts").select("author_id,body").eq("id", postId).maybeSingle(),
        adminDb.from("profiles").select("display_name,username").eq("id", actorId).maybeSingle(),
      ]);
      const recipientId = String(post?.author_id ?? "");
      if (!recipientId || recipientId === actorId) return Response.json({ sent: 0, reason: "self_event" });
      const eventType = event.table === "social_post_comments" ? "social_comment" : "social_like";
      const eligibleRecipients = await usersWithEnabledPreference([recipientId], eventType);
      if (!eligibleRecipients.length) return Response.json({ sent: 0, suppressed: "preference_disabled" });
      const tokens = await tokensForUsers(eligibleRecipients, eventType);
      const actorName = String(actor?.display_name || actor?.username || "Пользователь").slice(0, 80);
      const isComment = event.table === "social_post_comments";
      const commentBody = isComment ? String(record.body ?? "").trim().slice(0, 140) : "";
      const result = await sendToTokens(
        tokens,
        {
          event_type: eventType,
          title: isComment ? `${actorName} прокомментировал публикацию` : `${actorName} поставил отметку «Нравится»`,
          body: isComment ? (commentBody || "Новый комментарий") : String(post?.body ?? "Ваша публикация").slice(0, 140),
          post_id: postId,
        },
        serviceAccount,
        3600,
      );
      return Response.json({ sent: result.sent, event: eventType });
    }

    if (event.table === "friend_requests") {
      if (record.status !== "pending" || !record.receiver_id || !record.sender_id) return Response.json({ ignored: true });
      const receiverId = String(record.receiver_id);
      const senderId = String(record.sender_id);
      if (receiverId === senderId) return Response.json({ ignored: true });
      const eligibleRecipients = await usersWithEnabledPreference([receiverId], "friend_request");
      if (!eligibleRecipients.length) return Response.json({ sent: 0, suppressed: "preference_disabled" });
      const [{ data: sender }, tokens] = await Promise.all([
        adminDb.from("profiles").select("display_name,username").eq("id", senderId).maybeSingle(),
        tokensForUsers(eligibleRecipients, "friend_request"),
      ]);
      const senderName = String(sender?.display_name || sender?.username || "Пользователь").slice(0, 80);
      const result = await sendToTokens(
        tokens,
        { event_type: "friend_request", title: "Новая заявка в друзья", body: `${senderName} хочет добавить вас в друзья`, request_id: String(record.id ?? "") },
        serviceAccount,
        3600,
      );
      return Response.json({ sent: result.sent, event: "friend_request" });
    }

    if (event.table === "pulse_channel_messages") {
      const channelId = String(record.channel_id ?? "");
      const authorId = String(record.author_id ?? "");
      if (!channelId || !authorId) return Response.json({ ignored: true });
      const [{ data: channel }, { data: author }, { data: members, error: membersError }] = await Promise.all([
        adminDb.from("pulse_channels").select("title").eq("id", channelId).maybeSingle(),
        adminDb.from("profiles").select("display_name").eq("id", authorId).maybeSingle(),
        adminDb.from("pulse_channel_members").select("user_id").eq("channel_id", channelId).neq("user_id", authorId),
      ]);
      if (membersError) throw membersError;
      const recipientIds = (members ?? []).map((member) => String(member.user_id ?? ""));
      if (!recipientIds.length) return Response.json({ sent: 0 });
      const eligibleRecipients = await usersWithEnabledPreference(recipientIds, "channel_post");
      if (!eligibleRecipients.length) return Response.json({ sent: 0, suppressed: "preference_disabled" });
      const tokens = await tokensForUsers(eligibleRecipients, "channel_post");
      const authorName = String(author?.display_name || "Администратор").slice(0, 80);
      const result = await sendToTokens(
        tokens,
        { event_type: "channel_post", title: String(channel?.title || "Pulse — канал").slice(0, 80), body: `${authorName}: ${String(record.body ?? "Новая публикация").slice(0, 140)}`, channel_id: channelId },
        serviceAccount,
        3600,
      );
      return Response.json({ sent: result.sent, event: "channel_post" });
    }

    if (event.table !== "messages" || !record.chat_id || !record.sender_id) {
      return Response.json({ ignored: true });
    }
    const chatId = String(record.chat_id);
    const senderId = String(record.sender_id);
    // Never place plaintext message text, attachment names or message identifiers in
    // push data for an MLS/E2E-active conversation. If the state lookup fails, abort
    // this message notification rather than defaulting to an unprotected chat.
    const { data: e2eConversation, error: e2eLookupError } = await adminDb
      .from("pulse_e2e_conversations")
      .select("state")
      .eq("chat_id", chatId)
      .maybeSingle();
    if (e2eLookupError) throw e2eLookupError;
    if (String(e2eConversation?.state ?? "") === "active") {
      return Response.json({ sent: 0, suppressed: "e2e_active", event: "new_message" });
    }
    const [{ data: chat }, { data: sender }, { data: members }] = await Promise.all([
      adminDb.from("chats").select("title,type").eq("id", chatId).maybeSingle(),
      adminDb.from("profiles").select("display_name").eq("id", senderId).maybeSingle(),
      adminDb.from("chat_members").select("user_id").eq("chat_id", chatId).neq("user_id", senderId),
    ]);
    const recipientIds = (members ?? []).map((member) => String(member.user_id ?? ""));
    if (!recipientIds.length) return Response.json({ sent: 0 });

    const body = notificationBody(record);
    const title = String(chat?.title || sender?.display_name || "Pulse Messenger").slice(0, 80);
    const messageType = String(record.message_type ?? "text");
    const bodyText = String(record.body ?? "");
    const mentionedUserIds = new Set<string>();
    if (chat?.type === "group" && messageType === "text" && bodyText.trim()) {
      const mentionedUsernames = new Set(
        bodyText.split(/\s+/)
          .map((token) => token.match(/^@([a-z0-9_]{2,32})[,.!?;:]?$/i)?.[1]?.toLowerCase())
          .filter((username): username is string => Boolean(username)),
      );
      if (mentionedUsernames.size) {
        const { data: recipientProfiles, error: profilesError } = await adminDb
          .from("profiles")
          .select("id,username")
          .in("id", recipientIds);
        if (profilesError) throw profilesError;
        for (const profile of recipientProfiles ?? []) {
          const username = String(profile.username ?? "").toLowerCase();
          if (username && mentionedUsernames.has(username)) mentionedUserIds.add(String(profile.id));
        }
      }
    }

    // Per-topic preferences narrow group message push delivery. A muted topic
    // sends nothing; a mentions-only topic sends only to users explicitly named
    // in the message. Chats without topic_id keep the regular chat preference.
    let topicRecipientIds = recipientIds;
    const topicId = String(record.topic_id ?? "").trim();
    if (chat?.type === "group" && topicId) {
      const { data: topicPreferences, error: topicPreferencesError } = await adminDb
        .from("group_topic_preferences")
        .select("user_id,notification_mode")
        .eq("chat_id", chatId)
        .eq("topic_id", topicId)
        .in("user_id", recipientIds);
      if (topicPreferencesError) throw topicPreferencesError;
      const modeByUser = new Map((topicPreferences ?? []).map((row) => [
        String(row.user_id ?? ""),
        String(row.notification_mode ?? "all"),
      ]));
      topicRecipientIds = recipientIds.filter((id) => {
        const mode = modeByUser.get(id) ?? "all";
        if (mode === "muted") return false;
        if (mode === "mentions") return mentionedUserIds.has(id);
        return true;
      });
    }

    const groups = [
      { eventType: "message_mention", userIds: topicRecipientIds.filter((id) => mentionedUserIds.has(id)) },
      { eventType: "new_message", userIds: topicRecipientIds.filter((id) => !mentionedUserIds.has(id)) },
    ].filter((group) => group.userIds.length > 0);
    let totalSent = 0;
    let invalidTokensRemoved = 0;
    for (const group of groups) {
      const eligibleRecipients = await usersWithEnabledPreference(group.userIds, group.eventType);
      if (!eligibleRecipients.length) continue;
      const tokens = await tokensForUsers(eligibleRecipients, group.eventType);
      const notificationTitle = group.eventType === "message_mention" ? "Вас упомянули в группе" : title;
      const result = await sendToTokens(tokens, {
        event_type: group.eventType,
        title: notificationTitle,
        body: group.eventType === "message_mention" ? `${String(sender?.display_name || "Участник")}: ${body}`.slice(0, 180) : body,
        chat_id: chatId,
        message_id: String(record.id),
        message_type: messageType,
      }, serviceAccount, 3600);
      totalSent += result.sent;
      invalidTokensRemoved += result.invalidTokens.length;
    }
    return Response.json({ sent: totalSent, invalidTokensRemoved, mentionRecipients: mentionedUserIds.size });
  } catch (error) {
    console.error("send-push failed", error);
    return Response.json({ error: "Push delivery failed" }, { status: 500 });
  }
});
