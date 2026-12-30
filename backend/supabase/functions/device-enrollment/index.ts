import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const encoder = new TextEncoder();
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const KEY_RE = /^[A-Za-z0-9_-]{80,512}$/;
const DEVICE_NAME_MAX = 80;

function json(status: number, body: Record<string, unknown>) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

function base64UrlToBytes(value: string): Uint8Array {
  const normalized = value.replace(/-/g, "+").replace(/_/g, "/");
  const padded = normalized + "=".repeat((4 - normalized.length % 4) % 4);
  const binary = atob(padded);
  return Uint8Array.from(binary, (char) => char.charCodeAt(0));
}

function bytesToHex(bytes: Uint8Array): string {
  return Array.from(bytes, (value) => value.toString(16).padStart(2, "0")).join("");
}

function safeText(value: unknown, maxLength: number, fallback: string): string {
  if (typeof value !== "string") return fallback;
  const clean = value.trim().replace(/[\u0000-\u001f\u007f]/g, "").slice(0, maxLength);
  return clean || fallback;
}

function enrollmentPayload(
  userId: string,
  deviceId: string,
  challengeId: string,
  nonce: string,
  publicKey: string,
): Uint8Array {
  return encoder.encode([
    "PULSE-DEVICE-ENROLLMENT-v1",
    userId,
    deviceId,
    challengeId,
    nonce,
    publicKey,
  ].join("\n"));
}

