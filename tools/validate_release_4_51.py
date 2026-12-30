#!/usr/bin/env python3
"""Static source-contract validator for Pulse Messenger 4.51.0.

This does not replace Android/Gradle, Deno, PostgreSQL, Rust, device, staging,
interoperability or independent security testing.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
checks: list[dict[str, object]] = []

def check(name: str, ok: bool, detail: str = "") -> None:
    checks.append({"name": name, "status": "PASS" if ok else "FAIL", "detail": detail})

def read(rel: str) -> str:
    path = ROOT / rel
    return path.read_text(encoding="utf-8") if path.exists() else ""

# Release identity
build = read("app/build.gradle.kts")
check("versionName 4.51.0", 'versionName = "4.51.0"' in build)
check("versionCode 82", bool(re.search(r"versionCode\s*=\s*82\b", build)))

# Client MFA gate and TOTP flow
main = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
screens = read("app/src/main/java/com/pulse/messenger/cloud/AuthMfaScreens.kt")
policy = read("app/src/main/java/com/pulse/messenger/cloud/MfaAssurancePolicy.kt")
check("App-wide factor assurance check", "gateway.loadMfaAssurance(current)" in main)
check("MFA gate precedes MessengerApp", main.find("mfaGateState.required -> PulseMfaChallengeScreen") < main.find("activeSession != null -> MessengerApp"))
check("MFA errors fail closed", "mfaGateState.error != null -> MfaGateUnavailableScreen" in main)
check("Challenge screen verifies MFA", "gateway.verifyMfaChallenge(session, factor.id, challenge, code" in screens)
check("TOTP factor enrollment endpoint", '"auth/v1/factors"' in gateway and '"factor_type", "totp"' in gateway)
check("Challenge endpoint", '"auth/v1/factors/${enc(factorId)}/challenge"' in gateway)
check("Verify endpoint", '"auth/v1/factors/${enc(factorId)}/verify"' in gateway)
check("AAL2 token checked after verify", "MfaAssurancePolicy.isAal2(assurance)" in gateway)
check("Verified-factor deletion requires AAL2", "if (factorIsVerified && !MfaAssurancePolicy.isAal2" in gateway)
check("Malformed factor rows fail closed", "row == null" in gateway and "некорректный MFA-фактор" in gateway)
check("Unknown factor status fails closed", 'status !in setOf("verified", "unverified")' in gateway)
check("TOTP enrollment URI validated", 'uri.startsWith("otpauth://totp/")' in gateway)
check("QR generated locally", "MultiFormatWriter().encode(payload" in screens)
check("MFA policy rejects unknown assurance", 'currentLevel != "aal2"' in policy and 'accessTokenAal == "aal2"' in policy)
check("MFA policy unit tests included", (ROOT / "app/src/test/java/com/pulse/messenger/cloud/MfaAssurancePolicyTest.kt").exists())

# Database and API enforcement
migration = read("backend/migrations/20261227190000_mfa_totp_aal2_enforcement.sql")
check("Verified MFA factors checked server-side", "auth.mfa_factors" in migration and "factor.status = 'verified'" in migration)
check("JWT aal2 claim enforced", "auth.jwt() ->> 'aal'" in migration and "= 'aal2'" in migration)
check("Restrictive policy is used", "as restrictive for all to authenticated" in migration.lower())
check("RLS loops all current public ordinary/partition tables", "n.nspname = 'public'" in migration and "c.relkind in ('r', 'p')" in migration and "currently present" in migration)
check("DML guard trigger installed on ordinary/leaf tables", "pulse_mfa_aal2_write_guard" in migration and "before insert or update or delete" in migration.lower() and "relkind = 'r'" in migration)
check("Private Storage policy installed", "storage.objects" in migration and "pulse_mfa_aal2_required" in migration)
check("PostgREST pre-request function included", "pulse_mfa_pre_request" in migration and "pgrst.db_pre_request" in migration)
check("Existing PostgREST hook is preserved", "was preserved" in migration and "if there is one, leave it intact" in migration.lower())
check("PostgREST reload notification exists", "pg_notify('pgrst', 'reload config')" in migration)

# Privileged Edge Function coverage
helper = read("backend/supabase/functions/_shared/mfa.ts")
check("Shared Edge MFA helper requests authoritative factors", "/auth/v1/factors" in helper)
check("Edge helper denies AAL1 when factor verified", 'status === "verified"' in helper and 'aal !== "aal2"' in helper)
check("Edge helper rejects malformed authoritative factor collections", 'hasOwnProperty.call(factorPayload, "all")' in helper and '!Array.isArray(factorPayload.all)' in helper)
check("Edge helper validates factor IDs/types/status", 'factorType !== "totp"' in helper and 'factorId.length > 256' in helper)
check("Edge helper fails closed on malformed rows", "mfa_assurance_unavailable" in helper and "if (!factor || typeof factor !== \"object\" || Array.isArray(factor))" in helper)
edge_names = ["account-management", "transcribe-attachment", "livekit-token", "manage-group-call", "start-group-call", "device-enrollment", "turn-credentials"]
for name in edge_names:
    source = read(f"backend/supabase/functions/{name}/index.ts")
    helper_pos = source.find("requireAal2WhenEnrolled(")
    auth_pos = source.find("auth.getUser()")
    check(f"{name} verifies user then applies MFA guard", auth_pos >= 0 and helper_pos > auth_pos,
          "auth.getUser() must precede the privileged service-role guard")
edge_tests = read("backend/tests/mfa_edge_guard.test.ts")
check("Edge MFA tests include AAL1 denial/AAL2 acceptance", "AAL1 with a verified factor is denied" in edge_tests and "AAL2 is allowed" in edge_tests)
check("Edge MFA tests cover malformed data and Auth outage", "malformed factor list fails closed" in edge_tests and "Auth service error fails closed" in edge_tests)
check("Edge MFA tests cover null rows and invalid bearer", "malformed factor row fails closed" in edge_tests and "invalid bearer token is rejected" in edge_tests)
check("Deno MFA test workflow exists", (ROOT / ".github/workflows/supabase-mfa-guard.yml").exists())

# E2E fail-closed and explicit non-completion declaration
lib = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
check("Plaintext text blocked for E2E-active chat", "Отправка обычного текста заблокирована" in lib)
check("File upload blocked pending MLS media encryption", "клиентское E2E-шифрование медиа ещё не подключено" in lib)
check("Album upload blocked pending MLS media encryption", "Загрузка альбома заблокирована" in lib)
check("Sticker send blocked pending MLS encryption", "Отправка стикеров в E2E-чате заблокирована" in lib)
check("Location send blocked pending MLS encryption", "Отправка геолокации в E2E-чате заблокирована" in lib)
check("OpenMLS provider remains explicitly test-only", "uses in-memory storage" in read("native/mls-core/src/lib.rs"))
check("No JNI implementation is falsely present", "no Android-facing message API" in read("native/mls-core/src/lib.rs"))
check("E2E release status explicitly NOT E2E", "Release decision: NOT E2E" in read("SECURITY_E2E_4.51.0.md"))
check("E2E activation still requires service-side attestation", "release-attestation" in read("SECURITY_E2E_4.51.0.md"))

# Delivery documentation
for rel in ["MFA_TOTP_AAL2_4.51.0.md", "SECURITY_E2E_4.51.0.md", "MLS_STORAGE_4.51.0.md",
            "REMAINING_ROADMAP_4.51.0.md", "ACCEPTANCE_4.51.0.md", "RELEASE_VALIDATION_4.51.0.md",
            "backend/tests/mfa_totp_aal2_acceptance.md"]:
    check(f"Documentation present: {rel}", (ROOT / rel).is_file())
check("MFA Edge Function coverage documented", "following user-authenticated service-role functions" in read("MFA_TOTP_AAL2_4.51.0.md") and "account-management" in read("MFA_TOTP_AAL2_4.51.0.md"))

passed = sum(c["status"] == "PASS" for c in checks)
failed = len(checks) - passed
result = {
    "release": "4.51.0",
    "version_code": 82,
    "validator": "tools/validate_release_4_51.py",
    "passed": passed,
    "failed": failed,
    "total": len(checks),
    "checks": checks,
    "scope_note": "Static source-contract validation only; not Android/Deno/PostgreSQL/Rust runtime or production security acceptance.",
}
(ROOT / "STATIC_VALIDATION_4.51.0.json").write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
print(f"Pulse Messenger 4.51.0 static validation: {passed}/{len(checks)} PASS, {failed} FAIL")
for item in checks:
    if item["status"] == "FAIL":
        print(f"FAIL: {item['name']} {item.get('detail','')}")
sys.exit(1 if failed else 0)
