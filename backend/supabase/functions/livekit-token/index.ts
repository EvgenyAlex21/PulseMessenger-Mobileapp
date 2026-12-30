import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json" } });

function b64url(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}
function encode(value: unknown): string {
  return b64url(new TextEncoder().encode(JSON.stringify(value)));
}
async function signLiveKitToken(apiKey: string, apiSecret: string, identity: string, room: string) {
  const now = Math.floor(Date.now() / 1000);
  const header = encode({ alg: "HS256", typ: "JWT" });
  const payload = encode({
    iss: apiKey, sub: identity, nbf: now - 5, iat: now, exp: now + 600,
    name: identity,
    video: { room, roomJoin: true, canPublish: true, canSubscribe: true, canPublishData: true },
  });
  const data = `${header}.${payload}`;
  const key = await crypto.subtle.importKey(
    "raw", new TextEncoder().encode(apiSecret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"],
  );
  const signature = new Uint8Array(await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(data)));
  return `${data}.${b64url(signature)}`;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const auth = req.headers.get("Authorization") ?? "";
  if (!auth.startsWith("Bearer ")) return json({ error: "unauthorized" }, 401);

  const supabaseUrl = Deno.env.get("SUPABASE_URL")!;
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY")!;
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
  const apiKey = Deno.env.get("LIVEKIT_API_KEY")!;
  const apiSecret = Deno.env.get("LIVEKIT_API_SECRET")!;
  const livekitUrl = Deno.env.get("LIVEKIT_URL")!;
  if (![supabaseUrl, anonKey, serviceKey, apiKey, apiSecret, livekitUrl].every(Boolean)) {
    return json({ error: "server_not_configured", missing: [
      !supabaseUrl ? "SUPABASE_URL" : null,
      !anonKey ? "SUPABASE_ANON_KEY" : null,
      !serviceKey ? "SUPABASE_SERVICE_ROLE_KEY" : null,
      !apiKey ? "LIVEKIT_API_KEY" : null,
      !apiSecret ? "LIVEKIT_API_SECRET" : null,
      !livekitUrl ? "LIVEKIT_URL" : null,
    ].filter(Boolean) }, 503);
  }
  if (!/^wss:\/\//i.test(livekitUrl) && !/^https:\/\//i.test(livekitUrl)) {
    return json({ error: "invalid_livekit_url", hint: "LIVEKIT_URL должен начинаться с wss:// или https://" }, 503);
  }

  const userClient = createClient(supabaseUrl, anonKey, { global: { headers: { Authorization: auth } } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(supabaseUrl, anonKey, auth);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);

  let body: { room_id?: string };
  try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  if (!body.room_id || !/^[0-9a-f-]{36}$/i.test(body.room_id)) return json({ error: "invalid_room_id" }, 400);

  const admin = createClient(supabaseUrl, serviceKey);
  const { data: room, error: roomError } = await admin.from("group_call_rooms")
    .select("id,chat_id,livekit_room,status,created_by").eq("id", body.room_id).maybeSingle();
  if (roomError || !room || room.status === "ended") return json({ error: "room_not_found" }, 404);

  const [{ data: membership, error: membershipError }, { data: e2e, error: e2eError }] = await Promise.all([
    admin.from("chat_members").select("user_id")
      .eq("chat_id", room.chat_id).eq("user_id", userData.user.id).maybeSingle(),
    admin.from("pulse_e2e_conversations").select("state").eq("chat_id", room.chat_id).maybeSingle(),
  ]);
  if (membershipError || e2eError) return json({ error: "call_preflight_failed" }, 503);
  if (!membership) return json({ error: "forbidden" }, 403);
  if (e2e?.state === "active") return json({ error: "e2e_media_calls_not_supported" }, 409);

  const { data: existingParticipant } = await admin.from("group_call_participants")
    .select("role,is_banned").eq("room_id", room.id).eq("user_id", userData.user.id).maybeSingle();
  if (existingParticipant?.is_banned) return json({ error: "removed_from_conference" }, 403);
  const role = userData.user.id === room.created_by ? "host" : existingParticipant?.role === "moderator" ? "moderator" : "participant";
  const { error: participantError } = await admin.from("group_call_participants").upsert({
    room_id: room.id, user_id: userData.user.id, role,
    joined_at: new Date().toISOString(), last_seen_at: new Date().toISOString(), left_at: null,
  }, { onConflict: "room_id,user_id" });
  if (participantError) return json({ error: "participant_registration_failed" }, 500);

  const token = await signLiveKitToken(apiKey, apiSecret, userData.user.id, room.livekit_room);
  return json({ room_id: room.id, token, server_url: livekitUrl, room_name: room.livekit_room, expires_in: 600 });
});
