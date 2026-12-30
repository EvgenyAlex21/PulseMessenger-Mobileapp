import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";
// Issues short-lived coturn REST credentials. The shared secret never leaves Supabase.
// Required secrets: TURN_URLS (comma-separated turn:/turns: URIs), TURN_SHARED_SECRET.
// Optional: TURN_TTL_SECONDS (300..86400). Each TURN URI is returned to the Android ICE config.
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const encoder = new TextEncoder();
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), {
  status, headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
});
function base64(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary);
}
function validTurnUri(value: string): boolean {
  // TURN URIs use the RFC 7065 form `turn:host:port?transport=udp`.
  // URL() treats `turn:` as an opaque scheme and leaves hostname empty, so
  // validate the authority explicitly instead of relying on URL.hostname.
  if (value.length > 512 || /[\s<>"'@#]/.test(value)) return false;
  const match = value.match(/^turns?:([^/?#]+)(?:\?transport=(udp|tcp))?$/i);
  if (!match) return false;
  const authority = match[1];
  const hostPort = authority.match(/^(\[[0-9a-f:.]+\]|[a-z0-9.-]+):(\d{1,5})$/i);
  if (!hostPort) return false;
  const host = hostPort[1];
  const port = Number(hostPort[2]);
  if (!Number.isInteger(port) || port < 1 || port > 65535) return false;
  if (host.startsWith("[")) {
    // Let the platform's URL parser validate IPv6 syntax only; TURN's custom
    // scheme itself remains parsed manually above.
    try { new URL(`http://${host}:${port}`); return true; } catch { return false; }
  }
  const labels = host.split(".");
  return labels.every(label => label.length >= 1 && label.length <= 63 &&
    /^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?$/i.test(label));
}
Deno.serve(async (request: Request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
  const sharedSecret = Deno.env.get("TURN_SHARED_SECRET");
  const authHeader = request.headers.get("Authorization") ?? "";
  const configured = Deno.env.get("TURN_URLS") ?? Deno.env.get("TURN_URL") ?? "";
  const turnUrls = [...new Set(configured.split(",").map(v => v.trim()).filter(validTurnUri))].slice(0, 8);
  const requestedTtl = Number(Deno.env.get("TURN_TTL_SECONDS") ?? "3600");
  const ttlSeconds = Number.isFinite(requestedTtl) ? Math.min(Math.max(Math.floor(requestedTtl), 300), 86400) : 3600;
  if (!supabaseUrl || !anonKey || !sharedSecret || turnUrls.length === 0) {
    return json({ error: "turn_not_configured", relay_available: false }, 503);
  }
  if (!authHeader.startsWith("Bearer ")) return json({ error: "unauthorized" }, 401);
  const userClient = createClient(supabaseUrl, anonKey, {
    global: { headers: { Authorization: authHeader } },
    auth: { persistSession: false, autoRefreshToken: false },
  });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(supabaseUrl, anonKey, authHeader);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);
  const expiry = Math.floor(Date.now() / 1000) + ttlSeconds;
  const username = `${expiry}:${userData.user.id}`;
  try {
    const key = await crypto.subtle.importKey("raw", encoder.encode(sharedSecret), { name: "HMAC", hash: "SHA-1" }, false, ["sign"]);
    const signature = new Uint8Array(await crypto.subtle.sign("HMAC", key, encoder.encode(username)));
    return json({ urls: turnUrls, username, credential: base64(signature), ttl: ttlSeconds, expires_at: expiry, relay_available: true });
  } catch {
    return json({ error: "turn_credential_issue_failed", relay_available: false }, 503);
  }
});