async function getAuthenticatedUser(request: Request, supabaseUrl: string, anonKey: string) {
  const authorization = request.headers.get("Authorization");
  if (!authorization?.startsWith("Bearer ")) return null;
  const authClient = createClient(supabaseUrl, anonKey, {
    global: { headers: { Authorization: authorization } },
    auth: { persistSession: false, autoRefreshToken: false },
  });
  const { data, error } = await authClient.auth.getUser();
  return error || !data.user ? null : { user: data.user, client: authClient };
}

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!supabaseUrl || !anonKey || !serviceRoleKey) return json(503, { error: "server_not_configured" });

  const authContext = await getAuthenticatedUser(request, supabaseUrl, anonKey);
  if (!authContext) return json(401, { error: "unauthorized" });
  const user = authContext.user;
  const mfa = await requireAal2WhenEnrolled(supabaseUrl, anonKey, request.headers.get("Authorization") ?? "");
  if (!mfa.allowed) return json(mfa.status, { error: mfa.error });

  const admin = createClient(supabaseUrl, serviceRoleKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });

  let body: Record<string, unknown>;
  try {
    body = await request.json();
  } catch {
    return json(400, { error: "invalid_json" });
  }

  const action = body.action;
  const deviceId = typeof body.device_id === "string" ? body.device_id : "";
  const publicKey = typeof body.proof_public_key === "string" ? body.proof_public_key : "";
  if (!UUID_RE.test(deviceId) || !KEY_RE.test(publicKey)) return json(400, { error: "invalid_device_identity" });

  let spki: Uint8Array;
  try {
    spki = base64UrlToBytes(publicKey);
    if (spki.length < 80 || spki.length > 256) throw new Error("invalid key size");
  } catch {
    return json(400, { error: "invalid_public_key" });
  }

  if (action === "issue") {
    // Keep the challenge table bounded without requiring a background cleanup worker.
    await admin.from("pulse_device_enrollment_challenges").delete()
      .lt("expires_at", new Date(Date.now() - 60 * 60 * 1000).toISOString());
    const nonceBytes = crypto.getRandomValues(new Uint8Array(32));
    const nonce = btoa(String.fromCharCode(...nonceBytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
    const expiresAt = new Date(Date.now() + 5 * 60 * 1000).toISOString();
    const { data, error } = await admin.rpc("pulse_issue_device_enrollment_challenge", {
      p_user_id: user.id,
      p_device_id: deviceId,
      p_proof_public_key: publicKey,
      p_nonce: nonce,
      p_expires_at: expiresAt,
    });
    if (error || !data) return json(503, { error: "challenge_creation_failed" });
    if (data.rate_limited === true) return json(429, { error: "too_many_device_challenges" });
    if (!data.challenge_id || !data.nonce || !data.expires_at) return json(500, { error: "challenge_creation_failed" });
    return json(200, { challenge_id: data.challenge_id, nonce: data.nonce, expires_at: data.expires_at });
  }

  if (action === "complete") {
    const challengeId = typeof body.challenge_id === "string" ? body.challenge_id : "";
    const signatureValue = typeof body.signature === "string" ? body.signature : "";
    if (!UUID_RE.test(challengeId) || !/^[A-Za-z0-9_-]{80,128}$/.test(signatureValue)) {
      return json(400, { error: "invalid_proof" });
    }

    const { data: challenge, error: challengeError } = await admin
      .from("pulse_device_enrollment_challenges")
      .select("id,user_id,device_id,proof_public_key,nonce,expires_at,consumed_at")
      .eq("id", challengeId)
      .eq("user_id", user.id)
      .eq("device_id", deviceId)
      .maybeSingle();
    if (challengeError || !challenge || challenge.consumed_at || Date.parse(challenge.expires_at) <= Date.now()) {
      return json(400, { error: "challenge_expired_or_consumed" });
    }
    if (challenge.proof_public_key !== publicKey) return json(400, { error: "public_key_mismatch" });

    let validSignature = false;
    try {
      const publicCryptoKey = await crypto.subtle.importKey(
        "spki",
        spki,
        { name: "ECDSA", namedCurve: "P-256" },
        false,
        ["verify"],
      );
      const signatureBytes = base64UrlToBytes(signatureValue);
      if (signatureBytes.length !== 64) return json(400, { error: "invalid_signature_length" });
      validSignature = await crypto.subtle.verify(
        { name: "ECDSA", hash: "SHA-256" },
        publicCryptoKey,
        signatureBytes,
        enrollmentPayload(user.id, deviceId, challenge.id, challenge.nonce, publicKey),
      );
    } catch {
      return json(400, { error: "signature_verification_failed" });
    }
    if (!validSignature) return json(401, { error: "invalid_device_proof" });

    // Consume the challenge with compare-and-set before mutating the device row.
    const consumedAt = new Date().toISOString();
    const { data: consumed, error: consumeError } = await admin
      .from("pulse_device_enrollment_challenges")
      .update({ consumed_at: consumedAt })
      .eq("id", challenge.id)
      .eq("user_id", user.id)
      .is("consumed_at", null)
      .gt("expires_at", consumedAt)
      .select("id")
      .maybeSingle();
    if (consumeError || !consumed) return json(409, { error: "challenge_replayed" });

    const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", spki));
    const fingerprint = bytesToHex(digest);
    const deviceName = safeText(body.device_name, DEVICE_NAME_MAX, "Android device");
    const platform = safeText(body.platform, 24, "android");
    const appVersion = safeText(body.app_version, 40, "unknown");

    const { data: existing, error: existingError } = await admin
      .from("pulse_device_proofs")
      .select("id,proof_public_key,status")
      .eq("user_id", user.id)
      .eq("device_id", deviceId)
      .maybeSingle();
    if (existingError) return json(500, { error: "device_lookup_failed" });
    if (existing && existing.proof_public_key !== publicKey) return json(409, { error: "device_key_changed_requires_new_installation" });
    if (existing && existing.status !== "active") return json(403, { error: "device_revoked" });

    let deviceProofId: string;
    let finalFingerprint = fingerprint;
    let finalStatus = "active";
    if (!existing) {
      const { data: inserted, error: insertError } = await admin.from("pulse_device_proofs").insert({
        user_id: user.id,
        device_id: deviceId,
        proof_public_key: publicKey,
        proof_key_fingerprint: fingerprint,
        device_name: deviceName,
        platform,
        app_version: appVersion,
        status: "active",
        last_seen_at: consumedAt,
      }).select("id,proof_key_fingerprint,status").single();
      if (insertError || !inserted) return json(409, { error: "device_registration_conflict" });
      deviceProofId = inserted.id;
      finalFingerprint = inserted.proof_key_fingerprint ?? fingerprint;
      finalStatus = inserted.status;
    } else {
      const { data: updated, error: updateError } = await admin.from("pulse_device_proofs").update({
        device_name: deviceName,
        platform,
        app_version: appVersion,
        last_seen_at: consumedAt,
      }).eq("id", existing.id).eq("status", "active")
        .select("id,proof_key_fingerprint,status").single();
      if (updateError || !updated) return json(409, { error: "device_no_longer_active" });
      deviceProofId = updated.id;
      finalFingerprint = updated.proof_key_fingerprint ?? fingerprint;
      finalStatus = updated.status;
    }

    return json(200, {
      device_proof_id: deviceProofId,
      proof_key_fingerprint: finalFingerprint,
      status: finalStatus,
      device_id: deviceId,
    });
  }

  return json(400, { error: "unsupported_action" });
});
