import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";
// Invoke only from a scheduled/authorized server-side job. Do not expose this endpoint publicly.
function json(status: number, body: Record<string, unknown>) { return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } }); }
function safeTarget(value: string): boolean {
  try { const u = new URL(value); const h = u.hostname.toLowerCase(); return u.protocol === "https:" && !u.username && !u.password && (!u.port || u.port === "443") && !/^(127\.|10\.|192\.168\.|169\.254\.|0\.|224\.)/.test(h) && !["localhost"].includes(h) && !/\.(local|internal|localhost|test)$/.test(h) && !/^[0-9.]+$/.test(h) && !h.includes(":") && h.includes("."); } catch { return false; }
}
function isAllowlisted(value: string): boolean {
  try {
    const host = new URL(value).hostname.toLowerCase();
    const allowed = (Deno.env.get("PULSE_BOT_WEBHOOK_HOST_ALLOWLIST") ?? "").split(",").map(x => x.trim().toLowerCase()).filter(Boolean);
    return allowed.length > 0 && allowed.includes(host);
  } catch { return false; }
}
Deno.serve(async (request) => {
  const expected = Deno.env.get("BOT_WEBHOOK_WORKER_SECRET");
  if (!expected || request.headers.get("Authorization") !== `Bearer ${expected}`) return json(401, { error: "unauthorized" });
  const url = Deno.env.get("SUPABASE_URL"), service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !service) return json(503, { error: "server_not_configured" });
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: queue, error } = await admin.rpc("pulse_claim_bot_webhooks", { p_limit: 50 });
  if (error) return json(503, { error: "queue_claim_failed" });
  let delivered = 0, retried = 0, discarded = 0;
  for (const item of queue ?? []) {
    if (!item.webhook_active || !item.webhook_url || !item.payload) {
      await admin.from("pulse_bot_webhook_queue").update({ delivered_at: new Date().toISOString(), claimed_at: null, last_status: 410 }).eq("id", item.queue_id);
      discarded++;
      continue;
    }
    if (!safeTarget(item.webhook_url) || !isAllowlisted(item.webhook_url)) {
      await admin.from("pulse_bot_webhook_queue").update({ delivered_at: new Date().toISOString(), claimed_at: null, last_status: 400 }).eq("id", item.queue_id);
      discarded++;
      continue;
    }
    let status = 0;
    try {
      const response = await fetch(item.webhook_url, {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-Pulse-Bot-Secret": item.secret_hash },
        body: JSON.stringify({ update_id: item.update_id, type: item.update_type, ...((item.payload as object) ?? {}) }),
        signal: AbortSignal.timeout(8000), redirect: "error",
      });
      status = response.status;
    } catch { status = 599; }
    if (status >= 200 && status < 300) {
      const deliveredAt = new Date().toISOString();
      await admin.from("pulse_bot_webhook_queue").update({ delivered_at: deliveredAt, claimed_at: null, last_status: status }).eq("id", item.queue_id);
      // Acknowledge the update row too, so switching from webhook to polling
      // does not replay already accepted webhook deliveries. Receivers should
      // still deduplicate by update_id because delivery is at-least-once if a
      // worker crashes after the remote endpoint accepts the request.
      await admin.from("pulse_bot_updates").update({ delivered_at: deliveredAt }).eq("id", item.update_id).eq("bot_id", item.bot_id);
      delivered++;
    } else {
      const attempts = Number(item.attempts ?? 1);
      await admin.from("pulse_bot_webhook_queue").update({
        claimed_at: null, last_status: status,
        next_attempt_at: new Date(Date.now() + Math.min(3600, 2 ** Math.min(attempts, 11)) * 1000).toISOString(),
        ...(attempts >= 12 ? { delivered_at: new Date().toISOString() } : {}),
      }).eq("id", item.queue_id);
      retried++;
    }
  }
  await admin.rpc("pulse_purge_old_bot_updates", { p_days: 14 });
  return json(200, { ok: true, delivered, retried, discarded, inspected: queue?.length ?? 0 });
});
