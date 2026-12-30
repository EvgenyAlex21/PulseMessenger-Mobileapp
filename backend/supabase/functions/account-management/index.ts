import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), {
  status,
  headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" },
});
const PAGE_SIZE = 1000;
const MAX_ROWS_PER_TABLE = 20000;
const MAX_EXPORT_RESPONSE_BYTES = 16 * 1024 * 1024;
const MAX_IN_VALUES = 100;
const VALID_BACKUP_KIND = "pulse-account-backup";
const VALID_SCHEMA_VERSION = 1;
const EXPORT_ORDER: Record<string, string[]> = {
  profiles: ["id"], chats: ["id"], chat_members: ["chat_id", "user_id"], messages: ["id"],
  message_attachments: ["id"], message_reactions: ["message_id", "user_id", "reaction"],
  message_receipts: ["message_id", "user_id"], pinned_messages: ["id"],
  chat_user_settings: ["user_id", "chat_id"], app_notifications: ["id"],
  app_notification_preferences: ["user_id", "event_type"], user_notification_quiet_hours: ["user_id"],
  user_presence: ["user_id"], user_saved_searches: ["user_id", "search_key"],
  user_recent_searches: ["user_id", "search_key"], user_blocks: ["blocker_id", "blocked_id"],
  friend_requests: ["id"], user_reports: ["id"], content_reports: ["id"], social_posts: ["id"],
  social_post_comments: ["id"], social_post_likes: ["post_id", "user_id"], social_stories: ["id"],
  social_story_views: ["story_id", "viewer_id"], pulse_channel_members: ["channel_id", "user_id"],
  pulse_channel_messages: ["id"], pulse_channels: ["id"], call_sessions: ["id"],
  group_call_rooms: ["id"], group_call_participants: ["room_id", "user_id"], group_topics: ["id"],
  group_polls: ["id"], group_events: ["id"], group_poll_votes: ["poll_id", "user_id"],
  group_event_responses: ["event_id", "user_id"], group_admin_actions: ["id"],
  group_member_restrictions: ["chat_id", "user_id"],
  group_member_permission_overrides: ["chat_id", "user_id"], group_join_requests: ["id"],
  group_invite_links: ["id"], message_attachment_search_index: ["attachment_id", "user_id", "source"],
};

function orderedQuery(query: any, table: string) {
  let ordered = query;
  for (const column of EXPORT_ORDER[table] ?? ["id"]) {
    ordered = ordered.order(column, { ascending: true });
  }
  return ordered;
}

function uniqueStrings(values: unknown[]): string[] {
  return [...new Set(values.map((value) => String(value ?? "")).filter(Boolean))];
}

async function allRows(
  admin: any,
  table: string,
  configure: (query: any) => any,
  maxRows = MAX_ROWS_PER_TABLE,
): Promise<any[]> {
  const result: any[] = [];
  for (let offset = 0; offset < maxRows; offset += PAGE_SIZE) {
    const end = Math.min(offset + PAGE_SIZE - 1, maxRows - 1);
    const { data, error } = await orderedQuery(configure(admin.from(table).select("*")), table).range(offset, end);
    if (error) throw new Error(`export_${table}: ${error.message}`);
    const page = data ?? [];
    result.push(...page);
    if (page.length < end - offset + 1) return result;
  }
  // Distinguish an exactly-maxRows table from a table that was silently truncated.
  const { data: overflow, error: overflowError } = await orderedQuery(configure(admin.from(table).select("*")), table).range(maxRows, maxRows);
  if (overflowError) throw new Error(`export_${table}: ${overflowError.message}`);
  if ((overflow ?? []).length) throw new Error(`export_limit_exceeded:${table}:${maxRows}`);
  return result;
}

async function eqRows(admin: any, table: string, column: string, value: string, maxRows?: number) {
  if (!value) return [];
  return await allRows(admin, table, (query) => query.eq(column, value), maxRows);
}

async function inRows(admin: any, table: string, column: string, values: string[], maxRows?: number) {
  const ids = uniqueStrings(values);
  const result: any[] = [];
  for (let index = 0; index < ids.length; index += MAX_IN_VALUES) {
    const slice = ids.slice(index, index + MAX_IN_VALUES);
    result.push(...await allRows(admin, table, (query) => query.in(column, slice), maxRows));
  }
  return result;
}

async function orRows(admin: any, table: string, expression: string, maxRows?: number) {
  return await allRows(admin, table, (query) => query.or(expression), maxRows);
}

function dedupeRows(rows: any[], key: string) {
  const map = new Map<string, any>();
  for (const row of rows) map.set(String(row[key]), row);
  return [...map.values()];
}

