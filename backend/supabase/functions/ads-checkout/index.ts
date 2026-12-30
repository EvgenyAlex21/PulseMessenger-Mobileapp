import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import Stripe from "npm:stripe@^22";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } });
const uuid = (value: unknown) => typeof value === "string" && /^[0-9a-f-]{36}$/i.test(value);

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(authorization)) return json({ error: "unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL") ?? "", anon = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "", stripeSecret = Deno.env.get("STRIPE_SECRET_KEY") ?? "";
  const returnBase = Deno.env.get("ADS_RETURN_URL") ?? "";
  if (!url || !anon || !service || !stripeSecret || !returnBase) return json({ error: "ads_billing_not_configured" }, 503);
  let returnUrl: URL;
  try { returnUrl = new URL(returnBase); } catch { return json({ error: "invalid_ads_return_url" }, 503); }
  if (returnUrl.protocol !== "https:" || returnUrl.username || returnUrl.password) return json({ error: "invalid_ads_return_url" }, 503);
  let body: Record<string, unknown>;
  try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const businessId = String(body.business_id ?? ""), amountMinor = Number(body.amount_minor ?? 0);
  const currency = String(body.currency ?? "EUR").toUpperCase(), idempotencyKey = String(body.idempotency_key ?? "");
  if (!uuid(businessId) || !uuid(idempotencyKey) || !Number.isSafeInteger(amountMinor) || amountMinor < 500 || amountMinor > 100_000_000 || !/^[A-Z]{3}$/.test(currency)) {
    return json({ error: "invalid_ads_topup_request" }, 400);
  }
  const userClient = createClient(url, anon, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(url, anon, authorization);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: member, error: memberError } = await admin.from("business_members").select("role")
    .eq("business_id", businessId).eq("user_id", userData.user.id).maybeSingle();
  if (memberError) return json({ error: "business_membership_lookup_failed" }, 503);
  if (!member || !["owner", "admin"].includes(String(member.role))) return json({ error: "business_admin_required" }, 403);
  let { data: account, error: accountError } = await admin.from("pulse_ad_accounts")
    .select("id,business_id,billing_currency,status,provider_customer_ref")
    .eq("business_id", businessId).maybeSingle();
  if (accountError) return json({ error: "ad_account_lookup_failed" }, 503);
  if (!account) {
    const { data: createdId, error: createError } = await userClient.rpc("pulse_ads_request_account", { p_business_id: businessId, p_currency: currency });
    if (createError || !createdId) return json({ error: "ad_account_creation_failed" }, 503);
    const lookup = await admin.from("pulse_ad_accounts").select("id,business_id,billing_currency,status,provider_customer_ref").eq("id", createdId).maybeSingle();
    account = lookup.data;
    if (lookup.error || !account) return json({ error: "ad_account_lookup_failed" }, 503);
  }
  if (account.billing_currency !== currency || ["restricted", "closed"].includes(String(account.status))) return json({ error: "ad_account_unavailable_or_currency_mismatch" }, 403);
  const stripe = new Stripe(stripeSecret);
  try {
    let customerId = String(account.provider_customer_ref ?? "");
    if (customerId) {
      try {
        const existing = await stripe.customers.retrieve(customerId);
        if (existing.deleted) customerId = "";
      } catch { customerId = ""; }
    }
    if (!customerId) {
      const customer = await stripe.customers.create({
        email: userData.user.email ?? undefined,
        name: `Pulse business ${businessId}`,
        metadata: { pulse_business_id: businessId, pulse_ad_account_id: String(account.id), pulse_customer_type: "ads" },
      }, { idempotencyKey: `pulse-ads-customer-${account.id}` });
      customerId = customer.id;
      const { error: activateError } = await admin.rpc("pulse_ads_activate_billing_account", {
        p_business_id: businessId, p_provider_customer_ref: customerId,
      });
      if (activateError) throw new Error("ad_billing_account_activation_failed");
    }
    const success = new URL(returnUrl); success.pathname = `${returnUrl.pathname.replace(/\/$/, "")}/ads/billing/success`; success.searchParams.set("session_id", "{CHECKOUT_SESSION_ID}");
    const cancel = new URL(returnUrl); cancel.pathname = `${returnUrl.pathname.replace(/\/$/, "")}/ads/billing/cancel`;
    const session = await stripe.checkout.sessions.create({
      mode: "payment", customer: customerId,
      line_items: [{ quantity: 1, price_data: { currency: currency.toLowerCase(), unit_amount: amountMinor, product_data: { name: "Pulse Ads balance top-up", description: `Prepaid advertising balance for business ${businessId}` } } }],
      success_url: success.toString(), cancel_url: cancel.toString(), client_reference_id: idempotencyKey,
      metadata: { purpose: "pulse_ads_topup", business_id: businessId, ad_account_id: String(account.id), user_id: userData.user.id },
      payment_intent_data: { metadata: { purpose: "pulse_ads_topup", business_id: businessId, ad_account_id: String(account.id), user_id: userData.user.id } },
    }, { idempotencyKey: `pulse-ads-topup-${account.id}-${idempotencyKey}` });
    if (!session.url || !session.url.startsWith("https://checkout.stripe.com/")) return json({ error: "unexpected_checkout_origin" }, 502);
    return json({ checkout_url: session.url, session_id: session.id, amount_minor: amountMinor, currency });
  } catch (error) {
    console.error("ads checkout creation failed", error);
    return json({ error: "ads_checkout_creation_failed" }, 502);
  }
});
