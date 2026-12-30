import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import Stripe from "npm:stripe@^22";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } });
const uuid = (v: unknown) => typeof v === "string" && /^[0-9a-f-]{36}$/i.test(v);

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ")) return json({ error: "unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const anon = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const stripeSecret = Deno.env.get("STRIPE_SECRET_KEY") ?? "";
  const returnBase = Deno.env.get("COMMERCE_RETURN_URL") ?? "";
  if (!url || !anon || !service || !stripeSecret || !returnBase) return json({ error: "commerce_not_configured", required: ["STRIPE_SECRET_KEY", "COMMERCE_RETURN_URL"] }, 503);
  let returnUrl: URL;
  try { returnUrl = new URL(returnBase); } catch { return json({ error: "invalid_commerce_return_url" }, 503); }
  if (returnUrl.protocol !== "https:" || returnUrl.username || returnUrl.password) return json({ error: "invalid_commerce_return_url" }, 503);
  const userClient = createClient(url, anon, { global: { headers: { Authorization: authorization } } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(url, anon, authorization);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);
  let body: any;
  try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const action = String(body?.action ?? "");
  const idempotencyKey = String(body?.idempotency_key ?? "");
  const currency = String(body?.currency ?? "EUR").toLowerCase();
  if (!["purchase", "subscription", "tip", "creator_subscription", "channel_subscription"].includes(action) || !uuid(idempotencyKey) || !/^[a-z]{3}$/.test(currency)) return json({ error: "invalid_checkout_request" }, 400);
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: existing, error: existingError } = await admin.from("commerce_payments").select("id,provider_session_id,status,payment_type,amount_minor,currency,product_id,business_id,recipient_id,creator_tier_id,channel_id,channel_tier_id").eq("payer_id", userData.user.id).eq("idempotency_key", idempotencyKey).maybeSingle();
  if (existingError) return json({ error: "payment_idempotency_lookup_failed" }, 500);
  const stripe = new Stripe(stripeSecret);
  let amountMinor = 0;
  let description = "";
  let productId: string | null = null;
  let creatorTierId: string | null = null;
  let channelTierId: string | null = null;
  let channelId: string | null = null;
  let businessId: string | null = null;
  let recipientId: string | null = null;
  let recurring: string | null = null;
  if (action === "tip") {
    recipientId = String(body?.recipient_id ?? "");
    amountMinor = Number(body?.amount_minor ?? 0);
    if (!uuid(recipientId) || recipientId === userData.user.id || !Number.isSafeInteger(amountMinor) || amountMinor < 100 || amountMinor > 100_000_000) return json({ error: "invalid_tip" }, 400);
    const { data: profile, error } = await admin.from("creator_monetization").select("enabled,currency,min_tip_minor").eq("creator_id", recipientId).maybeSingle();
    if (error || !profile?.enabled || profile.currency.toLowerCase() !== currency || amountMinor < profile.min_tip_minor) return json({ error: "creator_tips_unavailable" }, 403);
    description = "Чаевые автору Pulse";
  } else if (action === "creator_subscription") {
    creatorTierId = String(body?.creator_tier_id ?? "");
    if (!uuid(creatorTierId)) return json({ error: "invalid_creator_tier" }, 400);
    const { data: tier, error } = await admin.from("creator_subscription_tiers")
      .select("id,creator_id,title,amount_minor,currency,billing_interval,is_active")
      .eq("id", creatorTierId).eq("is_active", true).maybeSingle();
    if (error || !tier || tier.creator_id === userData.user.id) return json({ error: "creator_subscription_unavailable" }, 404);
    recipientId = String(tier.creator_id);
    amountMinor = Number(tier.amount_minor);
    if (!Number.isSafeInteger(amountMinor) || amountMinor < 100 || tier.currency.toLowerCase() !== currency || !["month", "year"].includes(tier.billing_interval)) return json({ error: "invalid_creator_tier_price" }, 400);
    recurring = tier.billing_interval;
    description = `Подписка автора: ${String(tier.title).slice(0, 100)}`;
  } else if (action === "channel_subscription") {
    channelTierId = String(body?.channel_tier_id ?? "");
    if (!uuid(channelTierId)) return json({ error: "invalid_channel_tier" }, 400);
    const { data: tier, error: tierError } = await admin.from("channel_subscription_tiers")
      .select("id,channel_id,title,amount_minor,currency,billing_interval,is_active")
      .eq("id", channelTierId).eq("is_active", true).maybeSingle();
    if (tierError || !tier) return json({ error: "channel_subscription_unavailable" }, 404);
    const { data: channel, error: channelError } = await admin.from("pulse_channels")
      .select("id,owner_id,title,subscription_required").eq("id", tier.channel_id).maybeSingle();
    if (channelError || !channel || channel.subscription_required !== true || channel.owner_id === userData.user.id) {
      return json({ error: "channel_subscription_unavailable" }, 403);
    }
    channelId = String(channel.id);
    recipientId = String(channel.owner_id);
    amountMinor = Number(tier.amount_minor);
    if (!Number.isSafeInteger(amountMinor) || amountMinor < 100 || tier.currency.toLowerCase() !== currency || !["month", "year"].includes(tier.billing_interval)) {
      return json({ error: "invalid_channel_tier_price" }, 400);
    }
    recurring = tier.billing_interval;
    description = `Подписка на канал: ${String(channel.title).slice(0, 80)} — ${String(tier.title).slice(0, 80)}`;
  } else {
    productId = String(body?.product_id ?? "");
    if (!uuid(productId)) return json({ error: "invalid_product" }, 400);
    const { data: product, error } = await admin.from("business_products")
      .select("id,business_id,title,product_type,price_minor,currency,billing_interval,is_active,is_public,business_profiles!inner(owner_id,is_published)")
      .eq("id", productId).eq("is_active", true).maybeSingle();
    if (error || !product) return json({ error: "product_not_found" }, 404);
    const profile = Array.isArray(product.business_profiles) ? product.business_profiles[0] : product.business_profiles;
    if (!product.is_public || !profile?.is_published || profile.owner_id === userData.user.id) return json({ error: "product_not_available" }, 403);
    businessId = String(product.business_id);
    amountMinor = Number(product.price_minor);
    if (!Number.isSafeInteger(amountMinor) || amountMinor < 1 || product.currency.toLowerCase() !== currency) return json({ error: "invalid_product_price" }, 400);
    if (action === "subscription") {
      if (product.product_type !== "subscription" || !["week", "month", "year"].includes(product.billing_interval)) return json({ error: "subscription_not_available" }, 400);
      recurring = product.billing_interval;
    } else if (product.product_type === "subscription") return json({ error: "subscription_requires_subscription_checkout" }, 400);
    description = String(product.title).slice(0, 300);
  }
  // Use only server-configured connected accounts; client input never selects a Stripe destination.
  let connectQuery = admin.from("commerce_connected_accounts").select("stripe_account_id,charges_enabled,payouts_enabled,details_submitted");
  connectQuery = businessId ? connectQuery.eq("business_id", businessId) : connectQuery.eq("user_id", recipientId ?? "");
  const { data: connected, error: connectError } = await connectQuery.maybeSingle();
  if (connectError || !connected || !connected.charges_enabled || !connected.payouts_enabled || !connected.details_submitted) {
    return json({ error: "recipient_payouts_not_configured", action: "connect_onboarding_required" }, 409);
  }
  const feeBps = Number(Deno.env.get("COMMERCE_PLATFORM_FEE_BPS") ?? "500");
  if (!Number.isInteger(feeBps) || feeBps < 0 || feeBps > 1000) return json({ error: "invalid_platform_fee_configuration" }, 503);
  if (existing) {
    const expectedType = action === "creator_subscription" ? "subscription" : action;
    if (existing.payment_type !== expectedType || Number(existing.amount_minor) !== amountMinor || String(existing.currency).toLowerCase() !== currency ||
      (existing.product_id ?? null) !== productId || (existing.business_id ?? null) !== businessId ||
      (existing.recipient_id ?? null) !== recipientId || (existing.creator_tier_id ?? null) !== creatorTierId ||
      (existing.channel_id ?? null) !== channelId || (existing.channel_tier_id ?? null) !== channelTierId) {
      return json({ error: "idempotency_key_reused_with_different_parameters" }, 409);
    }
  }

  let paymentId = String(existing?.id ?? "");
  if (!paymentId) {
    const { data: payment, error } = await admin.from("commerce_payments").insert({
      payer_id: userData.user.id, recipient_id: recipientId, business_id: businessId, product_id: productId,
      creator_tier_id: creatorTierId, channel_id: channelId, channel_tier_id: channelTierId,
      payment_type: action === "creator_subscription" ? "subscription" : action,
      amount_minor: amountMinor, currency: currency.toUpperCase(), status: "created",
      idempotency_key: idempotencyKey, description,
    }).select("id").single();
    if (error || !payment?.id) return json({ error: "payment_record_failed" }, 500);
    paymentId = String(payment.id);
  }
  const mode = (action === "subscription" || action === "creator_subscription" || action === "channel_subscription") ? "subscription" : "payment";
  const lineItem: any = {
    price_data: {
      currency,
      unit_amount: amountMinor,
      product_data: { name: description || "Pulse purchase" },
      ...(recurring ? { recurring: { interval: recurring } } : {}),
    }, quantity: 1,
  };
  try {
    const checkout = await stripe.checkout.sessions.create({
      mode,
      line_items: [lineItem],
      client_reference_id: paymentId,
      customer_email: userData.user.email ?? undefined,
      success_url: `${returnUrl.toString().replace(/\/$/, "")}/success?session_id={CHECKOUT_SESSION_ID}`,
      cancel_url: `${returnUrl.toString().replace(/\/$/, "")}/cancel?payment_id=${encodeURIComponent(paymentId)}`,
      metadata: { pulse_payment_id: paymentId, pulse_payer_id: userData.user.id, pulse_payment_type: action, pulse_business_id: businessId ?? "", pulse_recipient_id: recipientId ?? "", pulse_creator_tier_id: creatorTierId ?? "", pulse_channel_id: channelId ?? "", pulse_channel_tier_id: channelTierId ?? "" },
      ...(mode === "subscription" ? { subscription_data: {
        metadata: { pulse_payment_id: paymentId, pulse_business_id: businessId ?? "", pulse_creator_tier_id: creatorTierId ?? "", pulse_recipient_id: recipientId ?? "", pulse_channel_id: channelId ?? "", pulse_channel_tier_id: channelTierId ?? "" },
        transfer_data: { destination: connected.stripe_account_id },
        application_fee_percent: feeBps / 100,
      } } : {
        payment_intent_data: {
          metadata: { pulse_payment_id: paymentId, pulse_payer_id: userData.user.id, pulse_payment_type: action,
            pulse_business_id: businessId ?? "", pulse_recipient_id: recipientId ?? "" },
          transfer_data: { destination: connected.stripe_account_id },
          application_fee_amount: Math.floor(amountMinor * feeBps / 10000),
        },
      }),
    }, { idempotencyKey: `pulse-${paymentId}` });
    if (!checkout.url) throw new Error("stripe_checkout_url_missing");
    // A very fast webhook may mark the payment succeeded before this request
    // persists the Checkout Session ID. Never downgrade a webhook-confirmed success.
    const { data: updated, error: updateError } = await admin.from("commerce_payments")
      .update({ provider_session_id: checkout.id, status: "pending", updated_at: new Date().toISOString() })
      .eq("id", paymentId).in("status", ["created", "pending", "failed"]).select("id").maybeSingle();
    if (updateError) throw new Error("payment_session_update_failed");
    if (!updated) {
      const { data: current, error: currentError } = await admin.from("commerce_payments").select("status")
        .eq("id", paymentId).maybeSingle();
      if (currentError || current?.status !== "succeeded") throw new Error("payment_state_changed_unexpectedly");
    }
    return json({ payment_id: paymentId, checkout_url: checkout.url });
  } catch (error) {
    console.error("commerce checkout failed", error);
    // Do not race a signed webhook and overwrite a confirmed payment.
    await admin.from("commerce_payments").update({ status: "failed", updated_at: new Date().toISOString() })
      .eq("id", paymentId).in("status", ["created", "pending"]);
    return json({ error: "checkout_creation_failed" }, 502);
  }
});
