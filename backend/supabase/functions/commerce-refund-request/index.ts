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
  if (!authorization.startsWith("Bearer ")) return json({ error: "unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const anon = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const stripeSecret = Deno.env.get("STRIPE_SECRET_KEY") ?? "";
  if (!url || !anon || !service || !stripeSecret) return json({ error: "commerce_refund_not_configured" }, 503);
  const userClient = createClient(url, anon, { global: { headers: { Authorization: authorization } } });
  const { data: authData, error: authError } = await userClient.auth.getUser();
  if (authError || !authData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(url, anon, authorization);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);
  let body: Record<string, unknown>;
  try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const paymentId = body.payment_id;
  const idempotencyKey = body.idempotency_key;
  const reason = String(body.reason ?? "requested_by_customer");
  if (!uuid(paymentId) || !uuid(idempotencyKey) || !["requested_by_customer", "duplicate", "fraudulent", "other"].includes(reason)) return json({ error: "invalid_refund_request" }, 400);

  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: payment, error: paymentError } = await admin.from("commerce_payments").select("id,payer_id,business_id,provider,provider_payment_id,amount_minor,refunded_minor,currency,status").eq("id", paymentId).maybeSingle();
  if (paymentError) return json({ error: "payment_lookup_failed" }, 500);
  if (!payment) return json({ error: "payment_not_found" }, 404);
  let authorized = payment.payer_id === authData.user.id;
  if (!authorized && payment.business_id) {
    const { data: member, error: memberError } = await admin.from("business_members").select("role").eq("business_id", payment.business_id).eq("user_id", authData.user.id).maybeSingle();
    if (memberError) return json({ error: "authorization_check_failed" }, 500);
    authorized = !!member && ["owner", "admin"].includes(member.role);
  }
  if (!authorized) return json({ error: "forbidden" }, 403);
  if (payment.provider !== "stripe" || typeof payment.provider_payment_id !== "string" || !payment.provider_payment_id.startsWith("pi_")) return json({ error: "unsupported_payment_provider" }, 409);

  const { data: existingByKey, error: keyError } = await admin.from("commerce_refunds").select("id,payment_id,status,provider_refund_id,amount_minor").eq("created_by", authData.user.id).eq("idempotency_key", idempotencyKey).maybeSingle();
  if (keyError) return json({ error: "refund_idempotency_lookup_failed" }, 500);
  let refundId: string;
  let refundAmount: number;
  if (existingByKey) {
    if (existingByKey.payment_id !== paymentId) return json({ error: "idempotency_key_reused" }, 409);
    if (existingByKey.status !== "requested" || existingByKey.provider_refund_id) {
      return json({ refund_id: existingByKey.id, status: existingByKey.status, amount_minor: existingByKey.amount_minor, duplicate: true });
    }
    // Recover a request whose process died after inserting the local row but before
    // receiving Stripe's response. Stripe's idempotency key below makes this safe.
    refundId = existingByKey.id;
    refundAmount = Number(existingByKey.amount_minor);
  } else {
    if (!["succeeded", "partially_refunded"].includes(payment.status)) return json({ error: "payment_not_refundable" }, 409);
    const { data: active, error: activeError } = await admin.from("commerce_refunds").select("id,payment_id,status,provider_refund_id,amount_minor").eq("payment_id", paymentId).in("status", ["requested", "pending"]).limit(1).maybeSingle();
    if (activeError) return json({ error: "refund_state_lookup_failed" }, 500);
    if (active && active.status === "requested" && !active.provider_refund_id) {
      // Resume an interrupted provider call even if the mobile client generated a new
      // request UUID after a timeout. The Stripe idempotency key is tied to refund_id.
      refundId = active.id;
      refundAmount = Number(active.amount_minor);
    } else if (active) return json({ error: "refund_already_in_progress" }, 409);
    const { data: succeeded, error: sumError } = await admin.from("commerce_refunds").select("amount_minor").eq("payment_id", paymentId).eq("status", "succeeded");
    if (sumError) return json({ error: "refund_total_lookup_failed" }, 500);
    if (!active) {
      const alreadyRefunded = Math.max(Number(payment.refunded_minor ?? 0), (succeeded ?? []).reduce((sum, row) => sum + Number(row.amount_minor ?? 0), 0));
      refundAmount = Number(payment.amount_minor) - alreadyRefunded;
      if (!Number.isSafeInteger(refundAmount) || refundAmount <= 0) return json({ error: "payment_fully_refunded" }, 409);
      const { data: refund, error: insertError } = await admin.from("commerce_refunds").insert({
        payment_id: paymentId, created_by: authData.user.id, amount_minor: refundAmount, currency: payment.currency,
        reason, status: "requested", idempotency_key: idempotencyKey,
      }).select("id").single();
      if (insertError || !refund) {
        if (String((insertError as { code?: string } | null)?.code ?? "") === "23505") return json({ error: "refund_already_in_progress" }, 409);
        return json({ error: "refund_request_create_failed" }, 500);
      }
      refundId = refund.id;
    }
  }
  if (!Number.isSafeInteger(refundAmount) || refundAmount <= 0 || refundAmount > Number(payment.amount_minor)) return json({ error: "invalid_refund_amount" }, 409);
  const stripe = new Stripe(stripeSecret);
  try {
    const stripeReason = reason === "other" ? "requested_by_customer" : reason;
    const created = await stripe.refunds.create({
      payment_intent: payment.provider_payment_id,
      amount: refundAmount,
      reason: stripeReason as Stripe.RefundCreateParams.Reason,
      metadata: { pulse_refund_id: refundId, pulse_payment_id: paymentId },
    }, { idempotencyKey: `pulse-refund-${refundId}` });
    const { error: updateError } = await admin.from("commerce_refunds").update({
      status: created.status === "succeeded" ? "succeeded" : "pending",
      provider_refund_id: created.id, updated_at: new Date().toISOString(),
    }).eq("id", refundId);
    if (updateError) throw updateError;
    if (created.status === "succeeded") {
      const { data: succeededRows, error: totalsError } = await admin.from("commerce_refunds").select("amount_minor").eq("payment_id", paymentId).eq("status", "succeeded");
      if (totalsError) throw totalsError;
      const total = Math.min(Number(payment.amount_minor), Math.max(Number(payment.refunded_minor ?? 0), (succeededRows ?? []).reduce((sum, row) => sum + Number(row.amount_minor ?? 0), 0)));
      const paymentStatus = total >= Number(payment.amount_minor) ? "refunded" : "partially_refunded";
      const { error: paymentUpdateError } = await admin.from("commerce_payments").update({ status: paymentStatus, refunded_minor: total, updated_at: new Date().toISOString() }).eq("id", paymentId);
      if (paymentUpdateError) throw paymentUpdateError;
    }
    return json({ refund_id: refundId, provider_refund_id: created.id, status: created.status, amount_minor: refundAmount });
  } catch (error) {
    const code = error && typeof error === "object" && "code" in error ? String((error as { code?: unknown }).code ?? "provider_error") : "provider_error";
    const statusCode = error && typeof error === "object" && "statusCode" in error ? Number((error as { statusCode?: unknown }).statusCode) : 0;
    const terminal = statusCode >= 400 && statusCode < 500 && statusCode !== 429;
    await admin.from("commerce_refunds").update({ status: terminal ? "failed" : "requested", failure_code: code.slice(0, 100), updated_at: new Date().toISOString() }).eq("id", refundId);
    console.error("refund request failed", { refundId, paymentId, code, retryable: !terminal });
    return json({ error: "refund_provider_failed", refund_id: refundId }, 502);
  }
});
