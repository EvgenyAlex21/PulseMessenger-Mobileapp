import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (body: Record<string, unknown>, status = 400) => new Response(JSON.stringify(body), {
  status,
  headers: { ...cors, "content-type": "application/json", "cache-control": "no-store, private, max-age=0" },
});
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const MAX_BYTES = 30 * 1024 * 1024;

function safeFileName(value: unknown): string {
  const name = String(value ?? "view-once.bin").split(/[\\/]/).pop() ?? "view-once.bin";
  return name.replace(/[^\p{L}\p{N}._-]/gu, "_").slice(0, 100) || "view-once.bin";
}

async function readBoundedBody(request: Request, maxBytes: number): Promise<string> {
  const declaredLength = Number(request.headers.get("content-length") ?? "0");
  if (Number.isFinite(declaredLength) && declaredLength > maxBytes) {
    throw new RangeError("request_too_large");
  }
  if (!request.body) return "";
  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > maxBytes) {
        try { await reader.cancel("request_too_large"); } catch { /* the size bound is still enforced */ }
        throw new RangeError("request_too_large");
      }
      chunks.push(value);
    }
  } finally {
    reader.releaseLock();
  }
  const bytes = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return new TextDecoder("utf-8", { fatal: true }).decode(bytes);
}

Deno.serve(async (request: Request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (request.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  const authorization = request.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(authorization)) return json({ error: "unauthorized" }, 401);
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!supabaseUrl || !anonKey || !serviceKey) return json({ error: "server_not_configured" }, 503);

  const userClient = createClient(supabaseUrl, anonKey, {
    global: { headers: { Authorization: authorization } },
    auth: { persistSession: false, autoRefreshToken: false },
  });
  const { data: authData, error: authError } = await userClient.auth.getUser();
  if (authError || !authData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(supabaseUrl, anonKey, authorization);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);

  let body: { message_id?: unknown; lease_token?: unknown; storage_path?: unknown };
  try {
    const raw = await readBoundedBody(request, 8192);
    body = JSON.parse(raw);
    if (!body || typeof body !== "object" || Array.isArray(body)) {
      return json({ error: "invalid_request" }, 400);
    }
  } catch (error) {
    if (error instanceof RangeError && error.message === "request_too_large") {
      return json({ error: "request_too_large" }, 413);
    }
    return json({ error: "invalid_json" }, 400);
  }
  const messageId = String(body.message_id ?? "");
  const leaseToken = body.lease_token == null ? null : String(body.lease_token);
  const storagePath = String(body.storage_path ?? "");
  if (!UUID.test(messageId) || (leaseToken !== null && !UUID.test(leaseToken)) ||
      !storagePath || storagePath.length > 1024 || storagePath.startsWith("/") ||
      storagePath.includes("\\") || storagePath.split("/").some((part) => !part || part === "." || part === "..")) {
    return json({ error: "invalid_request" }, 400);
  }

  const admin = createClient(supabaseUrl, serviceKey, { auth: { persistSession: false, autoRefreshToken: false } });
  const [{ data: message, error: messageError }, { data: attachment, error: attachmentError }] = await Promise.all([
    admin.from("messages").select("id,chat_id,sender_id,view_once,view_once_deadline,deleted_at")
      .eq("id", messageId).maybeSingle(),
    admin.from("message_attachments").select("file_name,mime_type,size_bytes,storage_path")
      .eq("message_id", messageId).eq("storage_path", storagePath).maybeSingle(),
  ]);
  if (messageError || attachmentError) return json({ error: "view_once_preflight_failed" }, 503);
  if (!message || message.view_once !== true || message.deleted_at !== null || !attachment) {
    return json({ error: "view_once_unavailable" }, 404);
  }
  const { data: chatMembership, error: chatMembershipError } = await admin.from("chat_members")
    .select("user_id").eq("chat_id", message.chat_id).eq("user_id", authData.user.id).maybeSingle();
  if (chatMembershipError) return json({ error: "view_once_preflight_failed" }, 503);
  if (!chatMembership) return json({ error: "forbidden" }, 403);
  if (message.view_once_deadline && Date.parse(message.view_once_deadline) <= Date.now()) {
    return json({ error: "view_once_expired" }, 410);
  }
  const { data: e2e, error: e2eError } = await admin.from("pulse_e2e_conversations")
    .select("state").eq("chat_id", message.chat_id).maybeSingle();
  if (e2eError) return json({ error: "view_once_preflight_failed" }, 503);
  if (e2e?.state === "active") return json({ error: "e2e_view_once_requires_mls_client" }, 409);

  const isSender = message.sender_id === authData.user.id;
  if (!isSender) {
    if (!leaseToken) return json({ error: "view_once_lease_required" }, 403);
    const { data: receipt, error: receiptError } = await admin.from("message_view_once_receipts")
      .select("message_id,lease_token,access_expires_at,completed_at")
      .eq("message_id", messageId).eq("user_id", authData.user.id).maybeSingle();
    if (receiptError) return json({ error: "view_once_lease_check_failed" }, 503);
    if (!receipt || receipt.lease_token !== leaseToken || receipt.completed_at !== null ||
        Date.parse(receipt.access_expires_at) <= Date.now()) {
      return json({ error: "view_once_lease_expired" }, 410);
    }
  }

  let expectedBytes = attachment.size_bytes == null ? null : Number(attachment.size_bytes);
  if (expectedBytes === null) {
    // Older attachment rows may not carry size_bytes. Read only the Storage metadata
    // listing first; never issue a full object download without a bounded expected size.
    const segments = storagePath.split("/");
    const objectName = segments.pop()!;
    const parentPath = segments.join("/");
    const { data: listed, error: listError } = await admin.storage.from("pulse-media").list(parentPath, {
      search: objectName, limit: 50,
    });
    if (listError) return json({ error: "view_once_media_metadata_unavailable" }, 503);
    const stored = (listed ?? []).find((item: any) => item.name === objectName);
    expectedBytes = Number(stored?.metadata?.size ?? stored?.metadata?.contentLength ?? Number.NaN);
  }
  if (!Number.isSafeInteger(expectedBytes) || expectedBytes <= 0 || expectedBytes > MAX_BYTES) {
    return json({ error: "view_once_file_too_large_or_unbounded" }, 413);
  }

  const baseUrl = supabaseUrl.replace(/\/+$/, "");
  const encodedPath = storagePath.split("/").map((part: string) => encodeURIComponent(part)).join("/");
  let storageResponse: Response;
  try {
    storageResponse = await fetch(`${baseUrl}/storage/v1/object/pulse-media/${encodedPath}`, {
      method: "GET", redirect: "error", cache: "no-store",
      headers: { apikey: serviceKey, Authorization: `Bearer ${serviceKey}` },
    });
  } catch {
    return json({ error: "view_once_media_unavailable" }, 503);
  }
  if (!storageResponse.ok || !storageResponse.body) {
    return json({ error: "view_once_media_unavailable" }, storageResponse.status === 404 ? 404 : 503);
  }
  const transportLength = Number(storageResponse.headers.get("content-length") ?? "0");
  if ((Number.isFinite(transportLength) && transportLength > 0 && transportLength !== expectedBytes) ||
      (Number.isFinite(transportLength) && transportLength > MAX_BYTES)) {
    await storageResponse.body.cancel().catch(() => undefined);
    return json({ error: "view_once_media_size_mismatch" }, 413);
  }

  let streamedBytes = 0;
  const boundedStream = storageResponse.body.pipeThrough(new TransformStream<Uint8Array, Uint8Array>({
    transform(chunk, controller) {
      streamedBytes += chunk.byteLength;
      if (streamedBytes > MAX_BYTES || streamedBytes > expectedBytes!) {
        throw new RangeError("view_once_media_size_mismatch");
      }
      controller.enqueue(chunk);
    },
    flush() {
      if (streamedBytes !== expectedBytes) throw new RangeError("view_once_media_size_mismatch");
    },
  }));

  const declaredMime = String(attachment.mime_type ?? "application/octet-stream").slice(0, 120);
  const mimeType = /^[a-zA-Z0-9!#$&^_.+-]+\/[a-zA-Z0-9!#$&^_.+-]+$/.test(declaredMime)
    ? declaredMime : "application/octet-stream";
  return new Response(boundedStream, {
    status: 200,
    headers: {
      ...cors,
      "content-type": mimeType,
      "content-length": String(expectedBytes),
      "cache-control": "no-store, private, max-age=0",
      "pragma": "no-cache",
      "expires": "0",
      "x-content-type-options": "nosniff",
      "x-pulse-view-once": "1",
      "x-pulse-file-name": encodeURIComponent(safeFileName(attachment.file_name)),
    },
  });
});
