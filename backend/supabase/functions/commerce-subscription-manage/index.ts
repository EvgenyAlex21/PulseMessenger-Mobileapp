import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import Stripe from "npm:stripe@^22";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } });
const uuid = (value: unknown) => typeof value === "string" && /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(authorization)) return json({ error: "unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL") ?? "", anon = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "", stripeSecret = Deno.env.get("STRIPE_SECRET_KEY") ?? "";
  if (!url || !anon || !service || !stripeSecret) return json({ error: "subscription_management_not_configured" }, 503);
  const userClient = createClient(url, anon, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(url, anon, authorization);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);
  let body: Record<string, unknown>;
  try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const action = String(body.action ?? "list");
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });

  if (action === "list") {
    const { data, error } = await admin.from("commerce_subscriptions")
      .select("id,provider_subscription_id,status,current_period_end,cancel_at_period_end,business_id,product_id,creator_id,creator_tier_id,channel_id,channel_tier_id")
      .eq("payer_id", userData.user.id).order("created_at", { ascending: false }).limit(100);
    if (error) return json({ error: "subscription_list_failed" }, 500);
    const items = [];
    for (const row of data ?? []) {
      let title = "Подписка Pulse";
      if (row.product_id) {
        const { data: product } = await admin.from("business_products").select("title").eq("id", row.product_id).maybeSingle();
        if (product?.title) title = String(product.title).slice(0, 100);
      } else if (row.creator_tier_id) {
        const { data: tier } = await admin.from("creator_subscription_tiers").select("title").eq("id", row.creator_tier_id).maybeSingle();
        if (tier?.title) title = `Подписка автора: ${String(tier.title).slice(0, 80)}`;
      } else if (row.channel_tier_id) {
        const { data: tier } = await admin.from("channel_subscription_tiers").select("title,channel_id").eq("id", row.channel_tier_id).maybeSingle();
        if (tier?.title) {
          const { data: channel } = await admin.from("pulse_channels").select("title").eq("id", tier.channel_id).maybeSingle();
          title = `Канал: ${String(channel?.title ?? "Pulse").slice(0, 60)} — ${String(tier.title).slice(0, 60)}`;
        }
      }
      items.push({ id: row.id, title, status: row.status, current_period_end: row.current_period_end,
        cancel_at_period_end: row.cancel_at_period_end === true, can_manage: !!row.provider_subscription_id });
    }
    return json({ subscriptions: items });
  }

  if (!new Set(["cancel", "resume"]).has(action)) return json({ error: "unsupported_action" }, 400);
  const subscriptionId = String(body.subscription_id ?? "");
  const idempotencyKey = String(body.idempotency_key ?? "");
  if (!uuid(subscriptionId) || !uuid(idempotencyKey)) return json({ error: "invalid_subscription_request" }, 400);
  const { data: row, error: lookupError } = await admin.from("commerce_subscriptions")
    .select("id,payer_id,provider_subscription_id,status,cancel_at_period_end")
    .eq("id", subscriptionId).eq("payer_id", userData.user.id).maybeSingle();
  if (lookupError) return json({ error: "subscription_lookup_failed" }, 500);
  if (!row || !row.provider_subscription_id) return json({ error: "subscription_not_found" }, 404);
  if (row.status === "cancelled" || row.status === "unpaid") return json({ error: "subscription_not_active" }, 409);

  const stripe = new Stripe(stripeSecret);
  try {
    const current = await stripe.subscriptions.retrieve(row.provider_subscription_id);
    if (current.status === "canceled" || current.status === "incomplete_expired") return json({ error: "subscription_not_active" }, 409);
    const cancelAtPeriodEnd = action === "cancel";
    const updated = await stripe.subscriptions.update(current.id, { cancel_at_period_end: cancelAtPeriodEnd },
      { idempotencyKey: `pulse-subscription-${subscriptionId}-${action}-${idempotencyKey}` });
    const { error: saveError } = await admin.from("commerce_subscriptions").update({
      cancel_at_period_end: updated.cancel_at_period_end,
      status: updated.status === "canceled" ? "cancelled" : updated.status,
      current_period_end: updated.current_period_end ? new Date(updated.current_period_end * 1000).toISOString() : null,
      updated_at: new Date().toISOString(),
    }).eq("id", subscriptionId).eq("payer_id", userData.user.id);
    if (saveError) throw saveError;
    return json({ subscription_id: subscriptionId, cancel_at_period_end: updated.cancel_at_period_end,
      status: updated.status === "canceled" ? "cancelled" : updated.status, current_period_end: updated.current_period_end ? new Date(updated.current_period_end * 1000).toISOString() : null });
  } catch (error) {
    console.error("subscription management failed", { subscriptionId, action, error });
    return json({ error: "subscription_update_failed" }, 502);
  }
});
