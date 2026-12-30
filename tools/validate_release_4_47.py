#!/usr/bin/env python3
"""Static source/contract checks for Pulse Messenger 4.47.0.

This validator does not replace Gradle, Deno, SQL, Supabase staging, emulator,
physical-device or independent cryptographic acceptance tests.
"""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
checks: list[tuple[str, bool]] = []

def check(name: str, condition: bool) -> None:
    checks.append((name, bool(condition)))

def read(rel: str) -> str:
    path = ROOT / rel
    if not path.is_file():
        return ""
    return path.read_text(encoding="utf-8")

gradle = read("app/build.gradle.kts")
key_store = read("app/src/main/java/com/pulse/messenger/security/DeviceProofKeyStore.kt")
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
activity = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
edge = read("backend/supabase/functions/device-enrollment/index.ts")
sql = read("backend/migrations/20261227180000_device_proof_and_e2e_activation_gate.sql")
config = read("backend/supabase/config.toml")
unit = read("app/src/test/java/com/pulse/messenger/security/EcdsaSignatureCodecTest.kt")
acceptance = read("ACCEPTANCE_4.47.0.md")
security_doc = read("SECURITY_E2E_4.47.0.md")

check("versionName 4.47.0", 'versionName = "4.47.0"' in gradle)
check("versionCode 78", re.search(r"versionCode\s*=\s*78\b", gradle) is not None)
check("P-256 Android Keystore key generation", all(x in key_store for x in ["AndroidKeyStore", "KEY_ALGORITHM_EC", 'ECGenParameterSpec("secp256r1")']))
check("permanently invalidated/irrecoverable Keystore key rotates installation identity", "KeyPermanentlyInvalidatedException" in key_store and "UnrecoverableKeyException" in key_store and "rotateInstallationId()" in key_store)
check("ECDSA SHA-256 signing", "SIGNATURE_ALGORITHM = \"SHA256withECDSA\"" in key_store)
check("account + installation namespacing", "aliasFor(userId, deviceId)" in key_store and "noBackupFilesDir" in key_store)
check("key creation/signing operations are synchronized", "= synchronized(INSTALLATION_LOCK)" in key_store)
check("proof cannot sign for a different installation id", 'check(deviceId == deviceIdNow)' in key_store)
check("DER to 64-byte JOSE ECDSA conversion", "derToJose" in key_store and "P256_COMPONENT_BYTES" in key_store)
check("domain-separated payload binds device enrollment fields", all(x in key_store for x in ["PULSE-DEVICE-ENROLLMENT-v1", "userId", "deviceId", "challengeId", "nonce", "publicKeyBase64Url"]))
check("client calls enrollment Edge Function", 'functions/v1/device-enrollment' in gateway and "enrollDeviceProof" in gateway)
check("client has device list and revocation APIs", "listDeviceProofs" in gateway and "revokeDeviceProof" in gateway)
check("profile includes trusted device section and manual re-enrollment", "ДОВЕРЕННЫЕ УСТРОЙСТВА" in activity and "onRevokeDeviceProof" in activity and "onEnrollCurrentDeviceProof" in activity)
check("edge requires authenticated user", "auth.getUser()" in edge and 'return json(401, { error: "unauthorized" })' in edge)
check("edge issues 32-byte nonce with 5-minute expiry", "new Uint8Array(32)" in edge and "5 * 60 * 1000" in edge)
check("edge uses atomic service-side challenge rate limit", 'admin.rpc("pulse_issue_device_enrollment_challenge"' in edge and "too_many_device_challenges" in edge and "pg_advisory_xact_lock" in sql and "clock_timestamp()" in sql)
check("edge verifies WebCrypto P-256 ECDSA", 'name: "ECDSA", namedCurve: "P-256"' in edge and 'hash: "SHA-256"' in edge and "crypto.subtle.verify" in edge)
check("edge consumes challenge compare-and-set", '.is("consumed_at", null)' in edge and 'challenge_replayed' in edge)
check("edge rejects key change and revoked device", "device_key_changed_requires_new_installation" in edge and "device_revoked" in edge)
check("new device proof table is owner-only and service-write", "pulse_device_proofs_select_own" in sql and "grant all on public.pulse_device_proofs to service_role" in sql)
check("challenge table is not exposed to authenticated/anon", "revoke all on public.pulse_device_enrollment_challenges from public,anon,authenticated" in sql)
check("challenge issue RPC is service-role-only", "pulse_issue_device_enrollment_challenge" in sql and "to service_role" in sql)
check("old MLS direct registration/event writes revoked", all(x in sql for x in ["revoke all on public.pulse_devices from public,anon,authenticated", "revoke all on public.pulse_mls_key_packages from public,anon,authenticated", "revoke all on public.pulse_mls_events from public,anon,authenticated"]))
check("MLS active gate requires approved release attestation", "guard_pulse_mls_activation" in sql and "activation_attestation_id" in sql and "where id=new.activation_attestation_id and approved=true" in sql)
check("MLS trigger separates INSERT from UPDATE OLD-row access", "needs_validation := true" in sql and "needs_validation := old.state" in sql)
check("attestation requires storage, replay, media, multi-device and independent review", all(x in sql for x in ["durable_storage_tests_passed", "replay_epoch_tests_passed", "encrypted_media_tests_passed", "multi_device_revocation_tests_passed", "independent_review_passed"]))
check("approved release attestations are immutable", "guard_pulse_mls_release_attestation_immutability" in sql and "old.approved" in sql and "approved MLS release attestations are immutable" in sql)
check("SQL migration dollar-quoted function bodies are balanced", sql.count("$$") % 2 == 0)
check("SQL migration parentheses are balanced", sql.count("(") == sql.count(")"))
check("SQL migration single quotes are balanced", sql.count("'") % 2 == 0)
check("previous active MLS flags reset to pending", "set state='pending', activation_attestation_id=null" in sql)
check("Edge Function JWT verification is enabled", "[functions.device-enrollment]\nverify_jwt = true" in config)
check("ECDSA codec and payload unit test sources exist", all(x in unit for x in ["convertsMinimalDerIntegers", "stripsDerSignPadding", "rejectsMalformedOrOversizedDerValues", "enrollmentPayloadIsDomainSeparated", "convertsRealP256JcaSignatureToWebCryptoRawFormWithoutChangingVerification"]))
check("acceptance documents deployment and blocked E2E items", "Supabase staging acceptance" in acceptance and "Android JNI/UniFFI bridge" in acceptance)
check("security docs explicitly do not claim E2E", "does **not** claim E2E" in security_doc and "not production-ready" in security_doc.lower())

failed = [name for name, ok in checks if not ok]
for name, ok in checks:
    print(f"{'PASS' if ok else 'FAIL'}  {name}")
print(f"\nRESULT: {len(checks)-len(failed)} PASS / {len(failed)} FAIL")
if failed:
    sys.exit(1)
