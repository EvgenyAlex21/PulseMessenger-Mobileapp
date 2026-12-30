import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import Stripe from "npm:stripe@^22";
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });
const uuid = (value: unknown) => typeof value === "string" && /^[0-9a-f-]{36}$/i.test(value);

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const stripeSecret = Deno.env.get("STRIPE_SECRET_KEY") ?? "", webhookSecret = Deno.env.get("WALLET_STRIPE_WEBHOOK_SECRET") ?? "";
  const url = Deno.env.get("SUPABASE_URL") ?? "", service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!stripeSecret || !webhookSecret || !url || !service) return json({ error: "wallet_webhook_not_configured" }, 503);
  const rawBody = await req.text(), signature = req.headers.get("stripe-signature") ?? "";
  const stripe = new Stripe(stripeSecret);
  let event: Stripe.Event;
  try { event = await stripe.webhooks.constructEventAsync(rawBody, signature, webhookSecret, undefined, Stripe.createSubtleCryptoProvider()); }
  catch { return json({ error: "invalid_stripe_signature" }, 400); }
  if (event.type !== "checkout.session.completed" && event.type !== "checkout.session.async_payment_succeeded") return json({ received: true, ignored: true });
  const session = event.data.object as Stripe.Checkout.Session;
  if (session.mode !== "payment" || session.metadata?.purpose !== "pulse_wallet_topup") return json({ received: true, ignored: true });
  if (session.payment_status !== "paid" && event.type !== "checkout.session.async_payment_succeeded") return json({ received: true, payment_pending: true });
  const userId = String(session.metadata?.user_id ?? ""), amount = Number(session.amount_total ?? 0), currency = String(session.currency ?? "").toUpperCase();
  if (!uuid(userId) || !Number.isSafeInteger(amount) || amount < 1 || !/^[A-Z]{3}$/.test(currency)) return json({ error: "invalid_wallet_topup_metadata" }, 400);
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { error } = await admin.rpc("pulse_wallet_post_provider_credit", {
    p_provider: "stripe", p_provider_event_id: event.id, p_user_id: userId,
    p_amount_minor: amount, p_currency: currency, p_payment_reference: session.id,
  });
  if (error) {
    console.error("wallet provider credit failed", { eventId: event.id, code: error.code });
    return json({ error: "wallet_balance_credit_failed" }, 500);
  }
  return json({ received: true, credited: true, event_id: event.id });
});
