import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } });
const uuid = (value: unknown) => typeof value === "string" && /^[0-9a-f-]{36}$/i.test(value);
const sha256 = async (value: string) => Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value)))).map((b) => b.toString(16).padStart(2, "0")).join("");

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(authorization)) return json({ error: "unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL") ?? "", anon = Deno.env.get("SUPABASE_ANON_KEY") ?? "", service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!url || !anon || !service) return json({ error: "ads_delivery_not_configured" }, 503);
  const userClient = createClient(url, anon, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ error: "unauthorized" }, 401);
  let body: Record<string, unknown>; try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const action = String(body.action ?? "serve"), idempotencyKey = String(body.idempotency_key ?? "");
  if (!uuid(idempotencyKey) || !["serve", "click"].includes(action)) return json({ error: "invalid_ad_delivery_request" }, 400);
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const rateSubject = await sha256(userData.user.id);
  const { data: allowed, error: rateError } = await admin.rpc("pulse_ops_consume_rate_limit", {
    p_scope: `ads.delivery.${action}`, p_subject_hash: rateSubject, p_limit: action === "serve" ? 60 : 120, p_window_seconds: 60,
  });
  if (rateError) return json({ error: "ads_rate_limit_unavailable" }, 503);
  if (allowed !== true) return json({ error: "ads_rate_limited" }, 429);
  if (action === "click") {
    const campaignId = String(body.campaign_id ?? ""), creativeId = String(body.creative_id ?? "");
    if (!uuid(campaignId) || !uuid(creativeId)) return json({ error: "invalid_ad_click" }, 400);
    const { data: event, error } = await admin.rpc("pulse_ads_record_delivery_event", {
      p_campaign_id: campaignId, p_creative_id: creativeId, p_event_type: "click", p_viewer_id: userData.user.id,
      p_device_hash: null, p_idempotency_key: idempotencyKey,
    });
    if (error) return json({ error: "ad_click_record_failed" }, 503);
    return json({ ok: true, result: event });
  }
  const placement = String(body.placement ?? "feed");
  if (!["feed", "clips", "channels", "communities"].includes(placement)) return json({ error: "invalid_ad_placement" }, 400);
  // Global idempotency key is bound atomically to one campaign/creative in SQL.
  const { data: claimed, error: claimLookupError } = await admin.from("pulse_ad_impression_claims")
    .select("campaign_id,creative_id,event_status,currency,charged_minor")
    .eq("viewer_id", userData.user.id).eq("idempotency_key", idempotencyKey).maybeSingle();
  if (claimLookupError) return json({ error: "ad_idempotency_lookup_failed" }, 503);
  if (claimed) {
    if (claimed.event_status !== "accepted") return json({ no_fill: true, duplicate: true });
    const { data: oldCreative, error: oldCreativeError } = await admin.from("pulse_ad_creatives")
      .select("format,headline,body,media_path,destination_url").eq("id", claimed.creative_id).maybeSingle();
    if (oldCreativeError || !oldCreative) return json({ error: "ad_claimed_creative_unavailable" }, 503);
    return json({ no_fill: false, duplicate: true, campaign_id: claimed.campaign_id,
      creative_id: claimed.creative_id, impression_idempotency_key: idempotencyKey, currency: claimed.currency, ...oldCreative });
  }
  // Compatibility for events created before global impression claims were deployed.
  const { data: legacyEvent, error: legacyError } = await admin.from("pulse_ad_delivery_events")
    .select("campaign_id,creative_id,event_status").eq("viewer_id", userData.user.id)
    .eq("idempotency_key", idempotencyKey).eq("event_type", "impression").maybeSingle();
  if (legacyError) return json({ error: "ad_legacy_idempotency_lookup_failed" }, 503);
  if (legacyEvent) {
    if (legacyEvent.event_status !== "accepted") return json({ no_fill: true, duplicate: true });
    const { data: oldCreative, error: oldCreativeError } = await admin.from("pulse_ad_creatives")
      .select("format,headline,body,media_path,destination_url").eq("id", legacyEvent.creative_id).maybeSingle();
    if (oldCreativeError || !oldCreative) return json({ no_fill: true, duplicate: true });
    return json({ no_fill: false, duplicate: true, campaign_id: legacyEvent.campaign_id,
      creative_id: legacyEvent.creative_id, impression_idempotency_key: idempotencyKey, ...oldCreative });
  }
  const { data: campaigns, error: campaignError } = await admin.from("pulse_ad_campaigns")
    .select("id,business_id,currency,reserved_minor,starts_at,ends_at,created_at")
    .eq("status", "active").contains("placements", [placement]).gt("reserved_minor", 0).limit(50);
  if (campaignError) return json({ error: "ad_inventory_unavailable" }, 503);
  const eligible = (campaigns ?? []).filter((c) => (!c.starts_at || Date.parse(c.starts_at) <= Date.now()) && (!c.ends_at || Date.parse(c.ends_at) > Date.now()));
  for (const campaign of eligible.sort(() => Math.random() - 0.5)) {
    const { data: creatives, error: creativeError } = await admin.from("pulse_ad_creatives")
      .select("id,format,headline,body,media_path,destination_url")
      .eq("campaign_id", campaign.id).eq("status", "approved").limit(10);
    if (creativeError) return json({ error: "ad_creative_lookup_failed" }, 503);
    const creative = (creatives ?? []).sort(() => Math.random() - 0.5)[0];
    if (!creative) continue;
    const { data: result, error } = await admin.rpc("pulse_ads_serve_impression", {
      p_campaign_id: campaign.id, p_creative_id: creative.id, p_viewer_id: userData.user.id,
      p_idempotency_key: idempotencyKey,
    });
    if (error) return json({ error: "ad_impression_record_failed" }, 503);
    if (result?.status === "accepted" || (result?.duplicate === true && result?.status === "accepted")) {
      const selectedCampaign = String(result.campaign_id ?? campaign.id);
      const selectedCreative = String(result.creative_id ?? creative.id);
      const { data: selected, error: selectedError } = await admin.from("pulse_ad_creatives")
        .select("format,headline,body,media_path,destination_url").eq("id", selectedCreative).maybeSingle();
      if (selectedError || !selected) return json({ error: "ad_claimed_creative_unavailable" }, 503);
      return json({ no_fill: false, duplicate: Boolean(result.duplicate), campaign_id: selectedCampaign,
        creative_id: selectedCreative, impression_idempotency_key: idempotencyKey, currency: result.currency ?? campaign.currency, ...selected });
    }
    // filtered/budget_exhausted claims are deleted transactionally so the next campaign can be tried.
  }
  return json({ no_fill: true });
});
