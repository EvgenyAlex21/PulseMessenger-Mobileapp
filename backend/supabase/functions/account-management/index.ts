import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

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
  const memberships = await eqRows(admin, "chat_members", "user_id", userId);
  const chatIds = uniqueStrings(memberships.map((row) => row.chat_id));
  const chats = await inRows(admin, "chats", "id", chatIds);
  const messages = await inRows(admin, "messages", "chat_id", chatIds, MAX_ROWS_PER_TABLE);
  const messageIds = uniqueStrings(messages.map((row) => row.id));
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
    group_call_rooms: allGroupCallRooms,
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
    ...posts.filter((row) => row.media_path).map((row) => ({ bucket: "pulse-social-media", path: row.media_path, mime_type: row.media_type ?? null })),
    ...stories.map((row) => ({ bucket: "pulse-stories", path: row.media_path, mime_type: row.media_type ?? null })),
    ...ownStickers.map((row) => ({ bucket: "pulse-stickers", path: row.storage_path, file_name: row.storage_path.split("/").pop(), mime_type: row.mime_type })),
    ...(profileRows[0]?.avatar_url ? [{ bucket: "pulse-avatars", path: profileRows[0].avatar_url }] : []),
  ];
  return {
    kind: VALID_BACKUP_KIND,
    schema_version: VALID_SCHEMA_VERSION,
    exported_at: new Date().toISOString(),
    user_id: userId,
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
    for (let offset = 0; offset < 10000; offset += 1000) {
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
      if (restored.error) return json(restored, 400);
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
    console.error("account-management failed", error);
    return json({ error: "account_management_failed", message: error instanceof Error ? error.message : "unexpected_error" }, 500);
  }
});