async function exportAccount(admin: any, userId: string, authUser: any) {
  const profileRows = await eqRows(admin, "profiles", "id", userId, 10);
  const ownMemberships = await eqRows(admin, "chat_members", "user_id", userId);
  const candidateChatIds = uniqueStrings(ownMemberships.map((row) => row.chat_id));
  const candidateChats = await inRows(admin, "chats", "id", candidateChatIds);
  const candidateChatById = new Map(candidateChats.map((row) => [String(row.id), row]));
  const e2eRows = candidateChatIds.length
    ? await inRows(admin, "pulse_e2e_conversations", "chat_id", candidateChatIds, 5000)
    : [];
  const activeE2eIds = new Set(e2eRows.filter((row) => row.state === "active").map((row) => String(row.chat_id)));
  // Imported encrypted MLS payloads cannot be decrypted without the original device-bound
  // identity/key packages. Exclude active MLS chats instead of exporting unreadable ciphertext.
  const chatIds = candidateChatIds.filter((id) => !activeE2eIds.has(id) && candidateChatById.get(id)?.is_backup_archive !== true);
  const chats = candidateChats.filter((row) => chatIds.includes(String(row.id)));
  // Retain participant snapshots for archive labels, but never export authentication credentials.
  const memberships = chatIds.length ? await inRows(admin, "chat_members", "chat_id", chatIds) : [];
  // View-once media and already expired/deleted messages are intentionally never included,
  // even when the exporting user was the sender.
  const messages = (await inRows(admin, "messages", "chat_id", chatIds, MAX_ROWS_PER_TABLE))
    .filter((row) => row.view_once !== true && row.deleted_at == null && (row.expires_at == null || Date.parse(row.expires_at) > Date.now()));
  const messageIds = uniqueStrings(messages.map((row) => row.id));
  const senderIds = uniqueStrings([...messages.map((row) => row.sender_id), ...memberships.map((row) => row.user_id)]);
  const senderProfiles = senderIds.length ? await inRows(admin, "profiles", "id", senderIds, 5000) : [];
  const attachments = await inRows(admin, "message_attachments", "message_id", messageIds);
  const reactions = await inRows(admin, "message_reactions", "message_id", messageIds);
  const ownReceipts = await eqRows(admin, "message_receipts", "user_id", userId);
  const ownPins = await eqRows(admin, "pinned_messages", "pinned_by", userId);
  const chatSettings = await eqRows(admin, "chat_user_settings", "user_id", userId);
  const ownStickerPacks = await eqRows(admin, "sticker_packs", "creator_id", userId);
  const ownStickerPackIds = uniqueStrings(ownStickerPacks.map((row) => row.id));
  const ownStickers = ownStickerPackIds.length
    ? await inRows(admin, "stickers", "pack_id", ownStickerPackIds)
    : [];

  const [notifications, notificationPreferences, quietHours, presence, savedSearches, recentSearches,
    blocks, friendRequests, userReports, contentReports] = await Promise.all([
    eqRows(admin, "app_notifications", "user_id", userId),
    eqRows(admin, "app_notification_preferences", "user_id", userId),
    eqRows(admin, "user_notification_quiet_hours", "user_id", userId, 10),
    eqRows(admin, "user_presence", "user_id", userId, 10),
    eqRows(admin, "user_saved_searches", "user_id", userId),
    eqRows(admin, "user_recent_searches", "user_id", userId),
    eqRows(admin, "user_blocks", "blocker_id", userId),
    orRows(admin, "friend_requests", `sender_id.eq.${userId},receiver_id.eq.${userId}`),
    eqRows(admin, "user_reports", "reporter_id", userId),
    eqRows(admin, "content_reports", "reporter_id", userId),
  ]);

  const [posts, ownComments, ownLikes, stories, storyViews, channelMemberships,
    ownChannelMessages, ownedChannels, ownCallSessions, groupCallRooms,
    groupCallParticipants, topics, polls, events, groupVotes, eventResponses,
    ownGroupActions, ownRestrictions, ownPermissionOverrides, ownJoinRequests, ownInvites,
    attachmentSearchIndex] = await Promise.all([
    eqRows(admin, "social_posts", "author_id", userId),
    eqRows(admin, "social_post_comments", "author_id", userId),
    eqRows(admin, "social_post_likes", "user_id", userId),
    eqRows(admin, "social_stories", "author_id", userId),
    eqRows(admin, "social_story_views", "viewer_id", userId),
    eqRows(admin, "pulse_channel_members", "user_id", userId),
    eqRows(admin, "pulse_channel_messages", "author_id", userId),
    eqRows(admin, "pulse_channels", "owner_id", userId),
    orRows(admin, "call_sessions", `caller_id.eq.${userId},callee_id.eq.${userId}`),
    eqRows(admin, "group_call_rooms", "created_by", userId),
    eqRows(admin, "group_call_participants", "user_id", userId),
    inRows(admin, "group_topics", "chat_id", chatIds),
    inRows(admin, "group_polls", "chat_id", chatIds),
    inRows(admin, "group_events", "chat_id", chatIds),
    eqRows(admin, "group_poll_votes", "user_id", userId),
    eqRows(admin, "group_event_responses", "user_id", userId),
    orRows(admin, "group_admin_actions", `actor_id.eq.${userId},target_id.eq.${userId}`),
    orRows(admin, "group_member_restrictions", `user_id.eq.${userId},restricted_by.eq.${userId}`),
    orRows(admin, "group_member_permission_overrides", `user_id.eq.${userId},updated_by.eq.${userId}`),
    eqRows(admin, "group_join_requests", "user_id", userId),
    eqRows(admin, "group_invite_links", "created_by", userId),
    eqRows(admin, "message_attachment_search_index", "user_id", userId),
  ]);

  const postIds = uniqueStrings(posts.map((row) => row.id));
  const ownPostComments = postIds.length ? await inRows(admin, "social_post_comments", "post_id", postIds) : [];
  const comments = dedupeRows([...ownComments, ...ownPostComments], "id");
  const ownStoryIds = uniqueStrings(stories.map((row) => row.id));
  const allStoryViewRows = [
    ...storyViews,
    ...(ownStoryIds.length ? await inRows(admin, "social_story_views", "story_id", ownStoryIds) : []),
  ];
  const storyViewMap = new Map<string, any>();
  for (const row of allStoryViewRows) storyViewMap.set(`${row.story_id}:${row.viewer_id}`, row);
  const allStoryViews = [...storyViewMap.values()];
  const channelIds = uniqueStrings([
    ...channelMemberships.map((row) => row.channel_id),
    ...ownedChannels.map((row) => row.id),
  ]);
  const channels = await inRows(admin, "pulse_channels", "id", channelIds);
  const allChannelMessages = dedupeRows([
    ...ownChannelMessages,
    ...(channelIds.length ? await inRows(admin, "pulse_channel_messages", "channel_id", channelIds) : []),
  ], "id");
  const pollIds = uniqueStrings(polls.map((row) => row.id));
  const pollOptions = await inRows(admin, "group_poll_options", "poll_id", pollIds);
  const eventIds = uniqueStrings(events.map((row) => row.id));
  const allEventResponseRows = [
    ...eventResponses,
    ...(eventIds.length ? await inRows(admin, "group_event_responses", "event_id", eventIds) : []),
  ];
  const eventResponseMap = new Map<string, any>();
  for (const row of allEventResponseRows) eventResponseMap.set(`${row.event_id}:${row.user_id}`, row);
  const allEventResponses = [...eventResponseMap.values()];

  const roomIds = uniqueStrings([
    ...groupCallRooms.map((row) => row.id),
    ...groupCallParticipants.map((row) => row.room_id),
  ]);
  const allGroupCallRooms = dedupeRows([
    ...groupCallRooms,
    ...(roomIds.length ? await inRows(admin, "group_call_rooms", "id", roomIds) : []),
  ], "id");
  const callParticipantMap = new Map<string, any>();
  for (const row of [
    ...groupCallParticipants,
    ...(roomIds.length ? await inRows(admin, "group_call_participants", "room_id", roomIds) : []),
  ]) callParticipantMap.set(`${row.room_id}:${row.user_id}`, row);
  const allGroupCallParticipants = [...callParticipantMap.values()];

  const data = {
    account: {
      id: userId,
      email: authUser?.email ?? null,
      phone: authUser?.phone ?? null,
      created_at: authUser?.created_at ?? null,
      last_sign_in_at: authUser?.last_sign_in_at ?? null,
    },
    profile: profileRows[0] ?? null,
    sender_profiles: senderProfiles,
    member_profiles: senderProfiles,
    chats,
    chat_memberships: memberships,
    messages,
    message_attachments: attachments,
    message_reactions: reactions,
    message_receipts: ownReceipts,
    pinned_messages: ownPins,
    chat_user_settings: chatSettings,
    sticker_packs: ownStickerPacks,
    stickers: ownStickers,
    notifications,
    notification_preferences: notificationPreferences,
    notification_quiet_hours: quietHours,
    presence,
    saved_searches: savedSearches,
    recent_searches: recentSearches,
    blocked_users: blocks,
    friend_requests: friendRequests,
    user_reports: userReports,
    content_reports: contentReports,
    social_posts: posts,
    social_post_comments: comments,
    social_post_likes: ownLikes,
    social_stories: stories,
    social_story_views: allStoryViews,
    channel_memberships: channelMemberships,
    channels,
    channel_messages: allChannelMessages,
    call_sessions: ownCallSessions.map(({ offer_sdp: _offer, answer_sdp: _answer, ...row }) => row),
    group_call_rooms: allGroupCallRooms.map(({ livekit_room: _livekitRoom, ...row }) => row),
    group_call_participants: allGroupCallParticipants,
    group_topics: topics,
    group_polls: polls,
    group_poll_options: pollOptions,
    group_poll_votes: groupVotes,
    group_events: events,
    group_event_responses: allEventResponses,
    group_admin_actions: ownGroupActions,
    group_member_restrictions: ownRestrictions,
    group_member_permission_overrides: ownPermissionOverrides,
    group_join_requests: ownJoinRequests,
    group_invite_links: ownInvites.map(({ code_hash: _hash, ...row }) => row),
    attachment_search_index: attachmentSearchIndex,
  };

  const mediaManifest = [
    ...attachments.map((row) => ({ bucket: "pulse-media", path: row.storage_path, file_name: row.file_name, mime_type: row.mime_type, size_bytes: row.size_bytes })),
    ...posts.filter((row) => row.media_path).map((row) => ({ bucket: row.storage_bucket === "pulse-social-media-v2" ? row.storage_bucket : "pulse-social-media", path: row.media_path, mime_type: row.media_type ?? null })),
    ...stories.filter((row) => row.media_path).map((row) => ({ bucket: "pulse-stories", path: row.media_path, mime_type: row.media_type ?? null })),
    ...allChannelMessages.flatMap((row) => Array.isArray(row.media_items) ? row.media_items.filter((media: any) => media?.storage_path).map((media: any) => ({ bucket: media.bucket === "pulse-channel-media" ? media.bucket : "pulse-channel-media", path: media.storage_path, file_name: media.file_name, mime_type: media.mime_type })) : row.media_path ? [{ bucket: "pulse-channel-media", path: row.media_path, file_name: row.file_name, mime_type: row.media_type }] : []),
    ...ownStickers.map((row) => ({ bucket: "pulse-stickers", path: row.storage_path, file_name: row.storage_path.split("/").pop(), mime_type: row.mime_type })),
    ...(profileRows[0]?.avatar_url ? [{ bucket: "pulse-avatars", path: profileRows[0].avatar_url }] : []),
  ];
  return {
    kind: VALID_BACKUP_KIND,
    schema_version: VALID_SCHEMA_VERSION,
    exported_at: new Date().toISOString(),
    user_id: userId,
    export_warnings: activeE2eIds.size
      ? [`${activeE2eIds.size} активных MLS/E2E чатов не включены: для их восстановления требуются исходные device identity и ключевые пакеты, которые не переносятся в этом формате.`]
      : [],
    media_note: "Медиафайлы не встраиваются в JSON-экспорт. Их storage-пути и метаданные включены; исходные файлы остаются в облачном Storage до удаления аккаунта.",
    media_manifest: mediaManifest,
    data,
  };
}

