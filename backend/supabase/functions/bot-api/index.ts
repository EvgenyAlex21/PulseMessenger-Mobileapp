import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";

const corsHeaders = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const enc = new TextEncoder();
function json(status: number, body: Record<string, unknown>) { return new Response(JSON.stringify(body), { status, headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" } }); }
async function sha256Hex(value: string) { const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", enc.encode(value))); return Array.from(digest, x => x.toString(16).padStart(2, "0")).join(""); }
function isWebhookHostAllowed(value: string): boolean {
  try {
    const host = new URL(value).hostname.toLowerCase();
    const configured = Deno.env.get("PULSE_BOT_WEBHOOK_HOST_ALLOWLIST") ?? "";
    const allowed = configured.split(",").map(x => x.trim().toLowerCase()).filter(Boolean);
    // Fail closed: arbitrary user-controlled webhook destinations are not accepted.
    return allowed.length > 0 && allowed.some(entry => entry === host);
  } catch { return false; }
}
function isSafeWebhook(value: string): boolean {
  try {
    const u = new URL(value);
    const host = u.hostname.toLowerCase();
    if (u.protocol !== "https:" || u.username || u.password || u.port && u.port !== "443") return false;
    if (host === "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".test")) return false;
    if (/^(127\.|10\.|192\.168\.|169\.254\.|0\.|224\.|::1$|fc|fd|fe80)/i.test(host)) return false;
    if (/^[0-9.]+$/.test(host) || host.includes(":") || !host.includes(".")) return false;
    return true;
  } catch { return false; }
}
Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });
  const url = Deno.env.get("SUPABASE_URL"), service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !service) return json(503, { error: "server_not_configured" });
  const auth = request.headers.get("Authorization") ?? "";
  const token = auth.startsWith("Bearer ") ? auth.slice(7).trim() : "";
  if (!token.startsWith("pbot_") || token.length < 60 || token.length > 128) return json(401, { error: "invalid_bot_token" });
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: bots, error: authError } = await admin.rpc("pulse_authenticate_bot", { p_token_hash: await sha256Hex(token) });
  const bot = Array.isArray(bots) ? bots[0] : bots;
  if (authError || !bot?.bot_id) return json(401, { error: "invalid_or_revoked_bot_token" });
  let body: Record<string, unknown>;
  try { body = await request.json(); } catch { return json(400, { error: "invalid_json" }); }
  const action = body.action;
  const actions = new Set(["getMe", "sendMessage", "sendChannelMessage", "setMyCommands", "getMyCommands", "getUpdates", "setWebhook", "deleteWebhook", "getWebhookInfo", "answerCallbackQuery", "answerInlineQuery", "getAnalytics"]);
  if (typeof action !== "string" || !actions.has(action)) return json(400, { error: "unsupported_bot_method" });
  const perMinuteLimit = action === "sendMessage" ? 20 : action === "sendChannelMessage" ? 10 : action === "getMe" || action === "getUpdates" ? 60 : action === "answerInlineQuery" ? 30 : 10;
  const { data: rateAllowed, error: rateError } = await admin.rpc("pulse_consume_bot_api_limit", {
    p_bot_id: bot.bot_id, p_action: action, p_limit: perMinuteLimit,
  });
  if (rateError) return json(503, { error: "bot_rate_limit_unavailable" });
  if (rateAllowed !== true) return json(429, { error: "bot_rate_limited" });
  if (action === "getMe") return json(200, { ok: true, result: { id: bot.bot_id, is_bot: true, first_name: bot.bot_name, username: bot.bot_username } });
  if (action === "sendMessage") {
    const chatId = typeof body.chat_id === "string" ? body.chat_id : "";
    const text = typeof body.text === "string" ? body.text : "";
    if (!/^[0-9a-f-]{36}$/i.test(chatId) || text.trim().length < 1 || text.length > 4000) return json(400, { error: "invalid_chat_or_text" });
    const markup = body.reply_markup;
    if (markup !== undefined && (!markup || typeof markup !== "object" || Array.isArray(markup))) return json(400, { error: "invalid_reply_markup" });
    const { data, error } = markup === undefined
      ? await admin.rpc("pulse_bot_send_message", { p_bot_id: bot.bot_id, p_chat_id: chatId, p_text: text })
      : await admin.rpc("pulse_bot_send_message_with_markup", { p_bot_id: bot.bot_id, p_chat_id: chatId, p_text: text, p_reply_markup: markup });
    if (error || !data) return json(403, { error: "bot_send_forbidden_or_failed" });
    return json(200, { ok: true, result: { message_id: data, chat_id: chatId } });
  }
  if (action === "sendChannelMessage") {
    const channelId = typeof body.channel_id === "string" ? body.channel_id : "";
    const text = typeof body.text === "string" ? body.text : "";
    if (!/^[0-9a-f-]{36}$/i.test(channelId) || text.trim().length < 1 || text.length > 2000) return json(400, { error: "invalid_channel_or_text" });
    const { data, error } = await admin.rpc("pulse_bot_send_channel_message", { p_bot_id: bot.bot_id, p_channel_id: channelId, p_text: text });
    if (error || !data) return json(403, { error: "bot_channel_permission_denied_or_failed" });
    return json(200, { ok: true, result: { message_id: data, channel_id: channelId } });
  }
  if (action === "setMyCommands") {
    const commands = Array.isArray(body.commands) ? body.commands : null;
    if (!commands || commands.length > 100) return json(400, { error: "invalid_commands" });
    const normalized: { bot_id: string; command: string; description: string; sort_order: number }[] = [];
    for (let i = 0; i < commands.length; i++) {
      const item = commands[i] as Record<string, unknown>;
      const command = typeof item?.command === "string" ? item.command : "";
      const description = typeof item?.description === "string" ? item.description.trim() : "";
      if (!/^[a-z0-9_]{1,32}$/.test(command) || description.length < 1 || description.length > 256 || normalized.some(x => x.command === command)) {
        return json(400, { error: "invalid_or_duplicate_command" });
      }
      normalized.push({ bot_id: bot.bot_id, command, description, sort_order: i });
    }
    const { error: deleteError } = await admin.from("pulse_bot_commands").delete().eq("bot_id", bot.bot_id);
    if (deleteError) return json(503, { error: "command_replace_failed" });
    if (normalized.length) {
      const { error: insertError } = await admin.from("pulse_bot_commands").insert(normalized);
      if (insertError) return json(503, { error: "command_save_failed" });
    }
    return json(200, { ok: true, result: true });
  }
  if (action === "getMyCommands") {
    const { data, error } = await admin.from("pulse_bot_commands").select("command,description,sort_order").eq("bot_id", bot.bot_id).order("sort_order").order("command");
    if (error) return json(503, { error: "command_lookup_failed" });
    return json(200, { ok: true, result: data ?? [] });
  }
  if (action === "getUpdates") {
    const { data: webhook } = await admin.from("pulse_bot_webhooks").select("active").eq("bot_id", bot.bot_id).maybeSingle();
    if (webhook?.active) return json(409, { error: "webhook_is_active_disable_webhook_before_polling" });
    const offset = Number.isSafeInteger(body.offset) && Number(body.offset) >= 0 ? Number(body.offset) : 0;
    // Bot API offset acknowledges only IDs lower than the supplied offset.
    // Returned updates remain pending until the client advances the offset.
    if (offset > 0) {
      const { error: ackError } = await admin.from("pulse_bot_updates").update({ delivered_at: new Date().toISOString() })
        .eq("bot_id", bot.bot_id).lt("id", offset).is("delivered_at", null);
      if (ackError) return json(503, { error: "update_acknowledgement_failed" });
    }
    const timeout = Math.min(25, Math.max(0, Number(body.timeout) || 0));
    const limit = Math.min(100, Math.max(1, Number(body.limit) || 50));
    const until = Date.now() + timeout * 1000;
    let rows: Record<string, unknown>[] = [];
    do {
      const q = admin.from("pulse_bot_updates").select("id,update_type,payload,created_at").eq("bot_id", bot.bot_id).is("delivered_at", null).gte("id", Math.max(1, offset)).order("id", { ascending: true }).limit(limit);
      const result = await q;
      if (result.error) return json(503, { error: "update_poll_failed" });
      rows = (result.data ?? []) as Record<string, unknown>[];
      if (rows.length || Date.now() >= until) break;
      await new Promise(resolve => setTimeout(resolve, 750));
    } while (Date.now() < until);
    return json(200, { ok: true, result: rows.map(row => ({ update_id: row.id, type: row.update_type, ...((row.payload as object) ?? {}) })) });
  }
  if (action === "setWebhook") {
    const webhook = typeof body.url === "string" ? body.url.trim() : "";
    const secret = typeof body.secret === "string" ? body.secret : "";
    if (!isSafeWebhook(webhook) || !isWebhookHostAllowed(webhook) || secret.length < 32 || secret.length > 128) return json(400, { error: "webhook_must_use_https_allowlisted_host_and_a_32_to_128_character_secret" });
    const { error } = await admin.from("pulse_bot_webhooks").upsert({ bot_id: bot.bot_id, webhook_url: webhook, secret_hash: await sha256Hex(secret), active: true, updated_at: new Date().toISOString() });
    if (error) return json(503, { error: "webhook_save_failed" });
    return json(200, { ok: true, result: true });
  }
  if (action === "deleteWebhook") {
    const { error } = await admin.from("pulse_bot_webhooks").update({ active: false, updated_at: new Date().toISOString() }).eq("bot_id", bot.bot_id);
    if (error) return json(503, { error: "webhook_update_failed" });
    return json(200, { ok: true, result: true });
  }
  if (action === "getWebhookInfo") {
    const { data, error } = await admin.from("pulse_bot_webhooks").select("webhook_url,active,created_at,updated_at").eq("bot_id", bot.bot_id).maybeSingle();
    if (error) return json(503, { error: "webhook_lookup_failed" });
    return json(200, { ok: true, result: data ?? { active: false } });
  }
  if (action === "answerCallbackQuery") {
    const callbackId = typeof body.callback_query_id === "string" ? body.callback_query_id : "";
    const text = typeof body.text === "string" ? body.text.trim() : "";
    const showAlert = body.show_alert === true;
    if (!/^[0-9a-f-]{36}$/i.test(callbackId) || text.length > 200) return json(400, { error: "invalid_callback_query" });
    const { data, error } = await admin.from("pulse_bot_callback_queries")
      .update({ response_text: text || null, show_alert: showAlert, answered_at: new Date().toISOString() })
      .eq("bot_id", bot.bot_id).eq("id", callbackId).is("answered_at", null)
      .gt("expires_at", new Date().toISOString()).select("id");
    if (error) return json(503, { error: "callback_answer_failed" });
    if (!data?.length) return json(409, { error: "callback_not_found_expired_or_already_answered" });
    return json(200, { ok: true, result: true });
  }
  if (action === "answerInlineQuery") {
    const queryId = typeof body.inline_query_id === "string" ? body.inline_query_id : "";
    const raw = Array.isArray(body.results) ? body.results : null;
    if (!/^[0-9a-f-]{36}$/i.test(queryId) || !raw || raw.length > 20) return json(400, { error: "invalid_inline_query_answer" });
    const seen = new Set<string>();
    const results: { id: string; title: string; description: string; message_text: string }[] = [];
    for (const entry of raw) {
      const item = entry as Record<string, unknown>;
      const id = typeof item?.id === "string" ? item.id.trim() : "";
      const title = typeof item?.title === "string" ? item.title.trim() : "";
      const description = typeof item?.description === "string" ? item.description.trim() : "";
      const messageText = typeof item?.message_text === "string" ? item.message_text : "";
      if (!id || id.length > 64 || seen.has(id) || !title || title.length > 64 || description.length > 256 || !messageText.trim() || messageText.length > 4000) {
        return json(400, { error: "invalid_or_duplicate_inline_result" });
      }
      seen.add(id); results.push({ id, title, description, message_text: messageText });
    }
    const { data, error } = await admin.from("pulse_bot_inline_queries")
      .update({ results, answered: true })
      .eq("bot_id", bot.bot_id).eq("id", queryId).eq("answered", false)
      .gt("expires_at", new Date().toISOString()).select("id");
    if (error) return json(503, { error: "inline_answer_failed" });
    if (!data?.length) return json(409, { error: "inline_query_not_found_expired_or_already_answered" });
    return json(200, { ok: true, result: true });
  }
  if (action === "getAnalytics") {
    const days = Math.min(90, Math.max(1, Number.isSafeInteger(body.days) ? Number(body.days) : 30));
    const since = new Date(Date.now() - days * 86400_000).toISOString();
    const { data, error } = await admin.from("pulse_bot_updates").select("id,update_type,payload")
      .eq("bot_id", bot.bot_id).gte("created_at", since).limit(10000);
    if (error) return json(503, { error: "analytics_lookup_failed" });
    const rows = data ?? [];
    const active = new Set(rows.map((row: Record<string, unknown>) => String((row.payload as Record<string, unknown> | null)?.user_id ?? "")).filter(Boolean));
    return json(200, { ok: true, result: {
      days, updates: rows.length,
      messages: rows.filter((x: Record<string, unknown>) => ["message", "edited_message"].includes(String(x.update_type))).length,
      callbacks: rows.filter((x: Record<string, unknown>) => String(x.update_type) === "callback_query").length,
      inline_queries: rows.filter((x: Record<string, unknown>) => String(x.update_type) === "inline_query").length,
      memberships: rows.filter((x: Record<string, unknown>) => String(x.update_type) === "membership").length,
      active_users: active.size,
    } });
  }
  return json(400, { error: "unsupported_bot_method" });
});
