import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });
const encoder = new TextEncoder();
const hex = (bytes: Uint8Array) => Array.from(bytes).map((b) => b.toString(16).padStart(2, "0")).join("");
const safeEqual = (a: string, b: string) => {
  if (a.length !== b.length) return false;
  let diff = 0; for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
};

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const secret = Deno.env.get("OPS_MONITOR_HMAC_SECRET") ?? "";
  const url = Deno.env.get("SUPABASE_URL") ?? "", service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (secret.length < 32 || !url || !service) return json({ error: "monitor_ingest_not_configured" }, 503);
  const timestamp = req.headers.get("x-pulse-timestamp") ?? "", supplied = (req.headers.get("x-pulse-signature") ?? "").replace(/^sha256=/, "");
  if (!/^\d{10}$/.test(timestamp) || Math.abs(Date.now() / 1000 - Number(timestamp)) > 300 || !/^[0-9a-f]{64}$/.test(supplied)) return json({ error: "invalid_monitor_signature" }, 401);
  const raw = await req.text();
  const key = await crypto.subtle.importKey("raw", encoder.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const expected = hex(new Uint8Array(await crypto.subtle.sign("HMAC", key, encoder.encode(`${timestamp}.${raw}`))));
  if (!safeEqual(expected, supplied)) return json({ error: "invalid_monitor_signature" }, 401);
  let body: Record<string, unknown>; try { body = JSON.parse(raw); } catch { return json({ error: "invalid_json" }, 400); }
  const eventId = typeof body.event_id === "string" && /^[0-9a-f-]{36}$/i.test(body.event_id) ? body.event_id : "";
  if (!eventId) return json({ error: "monitor_event_id_required" }, 400);
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const payloadHash = hex(new Uint8Array(await crypto.subtle.digest("SHA-256", encoder.encode(raw))));
  const { data: claimState, error: claimError } = await admin.rpc("pulse_ops_claim_monitor_event", {
    p_event_id: eventId, p_payload_sha256: payloadHash,
  });
  if (claimError) return json({ error: "monitor_event_claim_failed" }, 503);
  if (claimState === "duplicate") return json({ ok: true, duplicate: true });
  if (claimState === "in_progress") return json({ error: "monitor_event_in_progress", retryable: true }, 409);
  if (claimState === "payload_conflict") return json({ error: "monitor_event_id_payload_conflict" }, 409);
  if (claimState !== "claimed") return json({ error: "invalid_monitor_claim_state" }, 503);
  const { data, error } = await admin.rpc("pulse_ops_record_health_check", {
    p_service_key: String(body.service_key ?? ""), p_check_name: String(body.check_name ?? ""),
    p_status: String(body.status ?? "unknown"), p_latency_ms: body.latency_ms == null ? null : Number(body.latency_ms),
    p_region: String(body.region ?? "global"), p_details_redacted: body.details_redacted && typeof body.details_redacted === "object" ? body.details_redacted : {},
  });
  const { error: finishError } = await admin.rpc("pulse_ops_finish_monitor_event", {
    p_event_id: eventId, p_payload_sha256: payloadHash, p_success: !error,
  });
  if (error || finishError) return json({ error: "health_check_record_failed", retryable: true }, 503);
  return json({ ok: true, check_id: data });
});
