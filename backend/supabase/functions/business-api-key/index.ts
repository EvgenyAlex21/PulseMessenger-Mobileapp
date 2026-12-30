import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } });
const uuid = (v: unknown) => typeof v === "string" && /^[0-9a-f-]{36}$/i.test(v);
const digest = async (value: string) => Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value)))).map((b) => b.toString(16).padStart(2, "0")).join("");
const allowedScopes = new Set(["business.read", "products.read", "messages.send", "templates.send", "analytics.read"]);

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = req.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ")) return json({ error: "unauthorized" }, 401);
  const url = Deno.env.get("SUPABASE_URL") ?? ""; const anon = Deno.env.get("SUPABASE_ANON_KEY") ?? ""; const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!url || !anon || !service) return json({ error: "not_configured" }, 503);
  const userClient = createClient(url, anon, { global: { headers: { Authorization: authorization } } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json({ error: "unauthorized" }, 401);
  const mfa = await requireAal2WhenEnrolled(url, anon, authorization);
  if (!mfa.allowed) return json({ error: mfa.error }, mfa.status);
  let body: any; try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const businessId = String(body?.business_id ?? "");
  if (!uuid(businessId)) return json({ error: "invalid_business_id" }, 400);
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data: membership, error: membershipError } = await admin.from("business_members").select("role").eq("business_id", businessId).eq("user_id", userData.user.id).maybeSingle();
  if (membershipError || !membership || !["owner", "admin"].includes(membership.role)) return json({ error: "business_admin_required" }, 403);
  const action = String(body?.action ?? "create");
  if (action === "revoke") {
    const keyId = String(body?.key_id ?? ""); if (!uuid(keyId)) return json({ error: "invalid_key_id" }, 400);
    const { error } = await admin.from("business_api_keys").update({ revoked_at: new Date().toISOString() }).eq("id", keyId).eq("business_id", businessId).is("revoked_at", null);
    if (error) return json({ error: "key_revoke_failed" }, 500);
    return json({ revoked: true });
  }
  if (action !== "create") return json({ error: "unsupported_action" }, 400);
  const scopes = Array.isArray(body?.scopes) ? [...new Set(body.scopes.map(String))] : [];
  if (scopes.length === 0 || scopes.length > 6 || scopes.some((scope: string) => !allowedScopes.has(scope))) return json({ error: "invalid_scopes" }, 400);
  const random = new Uint8Array(32); crypto.getRandomValues(random);
  const token = `pbiz_${Array.from(random).map((b) => b.toString(16).padStart(2, "0")).join("")}`;
  const keyHash = await digest(token); const prefix = token.slice(0, 14);
  const { data: row, error } = await admin.from("business_api_keys").insert({ business_id: businessId, key_hash: keyHash, key_prefix: prefix, scopes, created_by: userData.user.id }).select("id").single();
  if (error || !row?.id) return json({ error: "key_create_failed" }, 500);
  return json({ id: row.id, token, key_prefix: prefix, scopes, warning: "The raw token is shown once. Store it in your server secret manager; never embed it in an Android app." });
});
