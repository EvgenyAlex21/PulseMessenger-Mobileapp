import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type, idempotency-key", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } });
const digest = async (value: string) => Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value)))).map((b) => b.toString(16).padStart(2, "0")).join("");
const uuid = (value: unknown) => typeof value === "string" && /^[0-9a-f-]{36}$/i.test(value);

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const token = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (!token.startsWith("pbiz_") || token.length !== 69) return json({ error: "business_api_unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL") ?? ""; const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!url || !service) return json({ error: "not_configured" }, 503);
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: key, error: keyError } = await admin.from("business_api_keys").select("id,business_id,scopes,revoked_at").eq("key_hash", await digest(token)).maybeSingle();
  if (keyError || !key || key.revoked_at) return json({ error: "business_api_unauthorized" }, 401);
  const { data: rateAllowed, error: rateError } = await admin.rpc("consume_business_api_rate_limit", { p_api_key_id: key.id, p_limit: 60 });
  if (rateError || rateAllowed !== true) return json({ error: "rate_limit_exceeded" }, 429);
  const scopes = new Set((key.scopes ?? []).map(String));
  await admin.from("business_api_keys").update({ last_used_at: new Date().toISOString() }).eq("id", key.id);
  let body: any; try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const action = String(body?.action ?? "");
  if (action === "getBusiness") {
    if (!scopes.has("business.read")) return json({ error: "insufficient_scope" }, 403);
    const { data, error } = await admin.from("business_profiles").select("id,public_name,description,email,phone,website,timezone,currency,is_published").eq("id", key.business_id).single();
    if (error) return json({ error: "business_not_found" }, 404);
    return json({ business: data });
  }
  if (action === "listProducts") {
    if (!scopes.has("products.read")) return json({ error: "insufficient_scope" }, 403);
    const { data, error } = await admin.from("business_products").select("id,title,description,product_type,price_minor,currency,billing_interval").eq("business_id", key.business_id).eq("is_active", true).eq("is_public", true).order("sort_order").limit(100);
    if (error) return json({ error: "product_list_failed" }, 500);
    return json({ products: data ?? [] });
  }
  if (action === "sendMessage" || action === "sendTemplate") {
    const requiredScope = action === "sendMessage" ? "messages.send" : "templates.send";
    if (!scopes.has(requiredScope)) return json({ error: "insufficient_scope" }, 403);
    const chatId = String(body?.chat_id ?? ""); if (!uuid(chatId)) return json({ error: "invalid_chat_id" }, 400);
    let message = "";
    if (action === "sendMessage") message = String(body?.text ?? "");
    else {
      const templateId = String(body?.template_id ?? ""); if (!uuid(templateId)) return json({ error: "invalid_template_id" }, 400);
      const { data: template, error } = await admin.from("business_templates").select("body,status").eq("id", templateId).eq("business_id", key.business_id).maybeSingle();
      if (error || !template || template.status !== "approved") return json({ error: "template_not_approved" }, 403);
      message = template.body;
    }
    if (!message.trim() || message.length > 4000) return json({ error: "invalid_message_body" }, 400);
    // All send authorization is authoritative in this single database transaction.
    // Keeping a second set of checks here could reject a legitimate idempotent retry
    // after a chat/operator change, or introduce a TOCTOU gap before the insert.
    const idempotencyKey = String(req.headers.get("Idempotency-Key") ?? body?.idempotency_key ?? "");
    if (idempotencyKey.length < 8 || idempotencyKey.length > 128 || !/^[A-Za-z0-9._:-]+$/.test(idempotencyKey))
      return json({ error: "valid_idempotency_key_required", message: "Send an Idempotency-Key header (8–128 safe characters)." }, 400);
    const canonicalRequest = JSON.stringify({ action, chat_id: chatId, message: message.trim() });
    const requestHash = await digest(canonicalRequest);
    const { data: sent, error: sendError } = await admin.rpc("send_business_api_message", {
      p_api_key_id: key.id,
      p_idempotency_key: idempotencyKey,
      p_request_hash: requestHash,
      p_required_scope: requiredScope,
      p_chat_id: chatId,
      p_message: message.trim(),
    });
    if (sendError || !sent || typeof sent.message_id !== "string") {
      const messageText = String(sendError?.message ?? "");
      if (messageText.includes("business_api_idempotency_conflict")) return json({ error: "idempotency_key_reused_with_different_request" }, 409);
      if (messageText.includes("business_api_request_in_progress")) return json({ error: "request_in_progress_retry_same_key" }, 409);
      if (messageText.includes("chat_not_found")) return json({ error: "chat_not_found" }, 404);
      if (messageText.includes("archive_chat_is_read_only") || messageText.includes("e2e_chat_requires_supported_encrypted_client")) return json({ error: "chat_not_sendable_by_business_api" }, 409);
      if (messageText.includes("business_api_key_scope_denied") || messageText.includes("business_chat_not_linked") || messageText.includes("no_business_operator_in_chat") || messageText.includes("linked_customer_is_no_longer_chat_member")) return json({ error: "business_api_forbidden" }, 403);
      return json({ error: "message_send_failed" }, 500);
    }
    return json({ message_id: sent.message_id, created_at: sent.created_at });
  }
  if (action === "getAnalytics") {
    if (!scopes.has("analytics.read")) return json({ error: "insufficient_scope" }, 403);
    const days = Math.min(365, Math.max(1, Number(body?.days ?? 30)));
    const { data, error } = await admin.rpc("get_business_analytics", { p_business_id: key.business_id, p_days: days });
    if (error) return json({ error: "analytics_unavailable" }, 500);
    return json({ analytics: data });
  }
  return json({ error: "unsupported_action" }, 400);
});