function asArray(value: unknown): any[] {
  return Array.isArray(value) ? value.slice(0, 20000) : [];
}

async function restoreAccount(admin: any, userId: string, snapshot: any) {
  if (snapshot?.kind !== VALID_BACKUP_KIND || snapshot?.schema_version !== VALID_SCHEMA_VERSION) {
    return { error: "unsupported_backup_format" };
  }
  if (snapshot?.user_id !== userId) return { error: "backup_belongs_to_another_account" };
  const data = snapshot?.data ?? {};
  const restored: Record<string, number> = {};

  // Account identity, credentials and usernames are deliberately not imported.
  const profile = data.profile;
  if (profile && typeof profile.display_name === "string") {
    const patch: Record<string, unknown> = {
      display_name: profile.display_name.trim().slice(0, 50) || "Пользователь",
      bio: typeof profile.bio === "string" ? profile.bio.slice(0, 160) : null,
    };
    if (["everyone", "friends", "nobody"].includes(String(profile.who_can_message_first))) {
      patch.who_can_message_first = profile.who_can_message_first;
    }
    if (typeof profile.allow_phone_discovery === "boolean") {
      patch.allow_phone_discovery = profile.allow_phone_discovery;
    }
    const { error } = await admin.from("profiles").update(patch).eq("id", userId);
    if (error) throw error;
    restored.profile = 1;
  }

  const presence = asArray(data.presence).find((row) => row?.user_id === userId);
  if (presence && (typeof presence.show_online_status === "boolean" || typeof presence.show_last_seen === "boolean")) {
    const presencePatch: Record<string, boolean> = {};
    if (typeof presence.show_online_status === "boolean") presencePatch.show_online_status = presence.show_online_status;
    if (typeof presence.show_last_seen === "boolean") presencePatch.show_last_seen = presence.show_last_seen;
    const { error } = await admin.from("user_presence").upsert(
      { user_id: userId, ...presencePatch },
      { onConflict: "user_id" },
    );
    if (error) throw error;
    restored.presence_privacy = 1;
  }

  const memberRows = await eqRows(admin, "chat_members", "user_id", userId);
  const memberChatIds = new Set(uniqueStrings(memberRows.map((row) => row.chat_id)));
  const safeSettings = asArray(data.chat_user_settings).filter((row) =>
    row?.user_id === userId && memberChatIds.has(String(row.chat_id))
  ).map((row) => ({
    user_id: userId,
    chat_id: String(row.chat_id),
    is_archived: Boolean(row.is_archived),
    is_favorite: Boolean(row.is_favorite),
    is_pinned: Boolean(row.is_pinned),
    folder_name: typeof row.folder_name === "string" ? row.folder_name.trim().slice(0, 32) || null : null,
  }));
  if (safeSettings.length) {
    const { error } = await admin.from("chat_user_settings").upsert(safeSettings, { onConflict: "user_id,chat_id" });
    if (error) throw error;
    restored.chat_settings = safeSettings.length;
  }

  const safeSaved = asArray(data.saved_searches).filter((row) =>
    row?.user_id === userId && /^[a-f0-9]{64}$/i.test(String(row.search_key ?? "")) &&
    typeof row.query === "string" && row.query.trim().length >= 2
  ).slice(0, 100).map((row) => ({
    user_id: userId, search_key: String(row.search_key), query: row.query.trim().slice(0, 200),
    filters: row.filters && typeof row.filters === "object" ? row.filters : {},
  }));
  if (safeSaved.length) {
    const { error } = await admin.from("user_saved_searches").upsert(safeSaved, { onConflict: "user_id,search_key" });
    if (error) throw error;
    restored.saved_searches = safeSaved.length;
  }

  const safeRecent = asArray(data.recent_searches).filter((row) =>
    row?.user_id === userId && /^[a-f0-9]{64}$/i.test(String(row.search_key ?? "")) &&
    typeof row.query === "string" && row.query.trim().length >= 2
  ).slice(0, 12).map((row) => ({
    user_id: userId, search_key: String(row.search_key), query: row.query.trim().slice(0, 200),
  }));
  if (safeRecent.length) {
    const { error } = await admin.from("user_recent_searches").upsert(safeRecent, { onConflict: "user_id,search_key" });
    if (error) throw error;
    restored.recent_searches = safeRecent.length;
  }

  const allowedEvents = new Set(["new_message", "message_mention", "incoming_call", "social_comment", "social_like", "friend_request", "channel_post"]);
  const safeNotifications = asArray(data.notification_preferences).filter((row) =>
    row?.user_id === userId && allowedEvents.has(String(row.event_type))
  ).map((row) => ({
    user_id: userId,
    event_type: String(row.event_type),
    enabled: row.enabled !== false,
    sound_enabled: row.sound_enabled !== false,
    vibration_enabled: row.vibration_enabled !== false,
    importance: [1, 2, 3].includes(Number(row.importance)) ? Number(row.importance) : 3,
  }));
  if (safeNotifications.length) {
    const { error } = await admin.from("app_notification_preferences").upsert(safeNotifications, { onConflict: "user_id,event_type" });
    if (error) throw error;
    restored.notification_preferences = safeNotifications.length;
  }

  const quiet = asArray(data.notification_quiet_hours).find((row) => row?.user_id === userId);
  const normalizeTime = (value: unknown) => {
    const match = /^(([01]\d|2[0-3]):[0-5]\d)(?::[0-5]\d(?:\.\d+)?)?$/.exec(String(value ?? ""));
    return match?.[1] ?? null;
  };
  const quietStart = normalizeTime(quiet?.start_time);
  const quietEnd = normalizeTime(quiet?.end_time);
  if (quiet && quietStart && quietEnd && quietStart !== quietEnd && Number(quiet.days_mask) >= 1 && Number(quiet.days_mask) <= 127) {
    const { error } = await admin.from("user_notification_quiet_hours").upsert({
      user_id: userId, enabled: Boolean(quiet.enabled), start_time: quietStart, end_time: quietEnd,
      days_mask: Number(quiet.days_mask), allow_calls: quiet.allow_calls !== false,
      allow_high_priority: Boolean(quiet.allow_high_priority),
      time_zone: (() => {
        const candidate = typeof quiet.time_zone === "string" ? quiet.time_zone : "UTC";
        try { new Intl.DateTimeFormat("en-US", { timeZone: candidate }); return candidate.slice(0, 80); }
        catch { return "UTC"; }
      })(),
    }, { onConflict: "user_id" });
    if (error) throw error;
    restored.notification_quiet_hours = 1;
  }

  const requestedBlocks = asArray(data.blocked_users).filter((row) =>
    row?.blocker_id === userId && typeof row.blocked_id === "string" && row.blocked_id !== userId
  );
  const blockedIds = uniqueStrings(requestedBlocks.map((row) => row.blocked_id));
  const existingBlockedUsers = blockedIds.length
    ? await inRows(admin, "profiles", "id", blockedIds, 5000)
    : [];
  const existingBlockedIds = new Set(existingBlockedUsers.map((row) => String(row.id)));
  const safeBlocks = requestedBlocks.filter((row) => existingBlockedIds.has(String(row.blocked_id)))
    .map((row) => ({ blocker_id: userId, blocked_id: row.blocked_id }));
  if (safeBlocks.length) {
    const { error } = await admin.from("user_blocks").upsert(safeBlocks, { onConflict: "blocker_id,blocked_id", ignoreDuplicates: true });
    if (error) throw error;
    restored.blocked_users = safeBlocks.length;
  }

  return { restored, note: "Персональные настройки восстановлены. Переписки и облачные вложения остаются в исходном аккаунте и не дублируются." };
}

