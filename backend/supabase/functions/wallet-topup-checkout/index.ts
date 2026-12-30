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
  const returnBase = Deno.env.get("WALLET_RETURN_URL") ?? "";
  if (!url || !anon || !service || !stripeSecret || !returnBase) return json({ error: "wallet_topup_not_configured" }, 503);
  let returnUrl: URL; try { returnUrl = new URL(returnBase); } catch { return json({ error: "invalid_wallet_return_url" }, 503); }
  if (returnUrl.protocol !== "https:" || returnUrl.username || returnUrl.password) return json({ error: "invalid_wallet_return_url" }, 503);
  const userClient = createClient(url, anon, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(url, anon, authorization);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);
  let body: Record<string, unknown>; try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const amountMinor = Number(body.amount_minor ?? 0), currency = String(body.currency ?? "EUR").toUpperCase(), idempotencyKey = String(body.idempotency_key ?? "");
  if (!Number.isSafeInteger(amountMinor) || amountMinor < 500 || amountMinor > 100_000_000 || !/^[A-Z]{3}$/.test(currency) || !uuid(idempotencyKey)) return json({ error: "invalid_wallet_topup" }, 400);
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: runtime, error: runtimeError } = await admin.from("pulse_wallet_runtime")
    .select("provider_topups_enabled,legal_review_passed,psp_live_acceptance_passed").eq("singleton", true).maybeSingle();
  if (runtimeError) return json({ error: "wallet_runtime_state_unavailable" }, 503);
  if (!runtime?.provider_topups_enabled || !runtime.legal_review_passed || !runtime.psp_live_acceptance_passed) return json({ error: "wallet_topups_disabled_pending_legal_and_psp_acceptance" }, 403);
  const stripe = new Stripe(stripeSecret);
  const success = new URL(returnUrl); success.pathname = `${returnUrl.pathname.replace(/\/$/, "")}/wallet/topup/success`; success.searchParams.set("session_id", "{CHECKOUT_SESSION_ID}");
  const cancel = new URL(returnUrl); cancel.pathname = `${returnUrl.pathname.replace(/\/$/, "")}/wallet/topup/cancel`;
  try {
    const session = await stripe.checkout.sessions.create({
      mode: "payment", customer_email: userData.user.email ?? undefined,
      line_items: [{ quantity: 1, price_data: { currency: currency.toLowerCase(), unit_amount: amountMinor, product_data: { name: "Pulse wallet top-up" } } }],
      success_url: success.toString(), cancel_url: cancel.toString(), client_reference_id: idempotencyKey,
      metadata: { purpose: "pulse_wallet_topup", user_id: userData.user.id, amount_minor: String(amountMinor), currency },
      payment_intent_data: { metadata: { purpose: "pulse_wallet_topup", user_id: userData.user.id, amount_minor: String(amountMinor), currency } },
    }, { idempotencyKey: `pulse-wallet-topup-${userData.user.id}-${idempotencyKey}` });
    if (!session.url || !session.url.startsWith("https://checkout.stripe.com/")) return json({ error: "unexpected_checkout_origin" }, 502);
    return json({ checkout_url: session.url, session_id: session.id, amount_minor: amountMinor, currency });
  } catch (error) {
    console.error("wallet topup checkout failed", error);
    return json({ error: "wallet_topup_checkout_failed" }, 502);
  }
});
