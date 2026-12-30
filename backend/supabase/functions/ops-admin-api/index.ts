import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } });
const uuid = (v: unknown) => typeof v === "string" && /^[0-9a-f-]{36}$/i.test(v);
Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(authorization)) return json({ error: "unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL") ?? "", anon = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  if (!url || !anon) return json({ error: "ops_admin_api_not_configured" }, 503);
  const user = createClient(url, anon, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false } });
  const { data: authData, error: authError } = await user.auth.getUser();
  if (authError || !authData.user) return json({ error: "unauthorized" }, 401);
  let body: Record<string, unknown>; try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const action = String(body.action ?? "");
  if (action === "dashboard") {
    const hours = Number(body.hours ?? 24);
    if (!Number.isInteger(hours) || hours < 1 || hours > 168) return json({ error: "invalid_window" }, 400);
    const { data, error } = await user.rpc("pulse_ops_get_dashboard", { p_hours: hours });
    if (error) return json({ error: "ops_dashboard_forbidden_or_unavailable" }, 403);
    return json({ dashboard: data });
  }
  if (action === "list_tickets") {
    const status = body.status == null ? null : String(body.status);
    const { data, error } = await user.rpc("pulse_support_staff_list_tickets", { p_status: status, p_limit: Math.max(1, Math.min(100, Number(body.limit ?? 50))) });
    if (error) return json({ error: "support_staff_required_or_unavailable" }, 403);
    return json({ tickets: data ?? [] });
  }
  if (action === "reply_ticket") {
    if (!uuid(body.ticket_id) || typeof body.message !== "string" || body.message.length < 1 || body.message.length > 8000) return json({ error: "invalid_ticket_reply" }, 400);
    const { data, error } = await user.rpc("pulse_support_staff_reply", { p_ticket_id: String(body.ticket_id), p_body: body.message, p_internal_note: body.internal_note === true });
    if (error) return json({ error: "support_staff_reply_forbidden_or_failed" }, 403);
    return json({ message_id: data });
  }
  if (action === "update_ticket") {
    if (!uuid(body.ticket_id)) return json({ error: "invalid_ticket_id" }, 400);
    const { data, error } = await user.rpc("pulse_support_staff_update_ticket", { p_ticket_id: String(body.ticket_id), p_status: String(body.status), p_priority: String(body.priority), p_assigned_to: body.assigned_to == null ? null : String(body.assigned_to) });
    if (error) return json({ error: "support_ticket_update_forbidden_or_failed" }, 403);
    return json({ ok: data === true });
  }
  if (action === "incident_state") {
    if (!uuid(body.incident_id) || !["acknowledged", "mitigating", "monitoring", "resolved", "closed", "reopened"].includes(String(body.state))) return json({ error: "invalid_incident_update" }, 400);
    const { data, error } = await user.rpc("pulse_ops_set_incident_state", { p_incident_id: String(body.incident_id), p_state: String(body.state), p_note: String(body.note ?? "") });
    if (error) return json({ error: "incident_update_forbidden_or_failed" }, 403);
    return json({ ok: data === true });
  }
  return json({ error: "unsupported_action" }, 400);
});