async function transferOwnedChatsBeforeDelete(admin: any, userId: string): Promise<string[]> {
  const emptyChatIds = new Set<string>();
  const ownedChannels = await eqRows(admin, "pulse_channels", "owner_id", userId);
  for (const channel of ownedChannels) {
    const { data: nextMember, error: memberError } = await admin.from("pulse_channel_members")
      .select("user_id,role,joined_at")
      .eq("channel_id", channel.id)
      .neq("user_id", userId)
      .order("role", { ascending: true })
      .order("joined_at", { ascending: true })
      .limit(1)
      .maybeSingle();
    if (memberError) throw new Error(`channel_owner_transfer_lookup: ${memberError.message}`);
    if (nextMember?.user_id) {
      const { error: channelError } = await admin.from("pulse_channels")
        .update({ owner_id: nextMember.user_id }).eq("id", channel.id);
      if (channelError) throw new Error(`channel_owner_transfer_failed: ${channelError.message}`);
      const { error: membershipError } = await admin.from("pulse_channel_members")
        .update({ role: "owner" }).eq("channel_id", channel.id).eq("user_id", nextMember.user_id);
      if (membershipError) throw new Error(`channel_role_transfer_failed: ${membershipError.message}`);
    } else {
      const { error } = await admin.from("pulse_channels").delete().eq("id", channel.id);
      if (error) throw new Error(`empty_channel_cleanup_failed: ${error.message}`);
    }
  }

  const memberships = await eqRows(admin, "chat_members", "user_id", userId);
  for (const membership of memberships.filter((row) => row.role === "owner")) {
    const { data: existingOwner, error: existingOwnerError } = await admin.from("chat_members")
      .select("user_id")
      .eq("chat_id", membership.chat_id)
      .eq("role", "owner")
      .neq("user_id", userId)
      .limit(1)
      .maybeSingle();
    if (existingOwnerError) throw new Error(`owner_transfer_lookup: ${existingOwnerError.message}`);
    if (existingOwner?.user_id) continue;
    const { data: nextOwner, error: ownerError } = await admin.from("chat_members")
      .select("user_id,role,joined_at")
      .eq("chat_id", membership.chat_id)
      .neq("user_id", userId)
      .order("role", { ascending: true })
      .order("joined_at", { ascending: true })
      .limit(1)
      .maybeSingle();
    if (ownerError) throw new Error(`owner_transfer_lookup: ${ownerError.message}`);
    if (nextOwner?.user_id) {
      const { error } = await admin.from("chat_members")
        .update({ role: "owner" })
        .eq("chat_id", membership.chat_id)
        .eq("user_id", nextOwner.user_id);
      if (error) throw new Error(`owner_transfer_failed: ${error.message}`);
    } else {
      emptyChatIds.add(String(membership.chat_id));
    }
  }

  // Find orphaned personal conversations that had no surviving participant,
  // including legacy one-member chats whose only member was not an owner.
  for (const chatId of uniqueStrings(memberships.map((row) => row.chat_id))) {
    const { data: survivor, error: survivorError } = await admin.from("chat_members")
      .select("user_id").eq("chat_id", chatId).neq("user_id", userId).limit(1).maybeSingle();
    if (survivorError) throw new Error(`chat_survivor_lookup: ${survivorError.message}`);
    if (!survivor?.user_id) emptyChatIds.add(chatId);
  }
  return [...emptyChatIds];
}

async function removeUserStorage(admin: any, userId: string, emptyChatIds: string[]) {
  // Message attachments are deliberately retained: messages in shared chats survive
  // account deletion with sender_id = NULL, so their media must remain readable too.
  const [postRows, storyRows] = await Promise.all([
    eqRows(admin, "social_posts", "author_id", userId),
    eqRows(admin, "social_stories", "author_id", userId),
  ]);
  const postPaths = uniqueStrings(postRows.map((row) => row.media_path));
  const storyPaths = uniqueStrings(storyRows.map((row) => row.media_path));
  const emptyChatMessages = emptyChatIds.length
    ? await inRows(admin, "messages", "chat_id", emptyChatIds)
    : [];
  const emptyChatMessageIds = uniqueStrings(emptyChatMessages.map((row) => row.id));
  const emptyChatAttachments = emptyChatMessageIds.length
    ? await inRows(admin, "message_attachments", "message_id", emptyChatMessageIds)
    : [];
  const emptyChatMediaPaths = uniqueStrings(emptyChatAttachments.map((row) => row.storage_path));

  const { data: bucketRows, error: bucketError } = await admin.storage.listBuckets();
  if (bucketError) throw new Error(`storage_list_buckets: ${bucketError.message}`);
  const availableBuckets = new Set((bucketRows ?? []).map((bucket: any) => String(bucket.name ?? bucket.id)));
  const grouped = new Map<string, Set<string>>();
  const addPaths = (bucket: string, paths: string[]) => {
    if (!availableBuckets.has(bucket)) {
      if (paths.length) throw new Error(`storage_bucket_missing:${bucket}`);
      return;
    }
    if (!grouped.has(bucket)) grouped.set(bucket, new Set());
    for (const path of paths) grouped.get(bucket)!.add(path);
  };
  addPaths("pulse-social-media", postPaths);
  addPaths("pulse-stories", storyPaths);
  addPaths("pulse-media", emptyChatMediaPaths);

  // All current avatar, story and social uploads use <auth.uid>/<uuid>.<ext>.
  // Enumerate the user folder so replaced/unused avatar objects are also removed.
  for (const bucket of ["pulse-avatars", "pulse-stories", "pulse-social-media"]) {
    if (!availableBuckets.has(bucket)) continue;
    const prefixed: string[] = [];
    let completed = false;
    for (let offset = 0; offset < 12000; offset += 1000) {
      const { data, error } = await admin.storage.from(bucket).list(userId, { limit: 1000, offset });
      if (error) throw new Error(`storage_list_${bucket}: ${error.message}`);
      const page = data ?? [];
      prefixed.push(...page.filter((item: any) => item?.name && item.id).map((item: any) => `${userId}/${item.name}`));
      if (page.length < 1000) { completed = true; break; }
    }
    if (!completed) throw new Error(`storage_list_limit_exceeded:${bucket}`);
    addPaths(bucket, prefixed);
  }

  for (const [bucket, paths] of grouped.entries()) {
    const values = [...paths];
    for (let index = 0; index < values.length; index += 100) {
      const { error } = await admin.storage.from(bucket).remove(values.slice(index, index + 100));
      if (error) throw new Error(`storage_remove_${bucket}: ${error.message}`);
    }
  }
}

function chunks<T>(items: T[], size = 200): T[][] {
  const result: T[][] = [];
  for (let i = 0; i < items.length; i += size) result.push(items.slice(i, i + size));
  return result;
}

function cleanBackupText(value: unknown, max = 20000): string {
  return typeof value === "string" ? value.replace(/\u0000/g, "").slice(0, max) : "";
}

function backupDate(value: unknown): string {
  const parsed = typeof value === "string" ? Date.parse(value) : Number.NaN;
  return Number.isFinite(parsed) ? new Date(parsed).toISOString() : new Date().toISOString();
}

function safeBackupFileName(value: unknown): string {
  return cleanBackupText(value, 160).split(/[\\/]/).pop()!.replace(/[^\p{L}\p{N}._-]/gu, "_").slice(0, 100) || "attachment.bin";
}


