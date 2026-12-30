// Issues short-lived coturn REST credentials. The shared secret never leaves Supabase.
// Configure: TURN_URL, TURN_SHARED_SECRET, optional TURN_TTL_SECONDS.
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const encoder = new TextEncoder();

function base64(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary);
}

Deno.serve(async (request: Request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") {
    return new Response(JSON.stringify({ error: "Method not allowed" }), {
      status: 405,
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  }

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
  const configuredTurnUrls = Deno.env.get("TURN_URLS") ?? Deno.env.get("TURN_URL") ?? "";
  const turnUrls = configuredTurnUrls.split(",").map((value) => value.trim())
    .filter((value) => value.startsWith("turn:") || value.startsWith("turns:"))
    .slice(0, 8);
  const sharedSecret = Deno.env.get("TURN_SHARED_SECRET");
  const requestedTtl = Number(Deno.env.get("TURN_TTL_SECONDS") ?? "3600");
  const ttlSeconds = Number.isFinite(requestedTtl)
    ? Math.min(Math.max(requestedTtl, 300), 86400)
    : 3600;
  const authHeader = request.headers.get("Authorization");

  if (!supabaseUrl || !anonKey || turnUrls.length === 0 || !sharedSecret || !authHeader?.startsWith("Bearer ")) {
    return new Response(JSON.stringify({ error: "TURN service is not configured" }), {
      status: 503,
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  }

  // Verify the access token with Supabase Auth; never trust a user id sent in the request body.
  const userResponse = await fetch(`${supabaseUrl}/auth/v1/user`, {
    headers: { apikey: anonKey, Authorization: authHeader },
  });
  if (!userResponse.ok) {
    return new Response(JSON.stringify({ error: "Unauthorized" }), {
      status: 401,
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  }

  const user = await userResponse.json();
  if (!user?.id) {
    return new Response(JSON.stringify({ error: "Unauthorized" }), {
      status: 401,
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  }

  const expiry = Math.floor(Date.now() / 1000) + ttlSeconds;
  // Coturn REST API: username is <expiry>:<account-id>, password = base64(HMAC-SHA1(username)).
  const username = `${expiry}:${user.id}`;
  const hmacKey = await crypto.subtle.importKey(
    "raw",
    encoder.encode(sharedSecret),
    { name: "HMAC", hash: "SHA-1" },
    false,
    ["sign"],
  );
  const signature = new Uint8Array(await crypto.subtle.sign("HMAC", hmacKey, encoder.encode(username)));
  const credential = base64(signature);

  return new Response(JSON.stringify({ urls: turnUrls, username, credential, ttl: ttlSeconds }), {
    status: 200,
    headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
});
