import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";
const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const enc = new TextEncoder();
function json(status: number, body: Record<string, unknown>) { return new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } }); }
async function sha256Hex(value: string) { const bytes = new Uint8Array(await crypto.subtle.digest("SHA-256", enc.encode(value))); return Array.from(bytes, b => b.toString(16).padStart(2, "0")).join(""); }
Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });
  const url = Deno.env.get("SUPABASE_URL"), service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !service) return json(503, { error: "server_not_configured" });
  let body: Record<string, unknown>; try { body = await request.json(); } catch { return json(400, { error: "invalid_json" }); }
  const token = typeof body.launch_token === "string" ? body.launch_token : "";
  if (!/^[0-9a-f]{64}$/.test(token)) return json(401, { error: "invalid_launch_token" });
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: grant, error } = await admin.from("pulse_mini_app_launch_grants").select(
    "id,app_id,user_id,scopes,expires_at,revoked_at,version_id,manifest_sha256,pulse_mini_apps(id,title,origin,enabled,is_public,owner_id,review_status),pulse_mini_app_versions!pulse_mini_app_launch_version_fk(id,app_id,manifest_sha256,review_status,declared_permissions)"
  ).eq("token_hash", await sha256Hex(token)).maybeSingle();
  const app = Array.isArray(grant?.pulse_mini_apps) ? grant.pulse_mini_apps[0] : grant?.pulse_mini_apps;
  const version = Array.isArray(grant?.pulse_mini_app_versions) ? grant.pulse_mini_app_versions[0] : grant?.pulse_mini_app_versions;
  if (error || !grant || grant.revoked_at || Date.parse(grant.expires_at) <= Date.now() || !app?.enabled ||
      !grant.version_id || !version || version.id !== grant.version_id || version.app_id !== app.id ||
      version.manifest_sha256 !== grant.manifest_sha256 || version.review_status !== (app.is_public ? "approved" : "private") ||
      (app.is_public && app.review_status !== "approved") || (!app.is_public && app.owner_id !== grant.user_id)) {
    return json(401, { error: "launch_grant_expired_revoked_or_version_not_approved" });
  }
  const scopes = new Set<string>(Array.isArray(grant.scopes) ? grant.scopes : []);
  const declaredScopes = new Set<string>(Array.isArray(version.declared_permissions) ? version.declared_permissions : []);
  if (scopes.size !== declaredScopes.size || [...scopes].some(scope => !declaredScopes.has(scope))) return json(403, { error: "launch_scope_manifest_mismatch" });
  const requestOrigin = request.headers.get("Origin");
  let registeredOrigin = ""; let callerOrigin = "";
  try { registeredOrigin = new URL(String(app.origin ?? "")).origin; callerOrigin = new URL(requestOrigin ?? "").origin; } catch { return json(403, { error: "origin_not_allowed" }); }
  if (!requestOrigin || callerOrigin !== registeredOrigin) return json(403, { error: "origin_not_allowed" });
  const { error: touchError } = await admin.from("pulse_mini_app_launch_grants").update({ last_used_at: new Date().toISOString() }).eq("id", grant.id).is("revoked_at", null);
  if (touchError) return json(503, { error: "launch_grant_touch_failed" });
  const action = body.action;
  if (action !== "getContext" && action !== "listChats" && action !== "sendMessage") return json(400, { error: "unsupported_mini_app_action" });
  const rateLimit = action === "sendMessage" ? 20 : 60;
  const { data: rateAllowed, error: rateError } = await admin.rpc("pulse_consume_mini_app_api_limit", {
    p_grant_id: grant.id, p_action: action, p_limit: rateLimit,
  });
  if (rateError) return json(503, { error: "mini_app_rate_limit_unavailable" });
  if (rateAllowed !== true) return json(429, { error: "mini_app_rate_limited" });
  if (action === "getContext") {
    if (!scopes.has("basic_profile")) return json(403, { error: "permission_denied" });
    const { data: profile } = await admin.from("profiles").select("display_name,username,avatar_url").eq("id", grant.user_id).maybeSingle();
    return json(200, { ok: true, result: { app: { id: app.id, title: app.title }, user: { id: grant.user_id, display_name: profile?.display_name ?? "Пользователь", username: profile?.username ?? null, avatar_url: profile?.avatar_url ?? null }, expires_at: grant.expires_at } });
  }
  if (action === "listChats") {
    if (!scopes.has("open_chat")) return json(403, { error: "permission_denied" });
    const { data: rows, error: chatsError } = await admin.from("chat_members").select("chat_id,chats(id,type,title)").eq("user_id", grant.user_id).limit(100);
    if (chatsError) return json(503, { error: "chat_lookup_failed" });
    return json(200, { ok: true, result: (rows ?? []).map(row => row.chats).filter(Boolean) });
  }
  if (action === "sendMessage") {
    if (!scopes.has("send_message")) return json(403, { error: "permission_denied" });
    const chatId = typeof body.chat_id === "string" ? body.chat_id : "";
    const text = typeof body.text === "string" ? body.text.trim() : "";
    if (!/^[0-9a-f-]{36}$/i.test(chatId) || text.length < 1 || text.length > 2000) return json(400, { error: "invalid_message" });
    const { data: member } = await admin.from("chat_members").select("chat_id").eq("chat_id", chatId).eq("user_id", grant.user_id).maybeSingle();
    if (!member) return json(403, { error: "not_chat_member" });
    const { data: e2e, error: e2eError } = await admin.from("pulse_e2e_conversations").select("state").eq("chat_id", chatId).maybeSingle();
    if (e2eError) return json(503, { error: "chat_security_state_unavailable" });
    if (e2e && ["active", "pending", "needs_rekey"].includes(String(e2e.state))) return json(403, { error: "mini_app_send_blocked_in_e2e_chat" });
    const { data: inserted, error: insertError } = await admin.from("messages").insert({ chat_id: chatId, sender_id: grant.user_id, body: text, message_type: "text" }).select("id,created_at").single();
    if (insertError || !inserted) return json(503, { error: "message_send_failed" });
    return json(200, { ok: true, result: { message_id: inserted.id, created_at: inserted.created_at } });
  }
  return json(400, { error: "unsupported_mini_app_action" });
});
