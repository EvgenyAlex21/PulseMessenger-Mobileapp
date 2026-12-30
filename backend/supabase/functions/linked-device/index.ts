import { createClient } from "https://esm.sh/@supabase/supabase-js@2.49.1";
import { requireAal2WhenEnrolled } from "../_shared/mfa.ts";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const SIGNATURE_RE = /^[A-Za-z0-9_-]{80,128}$/;
const enc = new TextEncoder();
function json(status: number, body: Record<string, unknown>) {
  return new Response(JSON.stringify(body), { status, headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" } });
}
function fromB64Url(value: string): Uint8Array {
  const normalized = value.replace(/-/g, "+").replace(/_/g, "/");
  const padded = normalized + "=".repeat((4 - normalized.length % 4) % 4);
  return Uint8Array.from(atob(padded), (c) => c.charCodeAt(0));
}
Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (request.method !== "POST") return json(405, { error: "method_not_allowed" });
  const url = Deno.env.get("SUPABASE_URL");
  const anon = Deno.env.get("SUPABASE_ANON_KEY");
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!url || !anon || !service) return json(503, { error: "server_not_configured" });
  const authorization = request.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ")) return json(401, { error: "unauthorized" });
  const userClient = createClient(url, anon, { global: { headers: { Authorization: authorization } }, auth: { persistSession: false, autoRefreshToken: false } });
  const { data: userData, error: userError } = await userClient.auth.getUser();
  if (userError || !userData.user) return json(401, { error: "unauthorized" });
  const mfa = await requireAal2WhenEnrolled(url, anon, authorization);
  if (!mfa.allowed) return json(mfa.status, { error: mfa.error });
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  let body: Record<string, unknown>;
  try { body = await request.json(); } catch { return json(400, { error: "invalid_json" }); }
  if (body.action === "register_sync_key") {
    const proofId = typeof body.device_proof_id === "string" ? body.device_proof_id : "";
    const syncPublicKey = typeof body.sync_public_key === "string" ? body.sync_public_key : "";
    const syncFingerprint = typeof body.sync_key_fingerprint === "string" ? body.sync_key_fingerprint : "";
    const signature = typeof body.signature === "string" ? body.signature : "";
    if (!UUID_RE.test(proofId) || !/^[A-Za-z0-9_-]{80,512}$/.test(syncPublicKey) || !/^[0-9a-f]{64}$/.test(syncFingerprint) || !SIGNATURE_RE.test(signature)) {
      return json(400, { error: "invalid_sync_key_registration" });
    }
    let claims: Record<string, unknown>;
    try {
      const accessToken = authorization.slice(7).trim();
      const payload = accessToken.split(".")[1];
      if (!payload) throw new Error("missing_jwt_payload");
      const normalized = payload.replace(/-/g, "+").replace(/_/g, "/");
      claims = JSON.parse(atob(normalized + "=".repeat((4 - normalized.length % 4) % 4)));
    } catch { return json(401, { error: "invalid_session_claims" }); }
    const sessionId = typeof claims.session_id === "string" ? claims.session_id : "";
    if (!UUID_RE.test(sessionId) || claims.sub !== userData.user.id) return json(401, { error: "invalid_linked_device_session" });

    const { data: linkedDevice, error: linkedError } = await admin.from("pulse_linked_devices")
      .select("id,device_proof_id,session_id,revoked_at")
      .eq("user_id", userData.user.id).eq("session_id", sessionId).is("revoked_at", null).maybeSingle();
    if (linkedError || !linkedDevice || linkedDevice.device_proof_id !== proofId) return json(403, { error: "linked_device_not_active" });
    const { data: proof, error: proofError } = await admin.from("pulse_device_proofs")
      .select("proof_public_key,status").eq("id", proofId).eq("user_id", userData.user.id).maybeSingle();
    if (proofError || !proof || proof.status !== "active") return json(403, { error: "device_proof_revoked" });

    try {
      const publicBytes = fromB64Url(proof.proof_public_key);
      const syncPublicBytes = fromB64Url(syncPublicKey);
      const fingerprint = Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256", syncPublicBytes)), x => x.toString(16).padStart(2, "0")).join("");
      if (fingerprint !== syncFingerprint) return json(400, { error: "sync_key_fingerprint_mismatch" });
      const publicKey = await crypto.subtle.importKey("spki", publicBytes, { name: "ECDSA", namedCurve: "P-256" }, false, ["verify"]);
      const signatureBytes = fromB64Url(signature);
      if (signatureBytes.length !== 64) return json(400, { error: "invalid_signature_length" });
      const signedPayload = ["PULSE-DEVICE-SYNC-KEY-REGISTRATION-v1", userData.user.id, proofId, syncFingerprint, syncPublicKey].join("\n");
      const valid = await crypto.subtle.verify({ name: "ECDSA", hash: "SHA-256" }, publicKey, signatureBytes, enc.encode(signedPayload));
      if (!valid) return json(401, { error: "invalid_sync_key_signature" });
      const { error: updateError } = await admin.from("pulse_device_proofs").update({
        sync_public_key: syncPublicKey,
        sync_key_fingerprint: syncFingerprint,
        sync_key_signature: signature,
        last_seen_at: new Date().toISOString(),
      }).eq("id", proofId).eq("user_id", userData.user.id).eq("status", "active");
      if (updateError) return json(503, { error: "sync_key_registration_failed" });
      return json(200, { registered: true, fingerprint: syncFingerprint });
    } catch { return json(400, { error: "sync_key_signature_verification_failed" }); }
  }
  if (body.action !== "approve") return json(400, { error: "unsupported_action" });
  const pairingId = typeof body.pairing_id === "string" ? body.pairing_id : "";
  const requestId = typeof body.request_id === "string" ? body.request_id : "";
  const sourceProofId = typeof body.source_device_proof_id === "string" ? body.source_device_proof_id : "";
  const signature = typeof body.signature === "string" ? body.signature : "";
  if (!UUID_RE.test(pairingId) || !UUID_RE.test(requestId) || !UUID_RE.test(sourceProofId) || !SIGNATURE_RE.test(signature)) return json(400, { error: "invalid_approval_payload" });

  const { data: pairing, error: pairError } = await admin.from("pulse_device_pairings")
    .select("id,user_id,source_device_proof_id,approval_nonce,status,expires_at")
    .eq("id", pairingId).eq("user_id", userData.user.id).maybeSingle();
  if (pairError || !pairing || pairing.source_device_proof_id !== sourceProofId || pairing.status !== "requested" || Date.parse(pairing.expires_at) <= Date.now()) {
    return json(409, { error: "pairing_not_pending_or_expired" });
  }
  const { data: pairingRequest, error: reqError } = await admin.from("pulse_device_pairing_requests")
    .select("id,pairing_id,user_id,target_device_proof_id,status")
    .eq("id", requestId).eq("pairing_id", pairingId).eq("user_id", userData.user.id).maybeSingle();
  if (reqError || !pairingRequest || pairingRequest.status !== "pending") return json(409, { error: "pairing_request_not_pending" });
  const { data: sourceDevice, error: sourceError } = await admin.from("pulse_device_proofs")
    .select("proof_public_key,status").eq("id", sourceProofId).eq("user_id", userData.user.id).maybeSingle();
  if (sourceError || !sourceDevice || sourceDevice.status !== "active") return json(403, { error: "source_device_revoked" });
  const { data: targetDevice, error: targetError } = await admin.from("pulse_device_proofs")
    .select("id,status").eq("id", pairingRequest.target_device_proof_id).eq("user_id", userData.user.id).maybeSingle();
  if (targetError || !targetDevice || targetDevice.status !== "active") return json(403, { error: "target_device_revoked" });

  try {
    const publicBytes = fromB64Url(sourceDevice.proof_public_key);
    const publicKey = await crypto.subtle.importKey("spki", publicBytes, { name: "ECDSA", namedCurve: "P-256" }, false, ["verify"]);
    const signatureBytes = fromB64Url(signature);
    if (signatureBytes.length !== 64) return json(400, { error: "invalid_signature_length" });
    const signedPayload = ["PULSE-LINK-DEVICE-APPROVAL-v1", userData.user.id, pairingId, requestId, pairingRequest.target_device_proof_id, pairing.approval_nonce].join("\n");
    const valid = await crypto.subtle.verify({ name: "ECDSA", hash: "SHA-256" }, publicKey, signatureBytes, enc.encode(signedPayload));
    if (!valid) return json(401, { error: "invalid_old_device_signature" });
  } catch {
    return json(400, { error: "signature_verification_failed" });
  }
  const { data: linkedId, error: finalizeError } = await admin.rpc("pulse_finalize_device_pairing", {
    p_pairing_id: pairingId, p_request_id: requestId, p_user_id: userData.user.id,
  });
  if (finalizeError || !linkedId) return json(409, { error: "device_link_finalization_failed" });
  return json(200, { approved: true, linked_device_id: linkedId });
});
