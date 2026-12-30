import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });

async function hmac(secret: string, value: string): Promise<string> {
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return Array.from(new Uint8Array(await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(value)))).map((b) => b.toString(16).padStart(2, "0")).join("");
}
Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const cron = Deno.env.get("BUSINESS_CRM_CRON_SECRET") ?? "";
  const signing = Deno.env.get("BUSINESS_CRM_SIGNING_SECRET") ?? "";
  const allow = new Set((Deno.env.get("BUSINESS_CRM_ALLOWED_HOSTS") ?? "").split(",").map((x) => x.trim().toLowerCase()).filter(Boolean));
  if (!cron || req.headers.get("x-business-crm-secret") !== cron) return json({ error: "unauthorized" }, 401);
  if (!signing || allow.size === 0) return json({ error: "crm_delivery_not_configured" }, 503);
  const url = Deno.env.get("SUPABASE_URL") ?? ""; const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: jobs, error } = await admin.rpc("claim_business_crm_delivery_jobs", { p_limit: 50 });
  if (error) return json({ error: "crm_job_claim_failed" }, 500);
  let sent = 0, failed = 0, rejected = 0;
  for (const job of (jobs ?? [])) {
    try {
      const target = new URL(String(job.endpoint_url));
      if (target.protocol !== "https:" || target.port && target.port !== "443" || !allow.has(target.hostname.toLowerCase()) || target.username || target.password) {
        rejected++;
        await admin.from("business_crm_delivery_jobs").update({ status: "failed", last_error: "endpoint_not_allowlisted", locked_at: null }).eq("id", job.job_id);
        continue;
      }
      const event = {
        id: job.event_id, key: job.event_key, type: job.event_type, business_id: job.business_id,
        entity_id: job.entity_id, actor_id: job.actor_id, value_minor: job.value_minor,
        currency: job.currency, metadata: job.metadata, created_at: job.event_created_at,
      };
      const payload = JSON.stringify({ id: job.job_id, event });
      const signature = await hmac(signing, payload);
      const response = await fetch(target, {
        method: "POST", redirect: "error", signal: AbortSignal.timeout(10000),
        headers: { "Content-Type": "application/json", "X-Pulse-Event": String(job.event_type), "X-Pulse-Signature": `sha256=${signature}`, "Idempotency-Key": String(job.event_key) },
        body: payload,
      });
      if (!response.ok) {
        const providerError = new Error(`crm_http_${response.status}`) as Error & { status?: number };
        providerError.status = response.status;
        throw providerError;
      }
      await response.body?.cancel().catch(() => undefined);
      const { error: sentError } = await admin.from("business_crm_delivery_jobs").update({ status: "sent", sent_at: new Date().toISOString(), locked_at: null, last_error: null }).eq("id", job.job_id);
      if (sentError) throw new Error("crm_delivery_state_update_failed");
      sent++;
    } catch (e) {
      const attempts = Number(job.attempts ?? 1);
      const providerStatus = e && typeof e === "object" && "status" in e ? Number((e as { status?: unknown }).status) : 0;
      const retryableStatus = providerStatus === 0 || providerStatus === 408 || providerStatus === 425 || providerStatus === 429 || providerStatus >= 500;
      const retry = attempts < 10 && retryableStatus;
      await admin.from("business_crm_delivery_jobs").update({ status: retry ? "pending" : "failed", sent_at: null, locked_at: null,
        available_at: new Date(Date.now() + Math.min(3600, 2 ** attempts * 15) * 1000).toISOString(),
        last_error: (e instanceof Error ? e.message : "delivery_error").slice(0, 200) }).eq("id", job.job_id);
      failed++;
    }
  }
  return json({ claimed: jobs?.length ?? 0, sent, failed, rejected });
});
