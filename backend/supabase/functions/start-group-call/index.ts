import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";
const headers = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const reply = (data: unknown, status = 200) => new Response(JSON.stringify(data), { status, headers: { ...headers, "Content-Type": "application/json" } });
Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers });
  if (req.method !== "POST") return reply({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ")) return reply({ error: "unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL")!, anon = Deno.env.get("SUPABASE_ANON_KEY")!, service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
  const userClient = createClient(url, anon, { global: { headers: { Authorization: authorization } } });
  const { data: authData, error: authError } = await userClient.auth.getUser();
  if (authError || !authData.user) return reply({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(url, anon, authorization);
  if (!mfa.allowed) return reply({ error: mfa.error }, mfa.status);
  let body: { chat_id?: string };
  try { body = await req.json(); } catch { return reply({ error: "invalid_json" }, 400); }
  if (!body.chat_id || !/^[0-9a-f-]{36}$/i.test(body.chat_id)) return reply({ error: "invalid_chat_id" }, 400);
  const admin = createClient(url, service);
  const [{ data: member, error: memberError }, { data: e2e, error: e2eError }] = await Promise.all([
    admin.from("chat_members").select("user_id").eq("chat_id", body.chat_id).eq("user_id", authData.user.id).maybeSingle(),
    admin.from("pulse_e2e_conversations").select("state").eq("chat_id", body.chat_id).maybeSingle(),
  ]);
  if (memberError || e2eError) return reply({ error: "call_preflight_failed" }, 503);
  if (!member) return reply({ error: "forbidden" }, 403);
  if (e2e?.state === "active") return reply({ error: "e2e_media_calls_not_supported", message: "Групповые звонки пока недоступны в чатах с активным MLS E2E." }, 409);
  const roomName = `pulse-${crypto.randomUUID()}`;
  const { data: room, error } = await admin.from("group_call_rooms").insert({ chat_id: body.chat_id, livekit_room: roomName, created_by: authData.user.id, status: "active", started_at: new Date().toISOString() }).select("id,chat_id,livekit_room,status,created_at").single();
  if (error || !room) return reply({ error: "room_create_failed", detail: error?.message }, 500);
  const { error: participantError } = await admin.from("group_call_participants").insert({ room_id: room.id, user_id: authData.user.id, role: "host", joined_at: new Date().toISOString() });
  if (participantError) {
    await admin.from("group_call_rooms").delete().eq("id", room.id);
    return reply({ error: "participant_create_failed" }, 500);
  }
  return reply({ room });
});
