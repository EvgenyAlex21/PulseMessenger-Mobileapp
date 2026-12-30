import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });
const hex = (bytes: Uint8Array) => Array.from(bytes).map((b) => b.toString(16).padStart(2, "0")).join("");
const safeEqual = (a: string, b: string) => {
  if (a.length !== b.length) return false;
  let diff = 0; for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
};
Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const expected = Deno.env.get("PULSE_OPS_CRON_SECRET") ?? "";
  if (expected.length < 32 || !safeEqual(req.headers.get("x-pulse-cron-secret") ?? "", expected)) return json({ error: "forbidden" }, 403);
  const url = Deno.env.get("SUPABASE_URL") ?? "", service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!url || !service) return json({ error: "ops_maintenance_not_configured" }, 503);
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: escalationsCreated, error: escalationError } = await admin.rpc("pulse_ops_escalate_unacknowledged", { p_after_minutes: 10 });
  if (escalationError) return json({ error: "ops_escalation_failed" }, 503);

  const destination = Deno.env.get("PULSE_OPS_ALERT_WEBHOOK_URL") ?? "";
  const signingSecret = Deno.env.get("PULSE_OPS_ALERT_WEBHOOK_SECRET") ?? "";
  if (!destination || signingSecret.length < 32) {
    // Keep outbox rows pending. Missing delivery configuration is explicit, never a fake send.
    return json({ ok: true, escalations_created: Number(escalationsCreated ?? 0), webhook_delivery: "not_configured" });
  }
  let webhook: URL;
  try { webhook = new URL(destination); } catch { return json({ error: "invalid_ops_webhook_url" }, 503); }
  if (webhook.protocol !== "https:" || webhook.username || webhook.password) return json({ error: "invalid_ops_webhook_url" }, 503);

  const { data: batch, error: leaseError } = await admin.rpc("pulse_ops_lease_pending_escalations", { p_limit: 25 });
  if (leaseError) return json({ error: "ops_escalation_lease_failed" }, 503);
  let delivered = 0, failed = 0;
  for (const event of batch ?? []) {
    const payload = JSON.stringify({
      event: "pulse.ops.escalation",
      escalation_id: event.escalation_id,
      incident: { key: event.incident_key, severity: event.severity, title: event.title,
        summary: event.summary, service_key: event.service_key },
      target_user_id: event.target_user_id,
      escalation_level: event.escalation_level,
      attempt: event.attempt_count,
      created_at: new Date().toISOString(),
    });
    const timestamp = String(Math.floor(Date.now() / 1000));
    const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(signingSecret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
    const signature = hex(new Uint8Array(await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(`${timestamp}.${payload}`))));
    let ok = false, providerReference: string | null = null, errorCode = "webhook_delivery_failed";
    try {
      const response = await fetch(webhook, {
        method: "POST",
        headers: { "Content-Type": "application/json", "Cache-Control": "no-store",
          "Idempotency-Key": `pulse-ops-escalation-${event.escalation_id}`,
          "X-Pulse-Timestamp": timestamp, "X-Pulse-Signature": `sha256=${signature}` },
        body: payload,
        signal: AbortSignal.timeout(8_000),
      });
      ok = response.ok;
      providerReference = response.headers.get("x-request-id") ?? response.headers.get("x-message-id");
      if (!response.ok) errorCode = `webhook_http_${response.status}`;
    } catch (error) {
      errorCode = error instanceof Error ? `webhook_${error.name.toLowerCase()}` : "webhook_network_error";
    }
    const { error: finishError } = await admin.rpc("pulse_ops_finish_escalation_delivery", {
      p_escalation_id: event.escalation_id, p_success: ok, p_error: errorCode, p_provider_reference: providerReference,
    });
    if (!finishError && ok) delivered++; else failed++;
  }
  return json({ ok: true, escalations_created: Number(escalationsCreated ?? 0), webhook_delivered: delivered, webhook_failed: failed });
});
