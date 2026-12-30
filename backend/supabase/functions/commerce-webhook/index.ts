import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import Stripe from "npm:stripe@^22";

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });
const sha256 = async (value: string) => Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value)))).map((b) => b.toString(16).padStart(2, "0")).join("");

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const stripeSecret = Deno.env.get("STRIPE_SECRET_KEY") ?? "";
  const webhookSecret = Deno.env.get("STRIPE_WEBHOOK_SECRET") ?? "";
  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!stripeSecret || !webhookSecret || !url || !service) return json({ error: "commerce_webhook_not_configured" }, 503);
  const signature = req.headers.get("stripe-signature") ?? "";
  const rawBody = await req.text();
  let event: Stripe.Event;
  const stripe = new Stripe(stripeSecret);
  try { event = await stripe.webhooks.constructEventAsync(rawBody, signature, webhookSecret, undefined, Stripe.createSubtleCryptoProvider()); }
  catch { return json({ error: "invalid_stripe_signature" }, 400); }
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const payloadHash = await sha256(rawBody);
  const { error: claimError } = await admin.from("commerce_webhook_events").insert({
    provider_event_id: event.id, event_type: event.type, payload_hash: payloadHash,
  });
  if (claimError) {
    if (String((claimError as { code?: string }).code ?? "") === "23505" || /duplicate key/i.test(claimError.message)) return json({ received: true, duplicate: true });
    return json({ error: "webhook_event_claim_failed" }, 500);
  }

  try {
    if (event.type === "checkout.session.completed" || event.type === "checkout.session.async_payment_succeeded") {
      const session = event.data.object as Stripe.Checkout.Session;
      const paymentId = String(session.metadata?.pulse_payment_id ?? session.client_reference_id ?? "");
      if (!/^[0-9a-f-]{36}$/i.test(paymentId)) throw new Error("checkout_metadata_missing_payment_id");
      const paid = event.type === "checkout.session.async_payment_succeeded" ||
        session.payment_status === "paid" || session.payment_status === "no_payment_required";
      if (paid) {
        const { data: payment, error } = await admin.from("commerce_payments").update({
          status: "succeeded", provider_payment_id: typeof session.payment_intent === "string" ? session.payment_intent : null,
          updated_at: new Date().toISOString(),
        }).eq("id", paymentId).in("status", ["created", "pending", "failed", "succeeded"]).select("*").single();
        if (error || !payment) throw new Error("payment_update_failed");
        if (session.mode === "subscription" && typeof session.subscription === "string" && (payment.product_id || payment.creator_tier_id || payment.channel_tier_id)) {
          const creatorSubscription = !!payment.creator_tier_id && !!payment.recipient_id;
          const channelSubscription = !!payment.channel_tier_id && !!payment.channel_id;
          const stripeSubscription = await stripe.subscriptions.retrieve(session.subscription);
          const subscriptionStatus = stripeSubscription.status === "canceled" ? "cancelled" :
            stripeSubscription.status === "incomplete_expired" ? "incomplete_expired" : stripeSubscription.status;
          const { error: subscriptionError } = await admin.from("commerce_subscriptions").upsert({
            payment_id: paymentId, payer_id: payment.payer_id,
            business_id: creatorSubscription || channelSubscription ? null : payment.business_id,
            product_id: creatorSubscription || channelSubscription ? null : payment.product_id,
            creator_id: creatorSubscription ? payment.recipient_id : null,
            creator_tier_id: creatorSubscription ? payment.creator_tier_id : null,
            channel_id: channelSubscription ? payment.channel_id : null,
            channel_tier_id: channelSubscription ? payment.channel_tier_id : null,
            provider_subscription_id: session.subscription,
            status: subscriptionStatus,
            cancel_at_period_end: stripeSubscription.cancel_at_period_end === true,
            current_period_end: stripeSubscription.current_period_end ? new Date(stripeSubscription.current_period_end * 1000).toISOString() : null,
            updated_at: new Date().toISOString(),
          }, { onConflict: "provider_subscription_id" });
          if (subscriptionError) throw new Error("subscription_record_failed");
        }
        if (payment.business_id) {
          const eventBase = {
            business_id: payment.business_id, entity_id: payment.product_id, actor_id: payment.payer_id,
            value_minor: payment.amount_minor, currency: payment.currency,
            metadata: { payment_id: payment.id, type: payment.payment_type },
          };
          if (payment.payment_type === "purchase") {
            const { error: orderError } = await admin.from("business_events").insert({
              ...eventBase, event_key: `stripe-order:${payment.id}`, event_type: "order_created",
            });
            if (orderError && !String(orderError.message).includes("duplicate")) throw orderError;
          }
          const { error: paymentEventError } = await admin.from("business_events").insert({
            ...eventBase, event_key: `stripe-payment:${payment.id}`, event_type: "payment_succeeded",
          });
          if (paymentEventError && !String(paymentEventError.message).includes("duplicate")) throw paymentEventError;
        }
      }
    } else if (event.type === "checkout.session.async_payment_failed") {
      const session = event.data.object as Stripe.Checkout.Session;
      const id = String(session.metadata?.pulse_payment_id ?? session.client_reference_id ?? "");
      if (/^[0-9a-f-]{36}$/i.test(id)) {
        const { error } = await admin.from("commerce_payments").update({ status: "failed", updated_at: new Date().toISOString() })
          .eq("id", id).in("status", ["created", "pending"]);
        if (error) throw new Error("async_payment_failed_update_failed");
      }
    } else if (event.type === "payment_intent.succeeded" || event.type === "payment_intent.payment_failed") {
      const intent = event.data.object as Stripe.PaymentIntent;
      const paymentId = String(intent.metadata?.pulse_payment_id ?? "");
      if (/^[0-9a-f-]{36}$/i.test(paymentId)) {
        const allowedStatuses = event.type === "payment_intent.succeeded" ? ["created", "pending", "failed", "succeeded"] : ["created", "pending"];
        const { error } = await admin.from("commerce_payments").update({
          status: event.type === "payment_intent.succeeded" ? "succeeded" : "failed",
          provider_payment_id: intent.id, updated_at: new Date().toISOString(),
        }).eq("id", paymentId).in("status", allowedStatuses);
        if (error) throw new Error("payment_intent_update_failed");
      }
    } else if (event.type === "checkout.session.expired") {
      const session = event.data.object as Stripe.Checkout.Session;
      const id = String(session.metadata?.pulse_payment_id ?? session.client_reference_id ?? "");
      if (/^[0-9a-f-]{36}$/i.test(id)) await admin.from("commerce_payments").update({ status: "cancelled", updated_at: new Date().toISOString() }).eq("id", id).in("status", ["created", "pending"]);
    } else if (event.type === "charge.refunded") {
      const charge = event.data.object as Stripe.Charge;
      const paymentIntentId = typeof charge.payment_intent === "string" ? charge.payment_intent : charge.payment_intent?.id;
      if (paymentIntentId) {
        const nextStatus = charge.amount_refunded >= charge.amount ? "refunded" : "partially_refunded";
        const { error: paymentUpdateError } = await admin.from("commerce_payments")
          .update({ status: nextStatus, refunded_minor: Math.max(0, Math.min(charge.amount, charge.amount_refunded)), updated_at: new Date().toISOString() }).eq("provider_payment_id", paymentIntentId);
        if (paymentUpdateError) throw new Error("refunded_charge_payment_update_failed");
        // Reconcile refunds whose metadata was created by Pulse. Do not invent rows
        // for refunds initiated directly in the Stripe dashboard.
        for (const refund of charge.refunds?.data ?? []) {
          const refundId = String(refund.metadata?.pulse_refund_id ?? "");
          if (/^[0-9a-f-]{36}$/i.test(refundId)) {
            const status = refund.status === "succeeded" ? "succeeded" : refund.status === "failed" ? "failed" : "pending";
            const { data: currentRefund, error: currentError } = await admin.from("commerce_refunds").select("status").eq("id", refundId).maybeSingle();
            if (currentError) throw new Error("refund_record_lookup_failed");
            const terminal = !!currentRefund && ["succeeded", "failed", "cancelled"].includes(currentRefund.status);
            if (!terminal || currentRefund.status === status) {
              const { error } = await admin.from("commerce_refunds").update({
                status, provider_refund_id: refund.id, failure_code: refund.failure_reason ?? null,
                updated_at: new Date().toISOString(),
              }).eq("id", refundId);
              if (error) throw new Error("refund_record_reconcile_failed");
            }
          }
        }
      }
    } else if (event.type === "refund.created" || event.type === "refund.updated" || event.type === "refund.failed") {
      const refund = event.data.object as Stripe.Refund;
      const pulseRefundId = String(refund.metadata?.pulse_refund_id ?? "");
      if (/^[0-9a-f-]{36}$/i.test(pulseRefundId)) {
        const normalizedRefundStatus = refund.status === "succeeded" ? "succeeded" : refund.status === "failed" ? "failed" : "pending";
        const { data: currentRefund, error: currentRefundError } = await admin.from("commerce_refunds").select("payment_id,status").eq("id", pulseRefundId).maybeSingle();
        if (currentRefundError) throw new Error("refund_webhook_lookup_failed");
        const currentTerminal = !!currentRefund && ["succeeded", "failed", "cancelled"].includes(currentRefund.status);
        const shouldApply = !!currentRefund && (!currentTerminal || currentRefund.status === normalizedRefundStatus);
        const { data: updatedRefund, error: refundUpdateError } = shouldApply
          ? await admin.from("commerce_refunds").update({
              status: normalizedRefundStatus, provider_refund_id: refund.id,
              failure_code: refund.failure_reason ?? null, updated_at: new Date().toISOString(),
            }).eq("id", pulseRefundId).select("payment_id").maybeSingle()
          : { data: currentRefund ? { payment_id: currentRefund.payment_id } : null, error: null };
        if (refundUpdateError) throw new Error("refund_webhook_update_failed");
        if (updatedRefund?.payment_id) {
          const { data: payment, error: paymentLookupError } = await admin.from("commerce_payments").select("id,amount_minor,refunded_minor").eq("id", updatedRefund.payment_id).maybeSingle();
          if (paymentLookupError) throw new Error("refund_payment_lookup_failed");
          if (payment) {
            const { data: refundRows, error: totalsError } = await admin.from("commerce_refunds").select("amount_minor").eq("payment_id", payment.id).eq("status", "succeeded");
            if (totalsError) throw new Error("refund_totals_lookup_failed");
            const refundedMinor = Math.min(Number(payment.amount_minor), Math.max(Number(payment.refunded_minor ?? 0), (refundRows ?? []).reduce((total, row) => total + Number(row.amount_minor ?? 0), 0)));
            const paymentStatus = refundedMinor <= 0 ? "succeeded" : refundedMinor >= Number(payment.amount_minor) ? "refunded" : "partially_refunded";
            const { error: paymentStatusError } = await admin.from("commerce_payments").update({ status: paymentStatus, refunded_minor: refundedMinor, updated_at: new Date().toISOString() }).eq("id", payment.id);
            if (paymentStatusError) throw new Error("refund_payment_status_update_failed");
          }
        }
      }
    } else if (event.type.startsWith("charge.dispute.")) {
      const dispute = event.data.object as Stripe.Dispute;
      const chargeId = typeof dispute.charge === "string" ? dispute.charge : dispute.charge.id;
      const paymentIntentId = typeof dispute.payment_intent === "string" ? dispute.payment_intent : dispute.payment_intent?.id;
      let paymentId: string | null = null;
      if (paymentIntentId) {
        const { data: payment, error: paymentLookupError } = await admin.from("commerce_payments").select("id").eq("provider_payment_id", paymentIntentId).maybeSingle();
        if (paymentLookupError) throw new Error("dispute_payment_lookup_failed");
        paymentId = payment?.id ?? null;
      }
      const { error: disputeError } = await admin.from("commerce_disputes").upsert({
        provider_dispute_id: dispute.id, payment_id: paymentId, provider_charge_id: chargeId,
        amount_minor: dispute.amount, currency: dispute.currency.toUpperCase(), reason: dispute.reason ?? "",
        status: dispute.status, evidence_due_at: dispute.evidence_details?.due_by ? new Date(dispute.evidence_details.due_by * 1000).toISOString() : null,
        updated_at: new Date().toISOString(),
      }, { onConflict: "provider_dispute_id" });
      if (disputeError) throw new Error("dispute_record_upsert_failed");
      if (paymentId) {
        const { data: payment, error: paymentLookupError } = await admin.from("commerce_payments").select("id,amount_minor,refunded_minor").eq("id", paymentId).maybeSingle();
        if (paymentLookupError) throw new Error("dispute_payment_state_lookup_failed");
        if (payment && dispute.status !== "won") {
          const { error } = await admin.from("commerce_payments").update({ status: "disputed", updated_at: new Date().toISOString() }).eq("id", paymentId);
          if (error) throw new Error("dispute_payment_mark_failed");
        } else if (payment && dispute.status === "won") {
          const { data: refundRows, error: refundsError } = await admin.from("commerce_refunds").select("amount_minor").eq("payment_id", paymentId).eq("status", "succeeded");
          if (refundsError) throw new Error("dispute_refund_state_lookup_failed");
          const refundedMinor = Math.min(Number(payment.amount_minor), Math.max(Number(payment.refunded_minor ?? 0), (refundRows ?? []).reduce((total, row) => total + Number(row.amount_minor ?? 0), 0)));
          const nextStatus = refundedMinor >= Number(payment.amount_minor) ? "refunded" : refundedMinor > 0 ? "partially_refunded" : "succeeded";
          const { error } = await admin.from("commerce_payments").update({ status: nextStatus, refunded_minor: refundedMinor, updated_at: new Date().toISOString() }).eq("id", paymentId);
          if (error) throw new Error("dispute_payment_restore_failed");
        }
      }
    } else if (event.type === "customer.subscription.updated" || event.type === "customer.subscription.deleted") {
      const sub = event.data.object as Stripe.Subscription;
      const normalizedStatus = event.type.endsWith("deleted") || sub.status === "canceled" ? "cancelled" :
        sub.status === "incomplete_expired" ? "incomplete_expired" : sub.status;
      const updatePayload = {
        status: normalizedStatus,
        cancel_at_period_end: sub.cancel_at_period_end === true,
        current_period_end: sub.current_period_end ? new Date(sub.current_period_end * 1000).toISOString() : null,
        updated_at: new Date().toISOString(),
      };
      const { data: updatedRows, error: updateError } = await admin.from("commerce_subscriptions")
        .update(updatePayload).eq("provider_subscription_id", sub.id).select("id");
      if (updateError) throw new Error("subscription_status_update_failed");
      // Stripe can deliver subscription.updated before checkout.session.completed.
      // Recover the relationship from server-written subscription metadata so the
      // latest status is not lost and the membership trigger sees the true state.
      if (!updatedRows?.length) {
        const paymentId = String(sub.metadata?.pulse_payment_id ?? "");
        if (!/^[0-9a-f-]{36}$/i.test(paymentId)) throw new Error("subscription_payment_metadata_missing");
        const { data: payment, error: paymentError } = await admin.from("commerce_payments").select("*").eq("id", paymentId).maybeSingle();
        if (paymentError || !payment) throw new Error("subscription_payment_lookup_failed");
        const creatorSubscription = !!payment.creator_tier_id && !!payment.recipient_id;
        const channelSubscription = !!payment.channel_tier_id && !!payment.channel_id;
        if (!payment.product_id && !creatorSubscription && !channelSubscription) throw new Error("subscription_target_missing");
        const { error: insertError } = await admin.from("commerce_subscriptions").upsert({
          payment_id: payment.id, payer_id: payment.payer_id,
          business_id: creatorSubscription || channelSubscription ? null : payment.business_id,
          product_id: creatorSubscription || channelSubscription ? null : payment.product_id,
          creator_id: creatorSubscription ? payment.recipient_id : null,
          creator_tier_id: creatorSubscription ? payment.creator_tier_id : null,
          channel_id: channelSubscription ? payment.channel_id : null,
          channel_tier_id: channelSubscription ? payment.channel_tier_id : null,
          provider_subscription_id: sub.id,
          ...updatePayload,
        }, { onConflict: "provider_subscription_id" });
        if (insertError) throw new Error("subscription_recovery_upsert_failed");
      }
    }
    return json({ received: true });
  } catch (error) {
    // Release the idempotency claim so Stripe can safely retry a failed event.
    await admin.from("commerce_webhook_events").delete().eq("provider_event_id", event.id);
    console.error("commerce webhook processing failed", { eventId: event.id, type: event.type, error });
    return json({ error: "webhook_processing_failed" }, 500);
  }
});
