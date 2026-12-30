import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json" } });
function b64url(bytes: Uint8Array): string { let s = ""; for (const b of bytes) s += String.fromCharCode(b); return btoa(s).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_"); }
function encode(v: unknown): string { return b64url(new TextEncoder().encode(JSON.stringify(v))); }
async function roomAdminToken(key: string, secret: string, room: string) {
  const now = Math.floor(Date.now() / 1000), h = encode({ alg: "HS256", typ: "JWT" });
  const p = encode({ iss: key, sub: "pulse-server", nbf: now - 5, iat: now, exp: now + 60, video: { room, roomJoin: true, roomAdmin: true } });
  const data = `${h}.${p}`;
  const cryptoKey = await crypto.subtle.importKey("raw", new TextEncoder().encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = new Uint8Array(await crypto.subtle.sign("HMAC", cryptoKey, new TextEncoder().encode(data)));
  return `${data}.${b64url(sig)}`;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ")) return json({ error: "unauthorized" }, 401);
  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "", anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "", apiKey = Deno.env.get("LIVEKIT_API_KEY") ?? "";
  const apiSecret = Deno.env.get("LIVEKIT_API_SECRET") ?? "", livekitUrl = Deno.env.get("LIVEKIT_URL") ?? "";
  if (![supabaseUrl, anonKey, serviceKey, apiKey, apiSecret, livekitUrl].every(Boolean)) return json({ error: "server_not_configured" }, 503);
  const userClient = createClient(supabaseUrl, anonKey, { global: { headers: { Authorization: authorization } } });
  const { data: authData, error: authError } = await userClient.auth.getUser();
  if (authError || !authData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(supabaseUrl, anonKey, authorization);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);
  let body: { room_id?: string; target_user_id?: string; action?: string };
  try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  if (!body.room_id || !/^[0-9a-f-]{36}$/i.test(body.room_id)) return json({ error: "invalid_room_id" }, 400);
  const action = body.action ?? "list";
  if (!["list", "mute", "remove", "promote_moderator", "demote_moderator", "leave"].includes(action)) return json({ error: "invalid_action" }, 400);

  const admin = createClient(supabaseUrl, serviceKey);
  const { data: room, error: roomError } = await admin.from("group_call_rooms").select("id,chat_id,livekit_room,status,created_by").eq("id", body.room_id).maybeSingle();
  if (roomError || !room || room.status === "ended") return json({ error: "room_not_found" }, 404);
  const userId = authData.user.id;
  const [{ data: membership }, { data: caller }] = await Promise.all([
    admin.from("chat_members").select("role").eq("chat_id", room.chat_id).eq("user_id", userId).maybeSingle(),
    admin.from("group_call_participants").select("role,left_at,is_banned").eq("room_id", room.id).eq("user_id", userId).maybeSingle(),
  ]);
  if (!membership || !caller || caller.left_at != null || caller.is_banned) return json({ error: "forbidden" }, 403);
  const isHost = room.created_by === userId || caller.role === "host";
  const canManage = isHost || ["owner", "admin"].includes(membership.role ?? "") || caller.role === "moderator";
  const canPromote = isHost || membership.role === "owner";

  if (action === "leave") {
    await admin.from("group_call_participants").update({ left_at: new Date().toISOString() }).eq("room_id", room.id).eq("user_id", userId);
    if (isHost) {
      const { data: next } = await admin.from("group_call_participants").select("user_id").eq("room_id", room.id).is("left_at", null).eq("is_banned", false).neq("user_id", userId).order("joined_at", { ascending: true }).limit(1).maybeSingle();
      if (next?.user_id) {
        await admin.from("group_call_participants").update({ role: "host" }).eq("room_id", room.id).eq("user_id", next.user_id);
        await admin.from("group_call_rooms").update({ created_by: next.user_id }).eq("id", room.id);
      } else await admin.from("group_call_rooms").update({ status: "ended", ended_at: new Date().toISOString() }).eq("id", room.id);
    }
    return json({ ok: true });
  }
  if (action !== "list" && !canManage) return json({ error: "forbidden" }, 403);

  const httpUrl = livekitUrl.replace(/^wss:/i, "https:").replace(/^ws:/i, "http:").replace(/\/$/, "");
  const token = await roomAdminToken(apiKey, apiSecret, room.livekit_room);
  const roomService = async (method: string, payload: Record<string, unknown>) => {
    const response = await fetch(`${httpUrl}/twirp/livekit.RoomService/${method}`, { method: "POST", headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" }, body: JSON.stringify(payload) });
    const raw = await response.text();
    if (!response.ok) throw new Error(`livekit_${method}_${response.status}: ${raw.slice(0, 250)}`);
    return raw ? JSON.parse(raw) as Record<string, unknown> : {};
  };
  try {
    if (["mute", "remove", "promote_moderator", "demote_moderator"].includes(action)) {
      const targetId = body.target_user_id ?? "";
      if (!/^[0-9a-f-]{36}$/i.test(targetId) || targetId === userId) return json({ error: "invalid_target" }, 400);
      const { data: target } = await admin.from("group_call_participants").select("role,left_at,is_banned").eq("room_id", room.id).eq("user_id", targetId).maybeSingle();
      if (!target || target.left_at != null || target.is_banned || target.role === "host") return json({ error: "target_not_manageable" }, 404);
      if (caller.role === "moderator" && target.role !== "participant") return json({ error: "insufficient_role" }, 403);
      if (["promote_moderator", "demote_moderator"].includes(action) && !canPromote) return json({ error: "owner_only" }, 403);
      if (action === "promote_moderator" && target.role !== "participant") return json({ error: "target_not_participant" }, 409);
      if (action === "demote_moderator" && target.role !== "moderator") return json({ error: "target_not_moderator" }, 409);
      if (action === "mute") {
        const live = await roomService("ListParticipants", { room: room.livekit_room });
        const participant = ((live.participants as Array<Record<string, unknown>>) ?? []).find((p) => p.identity === targetId);
        if (!participant) return json({ error: "participant_not_connected" }, 409);
        const tracks = (participant.tracks as Array<Record<string, unknown>>) ?? [];
        const mics = tracks.filter((t) => t.source === "MICROPHONE" && typeof t.sid === "string");
        if (!mics.length) return json({ error: "microphone_track_not_found" }, 409);
        for (const track of mics) await roomService("MutePublishedTrack", { room: room.livekit_room, identity: targetId, track_sid: track.sid, muted: true });
      } else if (action === "remove") {
        // Revoke the current participant permissions before disconnecting. A removed
        // identity is also blocked by livekit-token from obtaining a fresh JWT.
        await roomService("UpdateParticipant", {
          room: room.livekit_room, identity: targetId,
          permission: { can_publish: false, can_subscribe: false, can_publish_data: false },
        });
        await roomService("RemoveParticipant", { room: room.livekit_room, identity: targetId });
        await admin.from("group_call_participants").update({ left_at: new Date().toISOString(), is_banned: true }).eq("room_id", room.id).eq("user_id", targetId);
      } else {
        await admin.from("group_call_participants").update({ role: action === "promote_moderator" ? "moderator" : "participant" }).eq("room_id", room.id).eq("user_id", targetId);
      }
    }
    const live = await roomService("ListParticipants", { room: room.livekit_room });
    const connected = (live.participants as Array<Record<string, unknown>>) ?? [];
    const ids = connected.map((p) => String(p.identity ?? "")).filter((id) => /^[0-9a-f-]{36}$/i.test(id));
    const { data: roster } = ids.length ? await admin.from("group_call_participants").select("user_id,role").eq("room_id", room.id).in("user_id", ids) : { data: [] };
    const { data: profiles } = ids.length ? await admin.from("profiles").select("id,display_name,username").in("id", ids) : { data: [] };
    const rosterRows = (roster ?? []) as Array<{ user_id: string; role: string }>;
    const profileRows = (profiles ?? []) as Array<{ id: string; display_name?: string; username?: string }>;
    const roles = new Map<string, string>(rosterRows.map((p) => [p.user_id, p.role]));
    const names = new Map<string, { display_name?: string; username?: string }>(profileRows.map((p) => [p.id, p]));
    const participants = connected.map((p) => {
      const id = String(p.identity ?? ""), profile = names.get(id);
      const tracks = (p.tracks as Array<Record<string, unknown>>) ?? [];
      const microphone = tracks.find((t) => t.source === "MICROPHONE");
      return { user_id: id, display_name: profile?.display_name || profile?.username || String(p.name || "Участник"), role: roles.get(id) ?? (id === room.created_by ? "host" : "participant"), microphone_muted: microphone ? Boolean(microphone.muted) : true };
    });
    return json({ ok: true, can_manage: canManage, can_promote: canPromote, participants });
  } catch (error) {
    return json({ error: "livekit_operation_failed", detail: String(error).slice(0, 300) }, 502);
  }
});
