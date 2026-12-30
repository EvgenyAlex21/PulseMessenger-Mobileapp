import { createClient } from "npm:@supabase/supabase-js@2";

const supabaseUrl = Deno.env.get("SUPABASE_URL")!;
const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const webhookSecret = Deno.env.get("PULSE_WEBHOOK_SECRET")!;
const serviceAccountJson = Deno.env.get("FIREBASE_SERVICE_ACCOUNT")!;

const adminDb = createClient(supabaseUrl, serviceRoleKey, {
  auth: { persistSession: false, autoRefreshToken: false },
});

let cachedAccessToken: { token: string; expiresAt: number } | null = null;

function base64Url(value: string | Uint8Array): string {
  const bytes = typeof value === "string" ? new TextEncoder().encode(value) : value;
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/g, "");
}

async function getFcmAccessToken(serviceAccount: Record<string, string>): Promise<string> {
  if (cachedAccessToken && cachedAccessToken.expiresAt > Date.now() + 60_000) {
    return cachedAccessToken.token;
  }
  const now = Math.floor(Date.now() / 1000);
  const unsignedJwt = `${base64Url(JSON.stringify({ alg: "RS256", typ: "JWT" }))}.${base64Url(JSON.stringify({
    iss: serviceAccount.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  }))}`;
  const pem = serviceAccount.private_key.replace(/-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\s/g, "");
  const keyBytes = Uint8Array.from(atob(pem), (char) => char.charCodeAt(0));
  const privateKey = await crypto.subtle.importKey(
    "pkcs8",
    keyBytes,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = new Uint8Array(await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    privateKey,
    new TextEncoder().encode(unsignedJwt),
  ));
  const assertion = `${unsignedJwt}.${base64Url(signature)}`;
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  const data = await response.json();
  if (!response.ok || !data.access_token) throw new Error("Unable to obtain Firebase OAuth access token");
  cachedAccessToken = { token: data.access_token as string, expiresAt: Date.now() + Number(data.expires_in ?? 3600) * 1000 };
  return data.access_token as string;
}

function notificationBody(message: Record<string, unknown>) {
  const type = String(message.message_type ?? "text");
  const body = String(message.body ?? "").trim();
  if (body) return body.slice(0, 180);
  switch (type) {
    case "image": return "📷 Фотография";
    case "video": return "🎬 Видео";
    case "audio": return "🎵 Аудио";
    case "voice": return "🎤 Голосовое сообщение";
    case "file": return "📎 Файл";
    default: return "Новое сообщение";
  }
}

async function sendToTokens(
  tokens: string[],
  data: Record<string, string>,
  serviceAccount: Record<string, string>,
  ttlSeconds = 3600,
) {
  if (!tokens.length) return { sent: 0, invalidTokens: [] as string[] };
  const accessToken = await getFcmAccessToken(serviceAccount);
  const invalidTokens: string[] = [];
  let sent = 0;
  for (let offset = 0; offset < tokens.length; offset += 100) {
    const batch = tokens.slice(offset, offset + 100);
    const results = await Promise.all(batch.map(async (token) => {
      const response = await fetch(
        `https://fcm.googleapis.com/v1/projects/${encodeURIComponent(serviceAccount.project_id)}/messages:send`,
        {
          method: "POST",
          headers: {
            authorization: `Bearer ${accessToken}`,
            "content-type": "application/json",
          },
          body: JSON.stringify({
            message: {
              token,
              data,
              android: {
                priority: "HIGH",
                ttl: `${ttlSeconds}s`,
              },
            },
          }),
        },
      );
      const responseBody = await response.text();
      if (response.ok) return { ok: true, token };
      if (responseBody.includes("UNREGISTERED") || responseBody.includes("registration-token-not-registered")) {
        return { ok: false, invalid: true, token };
      }
      console.error("FCM send failed", response.status, responseBody.slice(0, 250));
      return { ok: false, token };
    }));
    for (const result of results) {
      if (result.ok) sent++;
      else if ("invalid" in result && result.invalid) invalidTokens.push(String(result.token));
    }
  }
  if (invalidTokens.length) await adminDb.from("push_tokens").delete().in("token", invalidTokens);
  return { sent, invalidTokens };
}

