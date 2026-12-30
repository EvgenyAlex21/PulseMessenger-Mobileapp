import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } });
const uuid = (v: unknown) => typeof v === "string" && /^[0-9a-f-]{36}$/i.test(v);
Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(authorization)) return json({ error: "unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL") ?? "", anon = Deno.env.get("SUPABASE_ANON_KEY") ?? "";
  if (!url || !anon) return json({ error: "wallet_api_not_configured" }, 503);
  const user = createClient(url, anon, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false } });
  const { data: authData, error: authError } = await user.auth.getUser();
  if (authError || !authData.user) return json({ error: "unauthorized" }, 401);
  let body: Record<string, unknown>; try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const action = String(body.action ?? "");
  if (action === "overview") {
    const { data: accounts, error } = await user.from("pulse_wallet_accounts").select("id,currency,status,created_at").eq("account_type", "user").order("currency").limit(20);
    if (error) return json({ error: "wallet_overview_failed" }, 503);
    const balances: Array<Record<string, unknown>> = [];
    for (const account of accounts ?? []) {
      const { data: balance, error: balanceError } = await user.rpc("pulse_wallet_balance", { p_account_id: account.id });
      if (balanceError) return json({ error: "wallet_balance_unavailable" }, 503);
      balances.push({ ...account, balance_minor: balance });
    }
    const { data: transactions, error: txError } = await user.from("pulse_wallet_transactions")
      .select("id,transaction_type,currency,amount_minor,status,reference_id,created_at").order("created_at", { ascending: false }).limit(50);
    if (txError) return json({ error: "wallet_transactions_unavailable" }, 503);
    const { data: runtime, error: runtimeError } = await user.rpc("pulse_wallet_public_status");
    if (runtimeError) return json({ error: "wallet_runtime_state_unavailable" }, 503);
    return json({ accounts: balances, transactions: transactions ?? [], runtime: runtime ?? {} });
  }
  const idempotencyKey = String(body.idempotency_key ?? "");
  if (!/^[A-Za-z0-9._:-]{8,128}$/.test(idempotencyKey)) return json({ error: "invalid_idempotency_key" }, 400);
  if (action === "transfer") {
    if (!uuid(body.to_user_id) || !Number.isSafeInteger(Number(body.amount_minor)) || Number(body.amount_minor) <= 0 || !/^[A-Z]{3}$/.test(String(body.currency ?? ""))) return json({ error: "invalid_transfer" }, 400);
    const { data, error } = await user.rpc("pulse_wallet_transfer", { p_to_user_id: String(body.to_user_id), p_amount_minor: Number(body.amount_minor), p_currency: String(body.currency), p_idempotency_key: idempotencyKey });
    if (error) return json({ error: "wallet_transfer_rejected" }, 403);
    return json({ transaction_id: data });
  }
  if (action === "create_escrow") {
    if (!uuid(body.payee_user_id) || !Number.isSafeInteger(Number(body.amount_minor)) || Number(body.amount_minor) <= 0 || !/^[A-Z]{3}$/.test(String(body.currency ?? "")) || typeof body.reference !== "string" || typeof body.expires_at !== "string" || !Number.isFinite(Date.parse(body.expires_at))) return json({ error: "invalid_escrow" }, 400);
    const { data, error } = await user.rpc("pulse_wallet_create_escrow", { p_payee_user_id: String(body.payee_user_id), p_amount_minor: Number(body.amount_minor), p_currency: String(body.currency), p_reference: body.reference, p_expires_at: body.expires_at, p_idempotency_key: idempotencyKey });
    if (error) return json({ error: "wallet_escrow_rejected" }, 403);
    return json({ escrow_id: data });
  }
  if (action === "resolve_escrow") {
    if (!uuid(body.escrow_id) || !["release", "refund"].includes(String(body.resolution))) return json({ error: "invalid_escrow_resolution" }, 400);
    const { data, error } = await user.rpc("pulse_wallet_resolve_escrow", { p_escrow_id: String(body.escrow_id), p_action: String(body.resolution), p_idempotency_key: idempotencyKey });
    if (error) return json({ error: "wallet_escrow_resolution_rejected" }, 403);
    return json({ transaction_id: data });
  }
  if (action === "dispute_escrow") {
    if (!uuid(body.escrow_id) || !["not_received", "not_as_described", "unauthorized", "other"].includes(String(body.reason_code))) return json({ error: "invalid_dispute" }, 400);
    const { data, error } = await user.rpc("pulse_wallet_dispute_escrow", { p_escrow_id: String(body.escrow_id), p_reason_code: String(body.reason_code), p_details: String(body.details ?? ""), p_evidence_sha256: body.evidence_sha256 ?? null });
    if (error) return json({ error: "wallet_dispute_rejected" }, 403);
    return json({ dispute_id: data });
  }
  return json({ error: "unsupported_action" }, 400);
});