async function abortRestoreStaging(admin: any, userId: string, restoreId: string) {
  if (!/^[0-9a-f-]{36}$/i.test(restoreId)) return { error: "invalid_restore_id" };
  const { data: job, error: jobError } = await admin.from("account_backup_restore_jobs")
    .select("status").eq("user_id", userId).eq("restore_id", restoreId).maybeSingle();
  if (jobError) throw new Error(`backup_restore_abort_job_check:${jobError.message}`);
  // Once restore processing has started, keep the staged source objects. They are required
  // for the idempotent retry/partial-archive cleanup path.
  if (job && job.status !== "completed") return { error: "restore_already_started", status: 409 };
  if (job?.status === "completed") return { deleted: 0, already_completed: true };

  const prefix = `${userId}/${restoreId}`;
  const paths: string[] = [];
  for (let offset = 0; offset < 12000; offset += 1000) {
    const { data, error } = await admin.storage.from("pulse-backup-staging").list(prefix, { limit: 1000, offset });
    if (error) throw new Error(`backup_restore_abort_storage_list:${error.message}`);
    const rows = data ?? [];
    for (const item of rows) {
      const name = String(item.name ?? "");
      if (!name || name.includes("/") || name === "." || name === ".." || name.includes("\\")) continue;
      // Do not recurse into folders: the client contract only uploads a flat restore folder.
      if (item.id != null) paths.push(`${prefix}/${name}`);
    }
    if (rows.length < 1000) break;
  }
  let deleted = 0;
  for (let offset = 0; offset < paths.length; offset += 100) {
    const batch = paths.slice(offset, offset + 100);
    const { error } = await admin.storage.from("pulse-backup-staging").remove(batch);
    if (error) throw new Error(`backup_restore_abort_storage_delete:${error.message}`);
    deleted += batch.length;
  }
  return { deleted, aborted: true };
}

/**
 * Restores a portable backup into isolated read-only archives. Source IDs and auth identities are
 * never reused. Messages keep their timestamps, display-name snapshots, reply links, reactions,
 * and attachments, while every sender is remapped to the importing account at the SQL level.
 */
