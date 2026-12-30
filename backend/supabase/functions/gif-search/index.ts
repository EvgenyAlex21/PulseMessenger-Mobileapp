import { serve } from "https://deno.land/std@0.224.0/http/server.ts";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), {
  status, headers: { ...cors, "Content-Type": "application/json" },
});

serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const tenorKey = Deno.env.get("TENOR_API_KEY") ?? "";
  const authorization = req.headers.get("Authorization") ?? "";
  if (!supabaseUrl.startsWith("https://") || !anonKey || !tenorKey || !authorization.startsWith("Bearer ")) {
    return json({ error: "GIF search is not configured or request is unauthenticated" }, 503);
  }
  // Validate user JWT; never expose the Tenor key to the Android application.
  const auth = await fetch(`${supabaseUrl.replace(/\/$/, "")}/auth/v1/user`, {
    headers: { apikey: anonKey, Authorization: authorization },
  });
  if (!auth.ok) return json({ error: "Unauthorized" }, 401);
  const identity = await auth.json().catch(() => null);
  if (!identity?.id) return json({ error: "Unauthorized" }, 401);

  const input = await req.json().catch(() => null);
  const query = typeof input?.query === "string" ? input.query.trim().slice(0, 80) : "";
  const limit = Math.max(1, Math.min(Number(input?.limit) || 24, 24));
  if (query.length < 2) return json({ items: [] });
  const url = new URL("https://tenor.googleapis.com/v2/search");
  url.searchParams.set("key", tenorKey);
  url.searchParams.set("client_key", "pulse_messenger");
  url.searchParams.set("q", query);
  url.searchParams.set("limit", String(limit));
  url.searchParams.set("media_filter", "gif,tinygif,mp4");
  url.searchParams.set("contentfilter", "medium");
  const result = await fetch(url, { signal: AbortSignal.timeout(8_000) }).catch(() => null);
  if (!result?.ok) return json({ error: "GIF provider is temporarily unavailable" }, 502);
  const payload = await result.json().catch(() => null);
  const items = (Array.isArray(payload?.results) ? payload.results : []).flatMap((item: any) => {
    const formats = item?.media_formats ?? {};
    const candidate = formats.gif?.url ?? formats.tinygif?.url ?? formats.mp4?.url;
    if (typeof candidate !== "string") return [];
    let parsed: URL;
    try { parsed = new URL(candidate); } catch { return []; }
    if (parsed.protocol !== "https:" || !(parsed.hostname === "media.tenor.com" || parsed.hostname.endsWith(".tenor.com"))) return [];
    const mime = parsed.pathname.toLowerCase().endsWith(".mp4") ? "video/mp4" : "image/gif";
    return [{ id: String(item.id ?? crypto.randomUUID()), title: String(item.title ?? "GIF").slice(0, 100), url: parsed.toString(), mime_type: mime }];
  });
  return json({ items });
});
