import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const MAX_BODY_BYTES = 12 * 1024 * 1024;
const MAX_CHATS = 100;
const MAX_MESSAGES = 20_000;
const MAX_MEDIA_ITEMS = 1_000;
const MAX_MEDIA_BYTES = 32 * 1024 * 1024;
const MAX_TOTAL_MEDIA_BYTES = 200 * 1024 * 1024;
const SAFE_MEDIA_TYPES = new Set([
  "application/octet-stream", "application/pdf", "application/zip", "application/rtf",
  "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
  "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
  "application/vnd.ms-powerpoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation",
  "text/plain", "text/csv", "image/jpeg", "image/png", "image/webp", "image/gif", "image/heic", "image/avif",
  "video/mp4", "video/quicktime", "video/webm", "audio/mpeg", "audio/mp4", "audio/aac", "audio/ogg", "audio/wav", "audio/x-m4a",
]);
const SOURCE_TYPES = new Set(["telegram", "whatsapp", "vk", "json"]);
const MESSAGE_TYPES = new Set(["text", "image", "video", "audio", "voice", "file", "system"]);

type StagedMedia = {
  staging_path: string;
  message_source_id: string;
  file_name: string;
  mime_type: string;
  size_bytes: number;
};
type ImportedMessage = {
  source_id: string;
  sender_name: string;
  body: string | null;
  message_type: string;
  created_at: string;
  reply_to_source_id?: string | null;
  reactions?: unknown[];
  has_media?: boolean;
};
type ImportedChat = {
  source_chat_id: string;
  title: string;
  members?: string[];
  messages: ImportedMessage[];
};

function json(status: number, body: Record<string, unknown>) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
}
function isUuid(value: unknown): value is string {
  return typeof value === "string" && /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}
function boundedText(value: unknown, max: number, fallback = ""): string {
  return typeof value === "string" ? value.replace(/\u0000/g, "").slice(0, max) : fallback;
}
function safeFileName(value: string): string {
  const name = value.split(/[\\/]/).pop()?.replace(/[^A-Za-z0-9._-]/g, "_").slice(0, 100) ?? "attachment.bin";
  return name || "attachment.bin";
}
function safeTimestamp(value: unknown): string | null {
  if (typeof value !== "string" || !value.trim()) return null;
  const epoch = Date.parse(value);
  if (!Number.isFinite(epoch) || epoch < Date.UTC(1970, 0, 1) || epoch > Date.now() + 24 * 60 * 60 * 1000) return null;
  return new Date(epoch).toISOString();
}
function validateChats(input: unknown): { chats: ImportedChat[]; totalMessages: number } | null {
  if (!Array.isArray(input) || input.length < 1 || input.length > MAX_CHATS) return null;
  const chats: ImportedChat[] = [];
  let totalMessages = 0;
  const globalSourceChatIds = new Set<string>();
  for (const raw of input) {
    if (!raw || typeof raw !== "object" || Array.isArray(raw)) return null;
    const row = raw as Record<string, unknown>;
    const sourceChatId = boundedText(row.source_chat_id, 200).trim();
    const title = boundedText(row.title, 100, "Импортированный чат").trim() || "Импортированный чат";
    if (!sourceChatId || globalSourceChatIds.has(sourceChatId) || !Array.isArray(row.messages) || row.messages.length < 1) return null;
    globalSourceChatIds.add(sourceChatId);
    const members = Array.isArray(row.members)
      ? [...new Set(row.members.filter((x): x is string => typeof x === "string").map((x) => boundedText(x, 80).trim()).filter(Boolean))].slice(0, 200)
      : [];
    const seenMessageIds = new Set<string>();
    const messages: ImportedMessage[] = [];
    for (const rawMessage of row.messages) {
      if (!rawMessage || typeof rawMessage !== "object" || Array.isArray(rawMessage)) return null;
      const message = rawMessage as Record<string, unknown>;
      const sourceId = boundedText(message.source_id, 200).trim();
      const type = boundedText(message.message_type, 16, "text").toLowerCase();
      const hasMedia = message.has_media === true;
      const body = message.body === null ? null : boundedText(message.body, 20_000);
      const createdAt = safeTimestamp(message.created_at);
      if (!sourceId || seenMessageIds.has(sourceId) || !MESSAGE_TYPES.has(type) || !createdAt || (type === "text" && !body?.trim())) return null;
      if (body && body.length > 20_000) return null;
      seenMessageIds.add(sourceId);
      const reactions = Array.isArray(message.reactions) ? message.reactions.slice(0, 100).map((reaction) => {
        if (!reaction || typeof reaction !== "object" || Array.isArray(reaction)) return null;
        const item = reaction as Record<string, unknown>;
        const emoji = boundedText(item.emoji, 32).trim();
        const count = Number(item.count);
        if (!emoji || !Number.isInteger(count) || count < 0 || count > 100_000) return null;
        return { emoji, count };
      }) : [];
      if (reactions.some((x) => x === null)) return null;
      messages.push({
        source_id: sourceId,
        sender_name: boundedText(message.sender_name, 80, "Участник").trim() || "Участник",
        body,
        message_type: type,
        created_at: createdAt,
        reply_to_source_id: typeof message.reply_to_source_id === "string" ? boundedText(message.reply_to_source_id, 200) : null,
        reactions: reactions as unknown[],
        has_media: hasMedia,
      });
      totalMessages += 1;
      if (totalMessages > MAX_MESSAGES) return null;
    }
    chats.push({ source_chat_id: sourceChatId, title, members, messages });
  }
  return { chats, totalMessages };
}

