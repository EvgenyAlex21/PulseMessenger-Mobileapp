import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import Stripe from "npm:stripe@^22";
import { createHash } from "node:crypto";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });
Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const secret = Deno.env.get("STRIPE_SECRET_KEY") ?? "", webhookSecret = Deno.env.get("STRIPE_CONNECT_WEBHOOK_SECRET") ?? "";
  const url = Deno.env.get("SUPABASE_URL") ?? "", service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!secret || !webhookSecret || !url || !service) return json({ error: "connect_webhook_not_configured" }, 503);
  const raw = await req.text();
  const stripe = new Stripe(secret);
  let event: Stripe.Event;
  try { event = await stripe.webhooks.constructEventAsync(raw, req.headers.get("stripe-signature") ?? "", webhookSecret, undefined, Stripe.createSubtleCryptoProvider()); }
  catch { return json({ error: "invalid_stripe_signature" }, 400); }
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const payloadHash = createHash("sha256").update(raw).digest("hex");
  const { error: claimError } = await admin.from("commerce_webhook_events").insert({ provider_event_id: event.id, event_type: event.type, payload_hash: payloadHash });
  if (claimError) {
    if (String((claimError as { code?: string }).code ?? "") === "23505" || /duplicate key/i.test(claimError.message)) return json({ received: true, duplicate: true });
    return json({ error: "event_claim_failed" }, 500);
  }
  try {
    if (event.type === "account.updated") {
      const account = event.data.object as Stripe.Account;
      const { error } = await admin.from("commerce_connected_accounts").update({
        charges_enabled: account.charges_enabled, payouts_enabled: account.payouts_enabled,
        details_submitted: account.details_submitted, disabled_reason: account.requirements?.disabled_reason ?? null,
        updated_at: new Date().toISOString(),
      }).eq("stripe_account_id", account.id);
      if (error) throw error;
    } else if (event.type === "account.application.deauthorized") {
      // For Connect deauthorization the connected account is carried by event.account;
      // event.data.object is the platform Application, not the connected account.
      const accountId = typeof event.account === "string" ? event.account : null;
      if (accountId) {
        const { error } = await admin.from("commerce_connected_accounts").update({
          charges_enabled: false, payouts_enabled: false, details_submitted: false,
          disabled_reason: "application_deauthorized", updated_at: new Date().toISOString(),
        }).eq("stripe_account_id", accountId);
        if (error) throw error;
      }
    } else if (event.type.startsWith("payout.") || event.type.startsWith("transfer.")) {
      const movement = event.data.object as { id: string; amount?: number; currency?: string; status?: string };
      const status = String(movement.status ?? event.type.split(".")[1] ?? "unknown").slice(0, 40);
      const isPayout = event.type.startsWith("payout.");
      const { error } = await admin.from("commerce_payout_events").upsert({
        provider_event_id: event.id,
        stripe_account_id: typeof event.account === "string" ? event.account : null,
        transfer_id: isPayout ? null : movement.id,
        payout_id: isPayout ? movement.id : null,
        event_type: event.type,
        status,
        amount_minor: Math.max(0, Number(movement.amount ?? 0)),
        currency: String(movement.currency ?? "EUR").toUpperCase(),
        occurred_at: new Date(event.created * 1000).toISOString(),
        payload_hash: payloadHash,
      }, { onConflict: "provider_event_id" });
      if (error) throw error;
    }
    return json({ received: true });
  } catch (error) {
    await admin.from("commerce_webhook_events").delete().eq("provider_event_id", event.id);
    console.error("connect webhook failed", { eventId: event.id, type: event.type, error });
    return json({ error: "connect_webhook_processing_failed" }, 500);
  }
});
