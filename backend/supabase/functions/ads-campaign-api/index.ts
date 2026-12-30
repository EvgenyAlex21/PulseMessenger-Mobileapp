import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";
const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } });
const uuid = (v: unknown) => typeof v === "string" && /^[0-9a-f-]{36}$/i.test(v);
const int = (v: unknown, min: number, max: number) => Number.isSafeInteger(Number(v)) && Number(v) >= min && Number(v) <= max;
Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(authorization)) return json({ error: "unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL") ?? "", anon = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  if (!url || !anon) return json({ error: "ads_api_not_configured" }, 503);
  const user = createClient(url, anon, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false } });
  const { data: authData, error: authError } = await user.auth.getUser();
  if (authError || !authData.user) return json({ error: "unauthorized" }, 401);
  let body: Record<string, unknown>; try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const action = String(body.action ?? "");
  const mutations = new Set(["create_campaign", "add_creative", "submit_campaign", "set_state"]);
  if (mutations.has(action)) {
    const mfa = await requireAal2WhenEnrolled(url, anon, authorization);
    if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);
  }
  if (action === "list_campaigns") {
    const businessId = body.business_id;
    if (businessId !== undefined && !uuid(businessId)) return json({ error: "invalid_business_id" }, 400);
    let query = user.from("pulse_ad_campaigns").select("id,business_id,name,objective,placements,currency,budget_minor,daily_budget_minor,spent_minor,reserved_minor,status,starts_at,ends_at,created_at,updated_at").order("created_at", { ascending: false }).limit(100);
    if (businessId) query = query.eq("business_id", String(businessId));
    const { data, error } = await query;
    if (error) return json({ error: "campaign_list_failed" }, 503);
    return json({ campaigns: data ?? [] });
  }
  if (action === "create_campaign") {
    const placements = Array.isArray(body.placements) ? body.placements.map(String) : ["feed"];
    if (!uuid(body.business_id) || !int(body.budget_minor, 100, 100_000_000_000) || !/^[A-Z]{3}$/.test(String(body.currency ?? "")) ||
      !["reach", "traffic", "engagement", "conversions"].includes(String(body.objective)) || !placements.length || placements.some(p => !["feed", "clips", "channels", "communities"].includes(p))) return json({ error: "invalid_campaign" }, 400);
    const { data, error } = await user.rpc("pulse_ads_create_campaign", {
      p_business_id: String(body.business_id), p_name: String(body.name ?? ""), p_objective: String(body.objective),
      p_currency: String(body.currency), p_budget_minor: Number(body.budget_minor),
      p_daily_budget_minor: body.daily_budget_minor == null ? null : Number(body.daily_budget_minor),
      p_cpm_minor: Number(body.cpm_minor ?? 0), p_cpc_minor: Number(body.cpc_minor ?? 0),
      p_placements: placements, p_targeting: body.targeting && typeof body.targeting === "object" ? body.targeting : {},
    });
    if (error) return json({ error: error.message === "business_admin_required" ? "business_admin_required" : "campaign_create_failed" }, error.message === "business_admin_required" ? 403 : 400);
    return json({ campaign_id: data }, 201);
  }
  if (action === "add_creative") {
    if (!uuid(body.campaign_id) || !["text", "image", "video"].includes(String(body.format)) ||
      typeof body.headline !== "string" || body.headline.length < 2 || body.headline.length > 90 ||
      typeof body.destination_url !== "string" || !/^https:\/\//i.test(body.destination_url) ||
      typeof body.creative_sha256 !== "string" || !/^[0-9a-f]{64}$/.test(body.creative_sha256)) return json({ error: "invalid_creative" }, 400);
    const { data, error } = await user.rpc("pulse_ads_add_creative", {
      p_campaign_id: String(body.campaign_id), p_format: String(body.format), p_headline: body.headline,
      p_body: String(body.body ?? ""), p_media_path: body.media_path == null ? null : String(body.media_path),
      p_destination_url: body.destination_url, p_creative_sha256: body.creative_sha256,
    });
    if (error) return json({ error: "creative_create_failed" }, 400);
    return json({ creative_id: data }, 201);
  }
  if (action === "submit_campaign" || action === "set_state") {
    if (!uuid(body.campaign_id)) return json({ error: "invalid_campaign_id" }, 400);
    const { data, error } = action === "submit_campaign"
      ? await user.rpc("pulse_ads_submit_campaign", { p_campaign_id: String(body.campaign_id) })
      : await user.rpc("pulse_ads_set_campaign_state", { p_campaign_id: String(body.campaign_id), p_state: String(body.state ?? "") });
    if (error) return json({ error: "campaign_update_failed" }, 400);
    return json({ ok: data === true });
  }
  if (action === "campaign_report") {
    if (!uuid(body.campaign_id)) return json({ error: "invalid_campaign_id" }, 400);
    const { data, error } = await user.rpc("pulse_ads_campaign_report", { p_campaign_id: String(body.campaign_id) });
    if (error) return json({ error: "campaign_report_failed" }, 403);
    return json({ report: data });
  }
  return json({ error: "unsupported_action" }, 400);
});