Deno.serve(async (request) => {
  if (request.method !== "POST") return new Response("Method not allowed", { status: 405 });
  if (!webhookSecret || request.headers.get("x-pulse-webhook-secret") !== webhookSecret) {
    return new Response("Unauthorized", { status: 401 });
  }

  try {
    const event = await request.json();
    if (event?.type !== "INSERT" || !event?.record?.id) return Response.json({ ignored: true });
    const record = event.record as Record<string, unknown>;
    const serviceAccount = JSON.parse(serviceAccountJson) as Record<string, string>;

    if (event.table === "call_sessions") {
      if (record.status !== "ringing" || !record.caller_id || !record.callee_id || !record.call_type) {
        return Response.json({ ignored: true });
      }
      const callerId = String(record.caller_id);
      const calleeId = String(record.callee_id);
      if (callerId === calleeId) return Response.json({ ignored: true });
      const [{ data: caller }, { data: tokenRows, error: tokenError }] = await Promise.all([
        adminDb.from("profiles").select("display_name,username").eq("id", callerId).maybeSingle(),
        adminDb.from("push_tokens").select("token").eq("user_id", calleeId),
      ]);
      if (tokenError) throw tokenError;
      const tokens = [...new Set((tokenRows ?? []).map((row) => row.token as string).filter(Boolean))];
      const callerName = String(caller?.display_name || caller?.username || "Пользователь").slice(0, 80);
      const isVideo = record.call_type === "video";
      const result = await sendToTokens(tokens, {
        event_type: "incoming_call",
        call_id: String(record.id),
        caller_id: callerId,
        call_type: isVideo ? "video" : "audio",
        title: callerName,
        body: isVideo ? "Входящий видеозвонок" : "Входящий аудиозвонок",
      }, serviceAccount, 65);
      return Response.json({ sent: result.sent, invalidTokensRemoved: result.invalidTokens.length, event: "incoming_call" });
    }

    if (event.table !== "messages" || !record.chat_id || !record.sender_id) {
      return Response.json({ ignored: true });
    }
    const chatId = String(record.chat_id);
    const senderId = String(record.sender_id);
    const [{ data: chat }, { data: sender }, { data: members }] = await Promise.all([
      adminDb.from("chats").select("title,type").eq("id", chatId).maybeSingle(),
      adminDb.from("profiles").select("display_name").eq("id", senderId).maybeSingle(),
      adminDb.from("chat_members").select("user_id").eq("chat_id", chatId).neq("user_id", senderId),
    ]);
    const recipientIds = (members ?? []).map((member) => member.user_id as string);
    if (!recipientIds.length) return Response.json({ sent: 0 });
    const { data: tokenRows, error: tokenError } = await adminDb
      .from("push_tokens").select("token").in("user_id", recipientIds);
    if (tokenError) throw tokenError;
    const tokens = [...new Set((tokenRows ?? []).map((row) => row.token as string).filter(Boolean))];
    const title = String(chat?.title || sender?.display_name || "Pulse Messenger").slice(0, 80);
    const body = notificationBody(record);
    const result = await sendToTokens(tokens, {
      event_type: "new_message",
      title,
      body,
      chat_id: chatId,
      message_id: String(record.id),
      message_type: String(record.message_type ?? "text"),
    }, serviceAccount, 3600);
    return Response.json({ sent: result.sent, invalidTokensRemoved: result.invalidTokens.length });
  } catch (error) {
    console.error("send-push failed", error);
    return Response.json({ error: "Push delivery failed" }, { status: 500 });
  }
});