async function restoreFullArchive(admin: any, userId: string, restoreId: string, snapshotPath: string, stagedInput: any) {
  if (!/^[0-9a-f-]{36}$/i.test(restoreId) || snapshotPath !== `${userId}/${restoreId}/snapshot.json` ||
      !Array.isArray(stagedInput) || stagedInput.length > 10000) {
    return { error: "invalid_restore_manifest" };
  }
  const { data: priorJob, error: priorJobError } = await admin.from("account_backup_restore_jobs")
    .select("status,result").eq("user_id", userId).eq("restore_id", restoreId).maybeSingle();
  if (priorJobError) throw new Error(`backup_restore_job_read:${priorJobError.message}`);
  if (priorJob?.status === "completed" && priorJob.result) return priorJob.result;
  const { data: restoreClaimed, error: restoreClaimError } = await admin.rpc("pulse_claim_account_backup_restore", {
    p_user_id: userId, p_restore_id: restoreId,
  });
  if (restoreClaimError) throw new Error(`backup_restore_claim:${restoreClaimError.message}`);
  if (restoreClaimed !== true) return { error: "restore_in_progress", status: 409 };

  // A retry first removes any partial archive from a previous interrupted attempt.
  const { data: partialChats, error: partialChatsError } = await admin.from("chats")
    .select("id").eq("created_by", userId).eq("backup_restore_id", restoreId).eq("is_backup_archive", true);
  if (partialChatsError) throw new Error(`backup_restore_partial_query:${partialChatsError.message}`);
  const partialIds = (partialChats ?? []).map((row: any) => String(row.id)).filter(Boolean);
  if (partialIds.length) {
    // Include orphaned Storage objects from an upload that succeeded just before an interrupted
    // database insert. Archive paths are always chatId/messageId/fileName.
    const listStorageTree = async (path: string): Promise<string[]> => {
      const found: string[] = [];
      for (let offset = 0; offset < 12000; offset += 1000) {
        const { data, error } = await admin.storage.from("pulse-media").list(path, { limit: 1000, offset });
        if (error) throw new Error(`backup_restore_storage_list:${error.message}`);
        const rows = data ?? [];
        for (const item of rows) {
          const child = `${path}/${String(item.name ?? "")}`;
          if (!item.name || String(item.name).includes("..") || String(item.name).includes("/")) continue;
          if (item.id == null) found.push(...await listStorageTree(child));
          else found.push(child);
        }
        if (rows.length < 1000) break;
      }
      return found;
    };
    const orphanAndLinkedPaths: string[] = [];
    for (const chatId of partialIds) orphanAndLinkedPaths.push(...await listStorageTree(chatId));
    for (let index = 0; index < orphanAndLinkedPaths.length; index += 100) {
      const { error } = await admin.storage.from("pulse-media").remove(orphanAndLinkedPaths.slice(index, index + 100));
      if (error) throw new Error(`backup_restore_partial_storage_cleanup:${error.message}`);
    }
    const { data: partialMessages, error: partialMessagesError } = await admin.from("messages").select("id")
      .in("chat_id", partialIds).limit(100000);
    if (partialMessagesError) throw new Error(`backup_restore_partial_messages:${partialMessagesError.message}`);
    const messageIds = (partialMessages ?? []).map((row: any) => String(row.id));
    if (messageIds.length) {
      const { data: partialAttachments, error: partialAttachmentsError } = await admin.from("message_attachments")
        .select("storage_path").in("message_id", messageIds).limit(100000);
      if (partialAttachmentsError) throw new Error(`backup_restore_partial_attachments:${partialAttachmentsError.message}`);
      const paths = (partialAttachments ?? []).map((row: any) => String(row.storage_path)).filter(Boolean);
      for (let index = 0; index < paths.length; index += 100) {
        const { error } = await admin.storage.from("pulse-media").remove(paths.slice(index, index + 100));
        if (error) throw new Error(`backup_restore_partial_media_cleanup:${error.message}`);
      }
    }
    const { error: deletePartialError } = await admin.from("chats").delete().in("id", partialIds);
    if (deletePartialError) throw new Error(`backup_restore_partial_cleanup:${deletePartialError.message}`);
  }
  const { data: snapshotBlob, error: snapshotError } = await admin.storage.from("pulse-backup-staging").download(snapshotPath);
  if (snapshotError || !snapshotBlob) throw new Error(`backup_snapshot_download:${snapshotError?.message ?? "missing"}`);
  if (snapshotBlob.size > 16 * 1024 * 1024) throw new Error("backup_snapshot_too_large");
  const snapshot = JSON.parse(await snapshotBlob.text());
  if (snapshot?.kind !== VALID_BACKUP_KIND || snapshot?.schema_version !== VALID_SCHEMA_VERSION || !snapshot?.user_id) {
    const { error: markFailedError } = await admin.from("account_backup_restore_jobs").update({
      status: "failed", error_code: "unsupported_backup_format", updated_at: new Date().toISOString(),
    }).eq("user_id", userId).eq("restore_id", restoreId);
    if (markFailedError) throw new Error(`backup_restore_mark_failed:${markFailedError.message}`);
    return { error: "unsupported_backup_format", status: 400 };
  }
  const data = snapshot.data ?? {};
  const mediaRows = stagedInput.map((row: any) => {
    const bucket = String(row?.bucket ?? "");
    const sourcePath = String(row?.source_path ?? "");
    const stagingPath = String(row?.staging_path ?? "");
    if (!new Set(["pulse-media", "pulse-social-media", "pulse-social-media-v2", "pulse-channel-media", "pulse-stories", "pulse-avatars", "pulse-stickers"]).has(bucket) ||
        !sourcePath || sourcePath.startsWith("/") || sourcePath.includes("\\") ||
        sourcePath.split("/").some((part: string) => !part || part === "." || part === "..") ||
        stagingPath.split("/").length !== 3 || !stagingPath.startsWith(`${userId}/${restoreId}/`) ||
        stagingPath.includes("..") || stagingPath.includes("\\")) {
      throw new Error("invalid_staged_media_path");
    }
    const size = Number(row.size_bytes ?? 0);
    const sha256 = String(row.sha256 ?? "").toLowerCase();
    if (!Number.isSafeInteger(size) || size <= 0 || size > 32 * 1024 * 1024 || !/^[a-f0-9]{64}$/.test(sha256)) {
      throw new Error("invalid_staged_media_integrity");
    }
    return { bucket, sourcePath, stagingPath, fileName: safeBackupFileName(row.file_name), mimeType: cleanBackupText(row.mime_type, 120) || "application/octet-stream", size, sha256 };
  });
  const stagedPaths = mediaRows.map((row: any) => row.stagingPath);
  if (new Set(stagedPaths).size !== stagedPaths.length) throw new Error("duplicate_staged_media_path");
  const stagedByKey = new Map<string, any>();
  for (const row of mediaRows) {
    const key = `${row.bucket}/${row.sourcePath}`;
    if (stagedByKey.has(key)) throw new Error("duplicate_staged_media_source");
    stagedByKey.set(key, row);
  }
  // Reject files that are not referenced by the signed-in user's submitted restore manifest.
  const stagingPrefix = `${userId}/${restoreId}`;
  const actualStagingPaths: string[] = [];
  for (let offset = 0; offset < 12000; offset += 1000) {
    const { data: listed, error: listError } = await admin.storage.from("pulse-backup-staging")
      .list(stagingPrefix, { limit: 1000, offset });
    if (listError) throw new Error(`backup_staging_inventory:${listError.message}`);
    const rows = listed ?? [];
    for (const item of rows) {
      const name = String(item.name ?? "");
      if (!name || name.includes("/") || name.includes("\\") || name === "." || name === "..") continue;
      if (item.id != null) actualStagingPaths.push(`${stagingPrefix}/${name}`);
    }
    if (rows.length < 1000) break;
  }
  const expectedStagingPaths = new Set([snapshotPath, ...stagedPaths]);
  if (actualStagingPaths.length !== expectedStagingPaths.size ||
      actualStagingPaths.some((path) => !expectedStagingPaths.has(path))) {
    throw new Error("backup_staging_manifest_mismatch");
  }
  const uploaded = new Map<string, string>();
  const counts = { chats: 0, messages: 0, attachments: 0, socialItems: 0, calls: 0, skippedViewOnce: 0, missingMedia: 0 };
  const sourceChats = asArray(data.chats).slice(0, 5000);
  const sourceMemberships = asArray(data.chat_memberships);
  const profiles = new Map<string, string>(asArray(data.sender_profiles ?? data.member_profiles)
    .map((row: any) => [String(row.id), cleanBackupText(row.display_name, 80) || "Участник"] as [string, string]));
  const membersByChat = new Map<string, any[]>();
  for (const member of sourceMemberships) {
    const chatId = String(member.chat_id ?? "");
    if (!membersByChat.has(chatId)) membersByChat.set(chatId, []);
    membersByChat.get(chatId)!.push({ name: profiles.get(String(member.user_id)) ?? "Участник", role: cleanBackupText(member.role, 20) || "member" });
  }
  const chatMap = new Map<string, string>();
  const createArchiveChat = async (sourceId: string, title: string) => {
    if (sourceId && chatMap.has(sourceId)) return chatMap.get(sourceId)!;
    const memberLabels = sourceId ? (membersByChat.get(sourceId) ?? []).slice(0, 200) : [];
    const insert = {
      type: "group", title: `Архив • ${cleanBackupText(title, 80) || "История чата"}`.slice(0, 120),
      created_by: userId, created_at: new Date().toISOString(), is_backup_archive: true,
      backup_restore_id: restoreId, backup_source_chat_id: sourceId || null,
      archived_member_labels: memberLabels,
    };
    const { data: chat, error } = await admin.from("chats").insert(insert).select("id").single();
    if (error || !chat?.id) throw new Error(`archive_chat_create:${error?.message ?? "missing_id"}`);
    const newId = String(chat.id);
    const { error: memberError } = await admin.from("chat_members").insert({ chat_id: newId, user_id: userId, role: "owner" });
    if (memberError) throw new Error(`archive_chat_member:${memberError.message}`);
    if (sourceId) chatMap.set(sourceId, newId);
    counts.chats++;
    return newId;
  };
  for (const chat of sourceChats) {
    const oldId = String(chat.id ?? "");
    if (!oldId) continue;
    await createArchiveChat(oldId, String(chat.title ?? chat.type ?? "Чат"));
  }
  const messages = asArray(data.messages).filter((row: any) => {
    if (row?.view_once === true) { counts.skippedViewOnce++; return false; }
    return row?.deleted_at == null;
  }).slice(0, 100000);
  const messageIdMap = new Map<string, string>();
  for (const row of messages) messageIdMap.set(String(row.id), crypto.randomUUID());
  const attachmentsByMessage = new Map<string, any[]>();
  for (const row of asArray(data.message_attachments)) {
    const messageId = String(row.message_id ?? "");
    if (!attachmentsByMessage.has(messageId)) attachmentsByMessage.set(messageId, []);
    attachmentsByMessage.get(messageId)!.push(row);
  }
  const reactionsByMessage = new Map<string, any[]>();
  for (const row of asArray(data.message_reactions)) {
    const messageId = String(row.message_id ?? "");
    if (!reactionsByMessage.has(messageId)) reactionsByMessage.set(messageId, []);
    reactionsByMessage.get(messageId)!.push(row);
  }
  const pinnedSource = new Set(asArray(data.pinned_messages).map((row: any) => String(row.message_id)));
  const importedMessageIds = new Map<string, string>();
  const attachmentInserts: any[] = [];
  const pinInserts: any[] = [];

  const ensureStorageCopy = async (bucket: string, sourcePath: string, chatId: string, messageId: string, fileName: string, mimeType: string) => {
    const key = `${bucket}/${sourcePath}`;
    const existing = uploaded.get(key);
    if (existing) return existing;
    const staged = stagedByKey.get(key);
    if (!staged) { counts.missingMedia++; return null; }
    if (staged.size <= 0 || staged.size > 32 * 1024 * 1024) throw new Error("staged_media_size_invalid");
    const { data: blob, error: downloadError } = await admin.storage.from("pulse-backup-staging").download(staged.stagingPath);
    if (downloadError || !blob) throw new Error(`staged_media_download:${downloadError?.message ?? "missing"}`);
    if (blob.size !== staged.size || blob.size > 32 * 1024 * 1024) throw new Error("staged_media_size_mismatch");
    const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", await blob.arrayBuffer()));
    const actualHash = [...digest].map((byte) => byte.toString(16).padStart(2, "0")).join("");
    if (actualHash !== staged.sha256) throw new Error("staged_media_hash_mismatch");
    const destination = `${chatId}/${messageId}/${safeBackupFileName(fileName || staged.fileName)}`;
    const { error: uploadError } = await admin.storage.from("pulse-media").upload(destination, blob, { contentType: mimeType || staged.mimeType, upsert: false });
    if (uploadError) throw new Error(`archive_media_upload:${uploadError.message}`);
    uploaded.set(key, destination);
    return destination;
  };

  const insertArchivedRows = async (rows: any[]) => {
    for (const batch of chunks(rows, 200)) {
      const { error } = await admin.from("messages").insert(batch);
      if (error) throw new Error(`archive_messages_insert:${error.message}`);
      counts.messages += batch.length;
    }
  };

  // First create messages with remapped IDs, then create attachment links and reply references.
  const messageRows: any[] = [];
  for (const row of messages) {
    const sourceChat = String(row.chat_id ?? "");
    let targetChat = chatMap.get(sourceChat);
    if (!targetChat) targetChat = await createArchiveChat(sourceChat, "Импортированная история");
    const newId = messageIdMap.get(String(row.id))!;
    importedMessageIds.set(String(row.id), newId);
    const allowedType = new Set(["text", "image", "video", "audio", "file", "voice", "system"]);
    const sourceType = String(row.message_type ?? "text");
    const type = allowedType.has(sourceType) ? sourceType : "text";
    let body = cleanBackupText(row.body, 20000);
    const attachments = attachmentsByMessage.get(String(row.id)) ?? [];
    if (!body && !["image", "video", "audio", "file", "voice", "system"].includes(type)) body = "[Пустое сообщение]";
    if (!body && attachments.length === 0) body = "[Вложение отсутствует в резервной копии]";
    const reactionRows = reactionsByMessage.get(String(row.id)) ?? [];
    const grouped = new Map<string, number>();
    for (const reaction of reactionRows) {
      const emoji = cleanBackupText(reaction.reaction, 16);
      if (emoji) grouped.set(emoji, (grouped.get(emoji) ?? 0) + 1);
    }
    const archivedReactions = [...grouped.entries()].map(([emoji, count]) => ({ emoji, count }));
    const senderName = profiles.get(String(row.sender_id)) ?? "Участник";
    messageRows.push({
      id: newId, chat_id: targetChat, sender_id: userId, body: body || null, message_type: type,
      reply_to: messageIdMap.get(String(row.reply_to ?? "")) ?? null,
      created_at: backupDate(row.created_at), edited_at: row.edited_at ? backupDate(row.edited_at) : null,
      archived_sender_name: senderName, archived_reactions: archivedReactions, is_archive_import: true,
    });
    if (pinnedSource.has(String(row.id))) pinInserts.push({ chat_id: targetChat, message_id: newId, pinned_by: userId });
  }
  await insertArchivedRows(messageRows);

  // Preserve call history without importing SDP, ICE candidates, room tokens or live sessions.
  // Calls are represented as inert system entries in a separate read-only archive chat.
  const oneToOneCalls = asArray(data.call_sessions).slice(0, 10000);
  const groupCalls = asArray(data.group_call_rooms).slice(0, 10000);
  const callHistoryRows: any[] = [];
  if (oneToOneCalls.length || groupCalls.length) {
    const callArchiveChat = await createArchiveChat("", "История звонков");
    const statusLabels: Record<string, string> = {
      ringing: "не завершён", accepted: "был принят", rejected: "отклонён", ended: "завершён", missed: "пропущен",
      created: "создан", active: "активен",
    };
    for (const row of oneToOneCalls) {
      const caller = String(row.caller_id ?? "");
      const peerId = caller === userId ? String(row.callee_id ?? "") : caller;
      const direction = caller === userId ? "Исходящий" : "Входящий";
      const type = row.call_type === "video" ? "видеозвонок" : "аудиозвонок";
      const peer = profiles.get(peerId) ?? "Участник";
      const rawStatus = String(row.status ?? "");
      const status = ["ringing", "accepted"].includes(rawStatus) ? "прерван при создании резервной копии" : (statusLabels[rawStatus] ?? "без статуса");
      callHistoryRows.push({
        id: crypto.randomUUID(), chat_id: callArchiveChat, sender_id: userId,
        body: `${direction} ${type} · ${peer} · ${status}`.slice(0, 500),
        message_type: "system", reply_to: null, created_at: backupDate(row.created_at), edited_at: null,
        archived_sender_name: "Pulse Messenger", archived_reactions: [], is_archive_import: true,
      });
    }
    const sourceChatTitles = new Map(asArray(data.chats).map((row: any) => [String(row.id), cleanBackupText(row.title, 80) || "Группа"]));
    const participatingRoomIds = new Set(asArray(data.group_call_participants)
      .filter((row: any) => String(row.user_id) === userId).map((row: any) => String(row.room_id)));
    for (const row of groupCalls) {
      if (!participatingRoomIds.has(String(row.id)) && String(row.created_by ?? "") !== userId) continue;
      const chatTitle = sourceChatTitles.get(String(row.chat_id)) ?? "Группа";
      const rawStatus = String(row.status ?? "");
      const status = ["created", "active"].includes(rawStatus) ? "прерван при создании резервной копии" : (statusLabels[rawStatus] ?? "без статуса");
      callHistoryRows.push({
        id: crypto.randomUUID(), chat_id: callArchiveChat, sender_id: userId,
        body: `Групповой звонок · ${chatTitle} · ${status}`.slice(0, 500),
        message_type: "system", reply_to: null, created_at: backupDate(row.started_at ?? row.created_at), edited_at: null,
        archived_sender_name: "Pulse Messenger", archived_reactions: [], is_archive_import: true,
      });
    }
    callHistoryRows.sort((left, right) => Date.parse(left.created_at) - Date.parse(right.created_at));
    await insertArchivedRows(callHistoryRows);
    counts.calls = callHistoryRows.length;
  }

  for (const row of messages) {
    const newMessageId = importedMessageIds.get(String(row.id));
    const newChatId = chatMap.get(String(row.chat_id));
    if (!newMessageId || !newChatId) continue;
    for (const attachment of attachmentsByMessage.get(String(row.id)) ?? []) {
      const sourcePath = String(attachment.storage_path ?? "");
      const bucket = String(attachment.bucket_id ?? attachment.bucket ?? "pulse-media");
      if (!sourcePath) continue;
      const destination = await ensureStorageCopy(bucket, sourcePath, newChatId, newMessageId,
        safeBackupFileName(attachment.file_name), String(attachment.mime_type ?? "application/octet-stream"));
      if (!destination) continue;
      attachmentInserts.push({ message_id: newMessageId, storage_path: destination,
        file_name: safeBackupFileName(attachment.file_name), mime_type: String(attachment.mime_type ?? "application/octet-stream").slice(0,120),
        size_bytes: Math.max(0, Number(attachment.size_bytes ?? 0)) });
    }
  }
  for (const batch of chunks(attachmentInserts, 200)) {
    const { error } = await admin.from("message_attachments").insert(batch);
    if (error) throw new Error(`archive_attachments_insert:${error.message}`);
    counts.attachments += batch.length;
  }
  for (const batch of chunks(pinInserts, 200)) {
    const { error } = await admin.from("pinned_messages").insert(batch);
    if (error && !String(error.message).includes("duplicate")) throw new Error(`archive_pins_insert:${error.message}`);
  }

  // Social posts, stories and channel publications are preserved as a second read-only timeline.
  const socialRows: any[] = [];
  for (const row of asArray(data.social_posts)) socialRows.push({ kind: "Публикация", title: "", body: cleanBackupText(row.body ?? row.text ?? row.caption), created_at: row.created_at, bucket: row.storage_bucket === "pulse-social-media-v2" ? row.storage_bucket : "pulse-social-media", path: row.media_path, mimeType: row.media_type, name: profiles.get(String(row.author_id)) ?? "Автор" });
  for (const row of asArray(data.social_stories)) socialRows.push({ kind: "История", title: "", body: cleanBackupText(row.caption ?? row.text), created_at: row.created_at, bucket: "pulse-stories", path: row.media_path, mimeType: row.media_type, name: profiles.get(String(row.author_id)) ?? "Автор" });
  const channelTitle = new Map(asArray(data.channels).map((row: any) => [String(row.id), cleanBackupText(row.title, 100)]));
  for (const row of asArray(data.channel_messages)) {
    socialRows.push({ kind: `Канал: ${channelTitle.get(String(row.channel_id)) ?? "Канал"}`, body: cleanBackupText(row.body ?? row.text), created_at: row.created_at, bucket: "pulse-channel-media", path: row.media_path, mimeType: row.media_type, name: profiles.get(String(row.author_id)) ?? "Автор" });
    for (const media of Array.isArray(row.media_items) ? row.media_items : []) {
      if (media?.storage_path) socialRows.push({ kind: "Вложение канала", body: cleanBackupText(row.body ?? row.text), created_at: row.created_at, bucket: "pulse-channel-media", path: media.storage_path, mimeType: media.mime_type, fileName: media.file_name, name: profiles.get(String(row.author_id)) ?? "Автор" });
    }
  }
  for (const row of asArray(data.social_post_comments)) socialRows.push({ kind: "Комментарий к публикации", body: cleanBackupText(row.body ?? row.text), created_at: row.created_at, name: profiles.get(String(row.author_id)) ?? "Автор" });
  for (const row of asArray(data.group_topics)) socialRows.push({ kind: "Тема группы", body: cleanBackupText(row.title ?? row.name), created_at: row.created_at, name: "Система" });
  const pollOptionMap = new Map<string, string[]>();
  for (const option of asArray(data.group_poll_options)) {
    const pollId = String(option.poll_id ?? "");
    if (!pollOptionMap.has(pollId)) pollOptionMap.set(pollId, []);
    pollOptionMap.get(pollId)!.push(cleanBackupText(option.text ?? option.label ?? option.title, 160));
  }
  for (const row of asArray(data.group_polls)) socialRows.push({ kind: "Опрос", body: `${cleanBackupText(row.question)}\n${(pollOptionMap.get(String(row.id)) ?? []).map((value, index) => `${index + 1}. ${value}`).join("\n")}`, created_at: row.created_at, name: "Система" });
  for (const row of asArray(data.group_events)) socialRows.push({ kind: "Событие", body: cleanBackupText(row.title ?? row.description), created_at: row.created_at, name: "Система" });
  for (const row of asArray(data.sticker_packs)) socialRows.push({ kind: "Стикерпак", body: cleanBackupText(row.title ?? row.name), created_at: row.created_at, name: "Вы" });
  for (const row of asArray(data.stickers)) socialRows.push({ kind: "Стикер из пользовательского пака", body: cleanBackupText(row.alt_text ?? row.emoji ?? row.name), created_at: row.created_at, bucket: "pulse-stickers", path: row.storage_path, mimeType: row.mime_type, name: "Вы" });
  if (socialRows.length) {
    const socialChat = await createArchiveChat(`social-${restoreId}`, "Публикации, истории и каналы");
    const synthetic: any[] = [];
    const syntheticAttachments: any[] = [];
    for (const row of socialRows.slice(0, 20000).sort((a, b) => Date.parse(a.created_at ?? "") - Date.parse(b.created_at ?? ""))) {
      const id = crypto.randomUUID();
      let body = `[${row.kind}] ${row.name}: ${row.body || ""}`.trim().slice(0, 20000);
      const newRow: any = { id, chat_id: socialChat, sender_id: userId, body: body || `[${row.kind}]`, message_type: "text",
        created_at: backupDate(row.created_at), archived_sender_name: row.name || "Участник", archived_reactions: [], is_archive_import: true };
      synthetic.push(newRow);
      if (row.path && row.bucket) {
        const mimeType = cleanBackupText(row.mimeType, 120) || "application/octet-stream";
        const fileName = safeBackupFileName(row.fileName ?? (mimeType.startsWith("image/") ? "media.jpg" : mimeType.startsWith("video/") ? "media.mp4" : "media.bin"));
        const destination = await ensureStorageCopy(String(row.bucket), String(row.path), socialChat, id, fileName, mimeType);
        if (destination) syntheticAttachments.push({ message_id: id, storage_path: destination, file_name: fileName, mime_type: mimeType, size_bytes: 0 });
      }
    }
    await insertArchivedRows(synthetic);
    for (const batch of chunks(syntheticAttachments, 200)) {
      const { error } = await admin.from("message_attachments").insert(batch);
      if (error) throw new Error(`archive_social_media_links:${error.message}`);
      counts.attachments += batch.length;
    }
    counts.socialItems = synthetic.length;
  }

  // Remove temporary objects only after all DB rows and permanent media objects are committed.
  for (const batch of chunks(mediaRows.map((row: any) => row.stagingPath), 100)) {
    const { error } = await admin.storage.from("pulse-backup-staging").remove(batch);
    if (error) throw new Error(`backup_staging_cleanup:${error.message}`);
  }
  const { error: snapshotRemoveError } = await admin.storage.from("pulse-backup-staging").remove([snapshotPath]);
  if (snapshotRemoveError) throw new Error(`backup_snapshot_cleanup:${snapshotRemoveError.message}`);
  const result = {
    ok: true, counts,
    note: `Восстановлено ${counts.chats} архивных чатов, ${counts.messages} сообщений и ${counts.calls} записей истории звонков. ${counts.attachments} медиафайлов перенесено в хранилище нового аккаунта. Архивные копии доступны только для чтения.`,
    skipped_view_once: counts.skippedViewOnce, missing_media: counts.missingMedia,
  };
  const { error: completeError } = await admin.from("account_backup_restore_jobs").update({
    status: "completed", result, error_code: null, updated_at: new Date().toISOString()
  }).eq("user_id", userId).eq("restore_id", restoreId);
  if (completeError) throw new Error(`backup_restore_job_complete:${completeError.message}`);
  return result;
}

