// Invoke from Supabase Cron or an external scheduler. Never expose the service-role key.
const projectUrl = Deno.env.get("SUPABASE_URL") ?? "";
const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const cronSecret = Deno.env.get("CHANNEL_PUBLISH_CRON_SECRET") ?? "";

Deno.serve(async (req) => {
  if (!projectUrl || !serviceRoleKey || !cronSecret) return new Response("Function is not configured", { status: 503 });
  if (req.method !== "POST" || req.headers.get("x-cron-secret") !== cronSecret) return new Response("Unauthorized", { status: 401 });
  const rpc = await fetch(`${projectUrl.replace(/\/$/, "")}/rest/v1/rpc/publish_due_channel_posts`, {
    method: "POST",
    headers: { apikey: serviceRoleKey, Authorization: `Bearer ${serviceRoleKey}`, "Content-Type": "application/json" },
    body: "{}",
  });
  const body = await rpc.text();
  if (!rpc.ok) return new Response(body || "Publishing failed", { status: 502 });
  return new Response(JSON.stringify({ published: Number(body || 0) }), { headers: { "Content-Type": "application/json" } });
});
