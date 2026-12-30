import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } });
const uuid = (v: unknown) => typeof v === "string" && /^[0-9a-f-]{36}$/i.test(v);
Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(authorization)) return json({ error: "unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL") ?? "", anon = Deno.env.get("SUPABASE_ANON_KEY") ?? "", service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!url || !anon || !service) return json({ error: "mini_app_developer_api_not_configured" }, 503);
  const user = createClient(url, anon, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false } });
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: authData, error: authError } = await user.auth.getUser();
  if (authError || !authData.user) return json({ error: "unauthorized" }, 401);
  let body: Record<string, unknown>; try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const action = String(body.action ?? "");
  if (action === "my_apps") {
    const { data, error } = await user.from("pulse_mini_apps").select("id,title,description,origin,launch_path,is_public,enabled,review_status,updated_at,created_at")
      .eq("owner_id", authData.user.id).order("updated_at", { ascending: false }).limit(100);
    if (error) return json({ error: "mini_app_list_failed" }, 503);
    return json({ apps: data ?? [] });
  }
  if (action === "submit_version" || action === "version_history") {
    if (!uuid(body.app_id)) return json({ error: "invalid_app_id" }, 400);
    const { data: owned, error: ownError } = await user.from("pulse_mini_apps").select("id").eq("id", String(body.app_id)).eq("owner_id", authData.user.id).maybeSingle();
    if (ownError) return json({ error: "mini_app_owner_check_failed" }, 503);
    if (!owned) return json({ error: "mini_app_owner_required" }, 403);
    if (action === "submit_version") {
      if (!body.manifest || typeof body.manifest !== "object" || Array.isArray(body.manifest)) return json({ error: "invalid_manifest" }, 400);
      const { data, error } = await user.rpc("pulse_submit_mini_app_version", { p_app_id: String(body.app_id), p_manifest: body.manifest });
      if (error) return json({ error: "mini_app_version_submit_failed" }, 400);
      return json({ version_id: data }, 201);
    }
    const { data, error } = await admin.from("pulse_mini_app_versions").select("id,version_number,manifest_sha256,declared_permissions,review_status,review_note,created_at,reviewed_at")
      .eq("app_id", String(body.app_id)).order("version_number", { ascending: false }).limit(100);
    if (error) return json({ error: "mini_app_version_history_failed" }, 503);
    return json({ versions: data ?? [] });
  }
  if (action === "report_app") {
    if (!uuid(body.app_id) || (body.version_id != null && !uuid(body.version_id))) return json({ error: "invalid_app_reference" }, 400);
    const { data, error } = await user.rpc("pulse_submit_mini_app_report", {
      p_app_id: String(body.app_id), p_version_id: body.version_id == null ? null : String(body.version_id),
      p_reason: String(body.reason ?? "other"), p_details: String(body.details ?? ""),
    });
    if (error) return json({ error: "mini_app_report_failed" }, 400);
    return json({ report_id: data }, 201);
  }
  return json({ error: "unsupported_action" }, 400);
});
