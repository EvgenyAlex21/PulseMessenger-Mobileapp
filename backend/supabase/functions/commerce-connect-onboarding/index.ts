import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import Stripe from "npm:stripe@^22";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } });

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(authorization)) return json({ error: "unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL") ?? "", anon = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "", stripeSecret = Deno.env.get("STRIPE_SECRET_KEY") ?? "";
  const returnBase = Deno.env.get("COMMERCE_RETURN_URL") ?? "";
  if (!url || !anon || !service || !stripeSecret || !returnBase) return json({ error: "connect_not_configured" }, 503);
  let base: URL;
  try { base = new URL(returnBase); } catch { return json({ error: "invalid_return_url" }, 503); }
  if (base.protocol !== "https:" || base.username || base.password) return json({ error: "invalid_return_url" }, 503);
  const userClient = createClient(url, anon, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(url, anon, authorization);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);
  let body: Record<string, unknown>;
  try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const action = String(body.action ?? "start");
  const country = String(body.country_code ?? "").toUpperCase();
  const businessId = typeof body.business_id === "string" ? body.business_id : null;
  if (businessId && !/^[0-9a-f-]{36}$/i.test(businessId)) return json({ error: "invalid_business_id" }, 400);
  if (!new Set(["start", "refresh", "status"]).has(action)) return json({ error: "invalid_action" }, 400);
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  if (businessId) {
    const { data: business, error } = await admin.from("business_profiles").select("id,owner_id,email,public_name").eq("id", businessId).maybeSingle();
    if (error || !business || business.owner_id !== userData.user.id) return json({ error: "business_owner_required" }, 403);
  }
  let query = admin.from("commerce_connected_accounts").select("id,stripe_account_id,country_code,generation,charges_enabled,payouts_enabled,details_submitted,disabled_reason");
  query = businessId ? query.eq("business_id", businessId) : query.eq("user_id", userData.user.id);
  const { data: linked, error: lookupError } = await query.maybeSingle();
  if (lookupError) return json({ error: "connect_status_unavailable" }, 500);
  const stripe = new Stripe(stripeSecret);
  if (action === "status") {
    if (!linked) return json({ connected: false, charges_enabled: false, payouts_enabled: false, details_submitted: false, ready: false });
    // A Connect deauthorization is a terminal disconnect for this linked generation.
    // Do not let a later account.retrieve response accidentally re-enable payouts.
    if (linked.disabled_reason === "application_deauthorized") {
      return json({ connected: false, charges_enabled: false, payouts_enabled: false, details_submitted: false,
        ready: false, disabled_reason: "application_deauthorized", country_code: linked.country_code });
    }
    try {
      const account = await stripe.accounts.retrieve(linked.stripe_account_id);
      if (account.deleted) return json({ connected: false, charges_enabled: false, payouts_enabled: false, details_submitted: false, ready: false });
      const synced = { charges_enabled: account.charges_enabled, payouts_enabled: account.payouts_enabled,
        details_submitted: account.details_submitted, disabled_reason: account.requirements?.disabled_reason ?? null, updated_at: new Date().toISOString() };
      await admin.from("commerce_connected_accounts").update(synced).eq("stripe_account_id", linked.stripe_account_id);
      return json({ connected: true, ...synced, ready: account.charges_enabled && account.payouts_enabled && account.details_submitted, country_code: account.country });
    } catch (error) { console.error("connect status refresh failed", error); return json({ error: "connect_status_refresh_failed" }, 502); }
  }
  try {
    let stripeAccountId = linked?.stripe_account_id as string | undefined;
    const currentGeneration = Math.max(1, Number(linked?.generation ?? 1));
    let targetGeneration = currentGeneration;
    if (linked?.disabled_reason === "application_deauthorized") {
      stripeAccountId = undefined;
      targetGeneration = currentGeneration + 1;
      const generationUpdate = await admin.from("commerce_connected_accounts")
        .update({ generation: targetGeneration, charges_enabled: false, payouts_enabled: false, details_submitted: false,
          updated_at: new Date().toISOString() }).eq("id", linked.id);
      if (generationUpdate.error) throw new Error("connected_account_generation_update_failed");
    }
    if (stripeAccountId) {
      const existing = await stripe.accounts.retrieve(stripeAccountId);
      if (existing.deleted) {
        stripeAccountId = undefined;
        targetGeneration = currentGeneration + 1;
        const generationUpdate = await admin.from("commerce_connected_accounts")
          .update({ generation: targetGeneration, charges_enabled: false, payouts_enabled: false, details_submitted: false, updated_at: new Date().toISOString() })
          .eq("id", linked.id);
        if (generationUpdate.error) throw new Error("connected_account_generation_update_failed");
      }
    }
    if (!stripeAccountId) {
      const countryForCreate = country || String(linked?.country_code ?? "").toUpperCase();
      if (!/^[A-Z]{2}$/.test(countryForCreate)) return json({ error: "country_code_required" }, 400);
      const account = await stripe.accounts.create({
        type: "express", country: countryForCreate,
        email: userData.user.email ?? undefined,
        capabilities: { card_payments: { requested: true }, transfers: { requested: true } },
        metadata: { pulse_user_id: userData.user.id, pulse_business_id: businessId ?? "" },
      }, { idempotencyKey: `pulse-connect-${businessId ?? userData.user.id}-g${targetGeneration}` });
      stripeAccountId = account.id;
      const upsertPayload = {
        user_id: businessId ? null : userData.user.id, business_id: businessId,
        stripe_account_id: stripeAccountId, country_code: countryForCreate, generation: targetGeneration,
        charges_enabled: account.charges_enabled, payouts_enabled: account.payouts_enabled,
        details_submitted: account.details_submitted, updated_at: new Date().toISOString(),
      };
      const { error } = await admin.from("commerce_connected_accounts").upsert(upsertPayload, { onConflict: businessId ? "business_id" : "user_id" });
      if (error) throw new Error("connected_account_store_failed");
    }
    const accountLink = await stripe.accountLinks.create({
      account: stripeAccountId,
      refresh_url: `${base.toString().replace(/\/$/, "")}/connect/refresh?${businessId ? `business_id=${businessId}` : "creator=1"}`,
      return_url: `${base.toString().replace(/\/$/, "")}/connect/complete?${businessId ? `business_id=${businessId}` : "creator=1"}`,
      type: "account_onboarding",
      collection_options: { fields: "eventually_due" },
    });
    if (!accountLink.url.startsWith("https://connect.stripe.com/")) return json({ error: "unexpected_onboarding_origin" }, 502);
    return json({ onboarding_url: accountLink.url, expires_at: accountLink.expires_at, connected_account: stripeAccountId });
  } catch (error) {
    console.error("connect onboarding failed", error);
    return json({ error: "connect_onboarding_failed" }, 502);
  }
});
