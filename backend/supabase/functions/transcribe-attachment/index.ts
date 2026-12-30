import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });

const MAX_BYTES = 25 * 1024 * 1024;
const ALLOWED_MIME = new Set([
  "audio/mpeg", "audio/mp3", "audio/mp4", "audio/m4a", "audio/x-m4a",
  "audio/wav", "audio/x-wav", "audio/ogg", "audio/webm", "audio/flac",
]);

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  const auth = req.headers.get("Authorization") ?? "";
  if (!auth.startsWith("Bearer ")) return json({ error: "unauthorized" }, 401);
  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
  const serviceRole = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  const openAiKey = Deno.env.get("OPENAI_API_KEY");
  const model = Deno.env.get("OPENAI_TRANSCRIPTION_MODEL") ?? "gpt-transcribe";
  if (!supabaseUrl || !anonKey || !serviceRole || !openAiKey) {
    return json({ error: "transcription_service_not_configured" }, 503);
  }

  const userClient = createClient(supabaseUrl, anonKey, {
    global: { headers: { Authorization: auth } },
  });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(supabaseUrl, anonKey, auth);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);

  let body: { storage_path?: string };
  try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const storagePath = (body.storage_path ?? "").trim();
  if (!storagePath || storagePath.length > 512 || storagePath.startsWith("/") || storagePath.includes("..")) {
    return json({ error: "invalid_storage_path" }, 400);
  }

  const admin = createClient(supabaseUrl, serviceRole);
  // Resolve the attachment and require current chat membership before using the privileged key.
  const { data: attachment, error: attachmentError } = await admin
    .from("message_attachments")
    .select("id,storage_path,file_name,mime_type,size_bytes,message:messages!inner(chat_id)")
    .eq("storage_path", storagePath)
    .maybeSingle();
  if (attachmentError || !attachment) return json({ error: "attachment_not_found" }, 404);
  const chatId = (attachment.message as { chat_id?: string } | null)?.chat_id;
  if (!chatId) return json({ error: "attachment_not_found" }, 404);
  const { data: membership } = await admin.from("chat_members")
    .select("user_id").eq("chat_id", chatId).eq("user_id", userData.user.id).maybeSingle();
  if (!membership) return json({ error: "forbidden" }, 403);

  const mimeType = String(attachment.mime_type ?? "application/octet-stream").toLowerCase();
  if (!ALLOWED_MIME.has(mimeType) && !mimeType.startsWith("audio/")) {
    return json({ error: "unsupported_audio_type" }, 415);
  }
  const { data: cachedTranscript } = await admin.from("message_attachment_search_index")
    .select("search_text")
    .eq("attachment_id", attachment.id)
    .eq("user_id", userData.user.id)
    .eq("source", "transcription")
    .maybeSingle();
  if (cachedTranscript?.search_text) return json({ text: cachedTranscript.search_text, cached: true });

  const declaredSize = Number(attachment.size_bytes ?? 0);
  if (declaredSize > MAX_BYTES) return json({ error: "audio_file_too_large", max_bytes: MAX_BYTES }, 413);

  // The quota function is callable only by service_role and is atomic across edge instances.
  const { error: quotaError } = await admin.rpc("consume_transcription_quota", { p_user_id: userData.user.id });
  if (quotaError) return json({ error: quotaError.message.includes("limit") ? "daily_transcription_limit" : "quota_unavailable" }, 429);

  // Download through the user's JWT so Storage RLS remains an additional access boundary.
  const { data: file, error: downloadError } = await userClient.storage.from("pulse-media").download(storagePath);
  if (downloadError || !file) return json({ error: "storage_download_failed" }, 403);
  if (file.size > MAX_BYTES) return json({ error: "audio_file_too_large", max_bytes: MAX_BYTES }, 413);

  const form = new FormData();
  const filename = String(attachment.file_name ?? "voice-message").replace(/[^\p{L}\p{N}._-]/gu, "_").slice(0, 100);
  form.append("file", new File([file], filename, { type: mimeType }));
  form.append("model", model);
  form.append("response_format", "json");

  const transcription = await fetch("https://api.openai.com/v1/audio/transcriptions", {
    method: "POST",
    headers: { Authorization: `Bearer ${openAiKey}` },
    body: form,
  });
  if (!transcription.ok) {
    const detail = await transcription.text();
    console.error("OpenAI transcription error", transcription.status, detail.slice(0, 500));
    return json({ error: "transcription_provider_error", status: transcription.status }, 502);
  }
  const result = await transcription.json();
  const text = String(result.text ?? "").trim();
  if (!text) return json({ error: "empty_transcript" }, 422);
  return json({ text });
});