async function cleanupImport(admin: ReturnType<typeof createClient>, userId: string, jobId: string) {
  const { data: oldChats, error: chatError } = await admin.from("chats")
    .select("id").eq("created_by", userId).eq("import_job_id", jobId).eq("is_backup_archive", true);
  if (chatError) throw chatError;
  const ids = (oldChats ?? []).map((r: { id: string }) => r.id);
  if (ids.length) {
    const { data: oldMessages, error: messageError } = await admin.from("messages").select("id")
      .in("chat_id", ids).limit(25_000);
    if (messageError) throw messageError;
    const messageIds = (oldMessages ?? []).map((r: { id: string }) => r.id);
    if (messageIds.length) {
      const { data: attachments, error: attachmentError } = await admin.from("message_attachments")
        .select("storage_path").in("message_id", messageIds).limit(25_000);
      if (attachmentError) throw attachmentError;
      const paths = (attachments ?? []).map((r: { storage_path: string }) => r.storage_path).filter(Boolean);
      for (let i = 0; i < paths.length; i += 100) {
        const { error } = await admin.storage.from("pulse-media").remove(paths.slice(i, i + 100));
        if (error) throw error;
      }
    }
    const { error: deleteError } = await admin.from("chats").delete().in("id", ids).eq("created_by", userId);
    if (deleteError) throw deleteError;
  }
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json(405, { error: "method_not_allowed" });
  const authorization = req.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(authorization)) return json(401, { error: "unauthorized" });
  const contentLength = Number(req.headers.get("content-length") ?? "0");
  if (contentLength > MAX_BODY_BYTES) return json(413, { error: "payload_too_large" });
  const rawBody = await req.text();
  if (new TextEncoder().encode(rawBody).byteLength > MAX_BODY_BYTES) return json(413, { error: "payload_too_large" });
  let payload: Record<string, unknown>;
  try { payload = JSON.parse(rawBody); } catch { return json(400, { error: "invalid_json" }); }

  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const serviceRole = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!supabaseUrl || !anonKey || !serviceRole) return json(503, { error: "server_not_configured" });
  const userClient = createClient(supabaseUrl, anonKey, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json(401, { error: "unauthorized" });
  const mfa = await requireAal2WhenEnrolled(supabaseUrl, anonKey, authorization);
  if (!mfa.allowed) return json(mfa.status, { error: mfa.error });

  const jobId = payload.job_id;
  const source = payload.source;
  if (!isUuid(jobId) || typeof source !== "string" || !SOURCE_TYPES.has(source)) return json(400, { error: "invalid_import_request" });
  const validated = validateChats(payload.chats);
  if (!validated) return json(400, { error: "invalid_import_payload" });
  const stagedRows = payload.staged_media;
  if (!Array.isArray(stagedRows) || stagedRows.length > MAX_MEDIA_ITEMS) return json(400, { error: "invalid_staged_media" });
  const stagedMedia: StagedMedia[] = [];
  const stagedKeys = new Set<string>();
  let stagedBytes = 0;
  const expectedMediaKeys = new Set<string>();
  for (const chat of validated.chats) {
    for (const message of chat.messages) {
      if (message.has_media) expectedMediaKeys.add(`${chat.source_chat_id}::${message.source_id}`);
    }
  }
  for (const raw of stagedRows) {
    if (!raw || typeof raw !== "object" || Array.isArray(raw)) return json(400, { error: "invalid_staged_media" });
    const item = raw as Record<string, unknown>;
    const stagingPath = boundedText(item.staging_path, 512);
    const sourceMessage = boundedText(item.message_source_id, 420);
    const fileName = safeFileName(boundedText(item.file_name, 160, "attachment.bin"));
    const mimeType = boundedText(item.mime_type, 120, "application/octet-stream");
    const size = Number(item.size_bytes);
    const expectedPrefix = `${userData.user.id}/${jobId}/`;
    if (!stagingPath.startsWith(expectedPrefix) || stagingPath.includes("..") || !sourceMessage || stagedKeys.has(sourceMessage) ||
      !expectedMediaKeys.has(sourceMessage) || !Number.isSafeInteger(size) || size < 1 || size > MAX_MEDIA_BYTES ||
      !SAFE_MEDIA_TYPES.has(mimeType.toLowerCase())) {
      return json(400, { error: "invalid_staged_media" });
    }
    stagedBytes += size;
    if (stagedBytes > MAX_TOTAL_MEDIA_BYTES) return json(413, { error: "import_media_total_too_large" });
    stagedKeys.add(sourceMessage);
    stagedMedia.push({ staging_path: stagingPath, message_source_id: sourceMessage, file_name: fileName, mime_type: mimeType, size_bytes: size });
  }

  const admin = createClient(supabaseUrl, serviceRole, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: existing, error: existingError } = await admin.from("history_import_jobs").select("user_id,source,status,result")
    .eq("id", jobId).maybeSingle();
  if (existingError) return json(500, { error: "import_state_unavailable" });
  if (existing && existing.user_id !== userData.user.id) return json(404, { error: "import_not_found" });
  if (existing && existing.source !== source) return json(409, { error: "import_job_source_mismatch" });
  if (existing?.status === "completed" && existing.result) return json(200, existing.result as Record<string, unknown>);
  if (!existing) {
    const { error: jobCreateError } = await admin.from("history_import_jobs").insert({
      id: jobId, user_id: userData.user.id, source, status: "started", updated_at: new Date().toISOString(),
    });
    if (jobCreateError && String((jobCreateError as { code?: string }).code ?? "") !== "23505") {
      return json(500, { error: "import_job_create_failed" });
    }
  }
  const leaseToken = crypto.randomUUID();
  const { data: claimed, error: claimError } = await admin.rpc("claim_history_import_job", {
    p_job_id: jobId, p_user_id: userData.user.id, p_lease_token: leaseToken,
  });
  if (claimError) return json(500, { error: "import_job_claim_failed" });
  if (claimed !== true) return json(409, { error: "import_job_already_running_or_completed" });

  const createdChatIds: string[] = [];
  const finalStoragePaths: string[] = [];
  const refreshLease = async () => {
    const { data, error } = await admin.rpc("refresh_history_import_job_lease", {
      p_job_id: jobId, p_user_id: userData.user.id, p_lease_token: leaseToken,
    });
    if (error || data !== true) throw new Error("import_lease_lost");
  };
  let importedMessages = 0;
  let importedAttachments = 0;
  const mediaBySource = new Map(stagedMedia.map((m) => [m.message_source_id, m]));
  let safeMissingMedia = [...expectedMediaKeys].filter((key) => !mediaBySource.has(key)).length;
  try {
    await refreshLease();
    await cleanupImport(admin, userData.user.id, jobId);
    for (const chat of validated.chats) {
      await refreshLease();
      const chatId = crypto.randomUUID();
      const memberLabels = (chat.members ?? []).slice(0, 200).map((display_name) => ({ display_name }));
      const { error: createChatError } = await admin.from("chats").insert({
        id: chatId, type: "group", title: chat.title, created_by: userData.user.id,
        is_backup_archive: true, import_source: source, import_job_id: jobId,
        archived_member_labels: memberLabels,
      });
      if (createChatError) throw createChatError;
      createdChatIds.push(chatId);
      const { error: memberError } = await admin.from("chat_members").insert({ chat_id: chatId, user_id: userData.user.id, role: "owner" });
      if (memberError) throw memberError;

      const newIds = new Map<string, string>();
      for (const msg of chat.messages) newIds.set(msg.source_id, crypto.randomUUID());
      const rows = chat.messages.map((msg) => ({
        id: newIds.get(msg.source_id), chat_id: chatId, sender_id: userData.user.id,
        body: msg.body ?? null, message_type: msg.message_type, created_at: msg.created_at,
        archived_sender_name: msg.sender_name, archived_reactions: msg.reactions ?? [],
        is_archive_import: true, source_message_id: msg.source_id,
        reply_to: msg.reply_to_source_id ? (newIds.get(msg.reply_to_source_id) ?? null) : null,
      }));
      for (let i = 0; i < rows.length; i += 500) {
        await refreshLease();
        const { error: insertMessageError } = await admin.from("messages").insert(rows.slice(i, i + 500));
        if (insertMessageError) throw insertMessageError;
      }
      importedMessages += rows.length;

      for (const msg of chat.messages) {
        const sourceKey = `${chat.source_chat_id}::${msg.source_id}`;
        const staged = mediaBySource.get(sourceKey);
        if (!staged) continue;
        await refreshLease();
        const fileId = newIds.get(msg.source_id);
        if (!fileId) throw new Error("import_message_mapping_failed");
        const { data: blob, error: downloadError } = await admin.storage.from("pulse-history-import-staging").download(staged.staging_path);
        if (downloadError || !blob) { safeMissingMedia += 1; continue; }
        if (blob.size !== staged.size_bytes || blob.size > MAX_MEDIA_BYTES) throw new Error("staged_media_size_mismatch");
        const destination = `${chatId}/${fileId}/${safeFileName(staged.file_name)}`;
        const { error: uploadError } = await admin.storage.from("pulse-media").upload(destination, blob, {
          contentType: staged.mime_type, upsert: false, cacheControl: "3600",
        });
        if (uploadError) throw uploadError;
        finalStoragePaths.push(destination);
        const { error: attachmentError } = await admin.from("message_attachments").insert({
          message_id: fileId, storage_path: destination, file_name: staged.file_name,
          mime_type: staged.mime_type, size_bytes: staged.size_bytes,
        });
        if (attachmentError) throw attachmentError;
        importedAttachments += 1;
      }
    }
    const result = {
      job_id: jobId, chats: validated.chats.length, messages: importedMessages,
      attachments: importedAttachments, missing_media: safeMissingMedia, status: "completed",
    };
    const { data: completeLease, error: completeError } = await admin.from("history_import_jobs").update({
      status: "completed", imported_chats: validated.chats.length, imported_messages: importedMessages,
      imported_attachments: importedAttachments, missing_media: safeMissingMedia, result, error_code: null,
      locked_at: null, lease_token: null, updated_at: new Date().toISOString(),
    }).eq("id", jobId).eq("user_id", userData.user.id).eq("lease_token", leaseToken).select("id").maybeSingle();
    if (completeError || !completeError && !completeLease) throw completeError ?? new Error("import_lease_lost_before_completion");
    for (let i = 0; i < stagedMedia.length; i += 100) {
      await admin.storage.from("pulse-history-import-staging").remove(stagedMedia.slice(i, i + 100).map((m) => m.staging_path));
    }
    return json(200, result);
  } catch (error) {
    if (finalStoragePaths.length) {
      for (let i = 0; i < finalStoragePaths.length; i += 100) {
        await admin.storage.from("pulse-media").remove(finalStoragePaths.slice(i, i + 100));
      }
    }
    if (createdChatIds.length) await admin.from("chats").delete().in("id", createdChatIds).eq("created_by", userData.user.id);
    await admin.from("history_import_jobs").update({ status: "failed", error_code: "import_failed", locked_at: null, lease_token: null, updated_at: new Date().toISOString() })
      .eq("id", jobId).eq("user_id", userData.user.id).eq("lease_token", leaseToken);
    console.error("history-import failed", error instanceof Error ? error.message : "unknown");
    return json(500, { error: "history_import_failed", job_id: jobId });
  }
});