async function deleteEmptyChats(admin: any, userId: string, chatIds: string[]) {
  for (const chatId of chatIds) {
    const { data: survivor, error: survivorError } = await admin.from("chat_members")
      .select("user_id").eq("chat_id", chatId).neq("user_id", userId).limit(1).maybeSingle();
    if (survivorError) throw new Error(`empty_chat_recheck: ${survivorError.message}`);
    if (!survivor?.user_id) {
      const { error } = await admin.from("chats").delete().eq("id", chatId);
      if (error) throw new Error(`empty_chat_cleanup_failed: ${error.message}`);
    }
  }
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ")) return json({ error: "unauthorized" }, 401);

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
  const serviceRole = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!supabaseUrl || !anonKey || !serviceRole) return json({ error: "account_management_not_configured" }, 503);

  const userClient = createClient(supabaseUrl, anonKey, { global: { headers: { Authorization: authorization } } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(supabaseUrl, anonKey, authorization);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);
  const userId = userData.user.id;
  const admin = createClient(supabaseUrl, serviceRole, { auth: { persistSession: false, autoRefreshToken: false } });

  let body: any;
  try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const action = String(body?.action ?? "");

  try {
    if (action === "export") {
      const snapshot = await exportAccount(admin, userId, userData.user);
      const serialized = JSON.stringify(snapshot);
      const responseBytes = new TextEncoder().encode(serialized).byteLength;
      if (responseBytes > MAX_EXPORT_RESPONSE_BYTES) {
        return json({
          error: "export_too_large_for_single_response",
          message: "Метаданные экспорта превышают лимит 16 МиБ для одного ответа. Бинарные медиафайлы передаются отдельным потоковым этапом.",
          max_bytes: MAX_EXPORT_RESPONSE_BYTES,
          actual_bytes: responseBytes,
        }, 413);
      }
      return new Response(serialized, {
        status: 200,
        headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" },
      });
    }

    if (action === "restore") {
      const restored = await restoreAccount(admin, userId, body?.backup);
      if (restored.error) return json(restored, Number(restored.status ?? 400));
      return json({ ok: true, ...restored });
    }

    if (action === "abort_restore_staging") {
      const result = await abortRestoreStaging(admin, userId, String(body?.restore_id ?? ""));
      if (result.error) return json(result, Number(result.status ?? 400));
      return json({ ok: true, ...result });
    }

    if (action === "restore_full_archive") {
      const restored = await restoreFullArchive(admin, userId, String(body?.restore_id ?? ""), String(body?.snapshot_path ?? ""), body?.staged_media);
      if (restored.error) return json(restored, Number(restored.status ?? 400));
      return json({ ok: true, ...restored });
    }

    if (action === "delete") {
      if (body?.confirmation !== "DELETE") return json({ error: "confirmation_required" }, 400);
      const lastSignIn = Date.parse(userData.user.last_sign_in_at ?? "");
      if (!Number.isFinite(lastSignIn) || Date.now() - lastSignIn > 30 * 60 * 1000) {
        return json({ error: "reauthentication_required", message: "Для удаления аккаунта войдите повторно и повторите операцию в течение 30 минут." }, 403);
      }
      const emptyChatIds = await transferOwnedChatsBeforeDelete(admin, userId);
      await removeUserStorage(admin, userId, emptyChatIds);
      await deleteEmptyChats(admin, userId, emptyChatIds);
      const { error: deleteError } = await admin.auth.admin.deleteUser(userId);
      if (deleteError) throw new Error(`auth_delete_failed: ${deleteError.message}`);
      return json({ ok: true, deleted: true });
    }

    return json({ error: "unsupported_action" }, 400);
  } catch (error) {
    if (action === "restore_full_archive") {
      const restoreId = String(body?.restore_id ?? "");
      if (/^[0-9a-f-]{36}$/i.test(restoreId)) {
        await admin.from("account_backup_restore_jobs").update({
          status: "failed", error_code: "restore_interrupted", updated_at: new Date().toISOString()
        }).eq("user_id", userId).eq("restore_id", restoreId);
      }
    }
    console.error("account-management failed", error);
    return json({ error: "account_management_failed", message: error instanceof Error ? error.message : "unexpected_error" }, 500);
  }
});
