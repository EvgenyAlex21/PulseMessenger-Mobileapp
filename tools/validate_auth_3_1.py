#!/usr/bin/env python3
"""Static source-contract checks for Pulse Messenger Auth section 3.1."""
from __future__ import annotations
import json
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
checks: list[dict[str, str | bool]] = []

def check(name: str, ok: bool, detail: str = "") -> None:
    checks.append({"name": name, "passed": bool(ok), "detail": detail})

def read(rel: str) -> str:
    path = ROOT / rel
    if not path.exists():
        return ""
    return path.read_text(encoding="utf-8", errors="replace")

# Release metadata
build = read("app/build.gradle.kts")
check("version_name_4_40_0", 'versionName = "4.40.0"' in build)
check("version_code_71", "versionCode = 71" in build)

# Input validation and email/password recovery
policy = read("app/src/main/java/com/pulse/messenger/cloud/AuthInputPolicy.kt")
auth_ui = read("app/src/main/java/com/pulse/messenger/cloud/AuthScreen.kt")
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
check("shared_auth_input_policy_exists", bool(policy))
check("email_validation", "fun isValidEmail" in policy and "emailPattern" in policy)
check("e164_validation", "fun isValidPhone" in policy and r"\+[1-9]" in policy)
check("otp_length_policy_6_to_8", "[0-9]{6,8}" in policy)
check("password_minimum_8", "MIN_PASSWORD_LENGTH = 8" in policy)
check("password_confirmation_policy", "fun passwordsMatch" in policy and "passwordsMatch(password, confirmPassword)" in auth_ui)
check("display_name_policy", "fun isValidDisplayName" in policy and "2..80" in policy)
check("signup_redirect_to", "auth/v1/signup" in gateway and "redirect_to=${enc(redirectUri)}" in gateway)
check("signup_confirmation_resend_endpoint", "auth/v1/resend" in gateway and "type\" , \"signup" not in gateway)
check("signup_confirmation_resend_ui", "Отправить письмо подтверждения повторно" in auth_ui)
check("password_recovery_endpoint", "auth/v1/recover" in gateway)
check("generic_password_recovery_response", "Если аккаунт с таким адресом существует" in auth_ui)
check("password_recovery_screen", "fun PulsePasswordRecoveryScreen" in auth_ui and "auth/v1/user" in gateway)
check("password_change_requires_reauthentication", "reauthenticationRequired = true" in gateway and "session = null" in gateway)
check("email_token_hash_callback", "auth/v1/verify" in gateway and "token_hash" in gateway)

# SMS OTP
check("phone_otp_endpoint", "auth/v1/otp" in gateway and '"type", "sms"' in gateway)
check("phone_ui_resend_cooldown", "resendCooldown = 60" in auth_ui)
check("phone_input_uses_e164_policy", "AuthInputPolicy.normalizePhone" in gateway and "AuthInputPolicy.isValidPhone" in gateway)

# OAuth PKCE
pkce_store = read("app/src/main/java/com/pulse/messenger/cloud/OAuthPkceStore.kt")
check("oauth_provider_allowlist", 'setOf("google", "apple")' in gateway and 'setOf("google", "apple")' in pkce_store)
check("oauth_secure_random", "SecureRandom().nextBytes(it)" in gateway)
check("oauth_s256_challenge", 'MessageDigest.getInstance("SHA-256")' in gateway and 'code_challenge_method=s256' in gateway and "Base64.URL_SAFE" in gateway)
check("oauth_code_exchange_pkce", "grant_type=pkce" in gateway and '"code_verifier", pending.verifier' in gateway)
check("oauth_verifier_encrypted_gcm", 'AES/GCM/NoPadding' in pkce_store and "AndroidKeyStore" in pkce_store)
check("oauth_verifier_one_time", 'remove("pending").commit()' in pkce_store)
check("oauth_verifier_5_min_ttl", "MAX_AGE_MILLIS = 5 * 60 * 1000L" in pkce_store)
check("oauth_callback_query_and_fragment", "getQueryParameter(name)" in read("app/src/main/java/com/pulse/messenger/MainActivity.kt") and "fragmentQuery" in read("app/src/main/java/com/pulse/messenger/MainActivity.kt"))
check("oauth_no_custom_state_parameter", '"&state=' not in gateway and 'put("state"' not in gateway)
check("oauth_callback_deep_link_registered", 'android:scheme="com.pulse.messenger" android:host="auth" android:path="/callback"' in read("app/src/main/AndroidManifest.xml"))
check("legacy_callback_retained", 'android:scheme="pulse" android:host="auth" android:path="/callback"' in read("app/src/main/AndroidManifest.xml"))

# Passkeys and secure session persistence
check("passkey_credential_manager_flow", "signInWithPasskeyCredentialManager" in read("app/src/main/java/com/pulse/messenger/MainActivity.kt"))
check("passkey_web_authn_gateway", "auth/v1/passkeys/registration/options" in gateway and "auth/v1/passkeys/authentication/verify" in gateway)
session_store = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseSession.kt")
manifest = read("app/src/main/AndroidManifest.xml")
check("session_store_aes_gcm", 'AES/GCM/NoPadding' in session_store and "AndroidKeyStore" in session_store)
check("jwt_base64_android_api_compat", "Base64.URL_SAFE" in session_store and "java.util.Base64" not in session_store)
check("session_store_commit_checked", ".commit()" in session_store and "fun write(session: SupabaseSession): Boolean" in session_store)
check("android_backup_disabled", 'android:allowBackup="false"' in manifest)

# Refresh coordination
coordinator = read("app/src/main/java/com/pulse/messenger/cloud/SessionRefreshCoordinator.kt")
main_activity = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
push_service = read("app/src/main/java/com/pulse/messenger/push/PulseMessagingService.kt")
outbox = read("app/src/main/java/com/pulse/messenger/data/OutboxSyncWorker.kt")
check("refresh_mutex_serialization", "Mutex()" in coordinator and "mutex.withLock" in coordinator)
check("main_activity_uses_refresh_coordinator", "SessionRefreshCoordinator.refreshIfNeeded" in main_activity)
check("fcm_uses_refresh_coordinator", "SessionRefreshCoordinator.refreshIfNeeded" in push_service)
check("outbox_uses_refresh_coordinator", "SessionRefreshCoordinator.refreshIfNeeded" in outbox)
check("cross_account_superseded_outcome", "SessionRefreshOutcome.Superseded" in coordinator and "expected.userId, current.userId" in coordinator)
check("all_refresh_consumers_handle_superseded", "SessionRefreshOutcome.Superseded" in main_activity and "SessionRefreshOutcome.Superseded" in push_service and "SessionRefreshOutcome.Superseded" in outbox)
check("no_refresh_directly_from_push_or_outbox", "gateway.refresh(" not in push_service and "api.refresh(" not in outbox)
check("session_store_write_centralized", "store.write(" in coordinator and "sessionStore.write(" not in main_activity)
check("logout_clears_local_session_before_remote", main_activity.find("SessionRefreshCoordinator.clearSession(sessionStore") < main_activity.find("gateway.signOut(activeSession)"))

# Auth-session inventory/revocation migration
migration = read("backend/migrations/20261226_auth_session_management.sql")
check("session_device_table_rls", "create table if not exists public.pulse_auth_session_devices" in migration and "enable row level security" in migration)
check("session_rpcs_security_definer", migration.count("security definer") >= 4)
check("session_rpcs_lock_search_path", migration.count("set search_path = public, auth, pg_temp") >= 4)
check("session_register_checks_uid_session", "auth.uid()" in migration and "auth.jwt() ->> 'session_id'" in migration and "from auth.sessions" in migration)
check("session_list_scoped_by_user", "where s.user_id = v_user_id" in migration and "v_user_id is null or v_current_session_id is null" in migration)
check("single_revoke_blocks_current", "p_session_id = v_current_session_id" in migration and migration.count("v_user_id is null or v_current_session_id is null") >= 3)
check("bulk_revoke_preserves_current", "s.id <> v_current_session_id" in migration)
check("authenticated_rpc_grants", "grant execute on function public.pulse_revoke_other_auth_sessions() to authenticated" in migration)
check("no_direct_table_grants_to_clients", "revoke all on table public.pulse_auth_session_devices from public, anon, authenticated" in migration)
check("gateway_session_inventory_rpc", "pulse_list_auth_sessions" in gateway and "pulse_register_auth_session_device" in gateway)
check("gateway_individual_and_bulk_revoke", "pulse_revoke_auth_session" in gateway and "pulse_revoke_other_auth_sessions" in gateway)
check("profile_sessions_ui", "АКТИВНЫЕ СЕАНСЫ" in main_activity and "Завершить все остальные сеансы" in main_activity)
check("revoke_jwt_exp_caveat_in_ui", "access token" in main_activity.lower() and "до истечения срока" in main_activity)

# Tests and docs
check("input_policy_unit_tests", bool(read("app/src/test/java/com/pulse/messenger/cloud/AuthInputPolicyTest.kt")))
check("refresh_policy_unit_tests", bool(read("app/src/test/java/com/pulse/messenger/cloud/SessionRefreshPolicyTest.kt")))
check("secure_auth_storage_instrumentation_tests", bool(read("app/src/androidTest/java/com/pulse/messenger/cloud/AuthSecureStorageTest.kt")))
check("setup_document_exists", bool(read("AUTH_ANDROID_SETUP.md")))
check("feature_3_1_document_exists", bool(read("FEATURE_3_1_AUTH_IMPLEMENTATION_4.40.0.md")))
check("staging_acceptance_document_exists", bool(read("backend/tests/auth_session_management_acceptance.md")))
check("acceptance_document_exists", bool(read("ACCEPTANCE_4.40.0.md")))

passed = sum(1 for c in checks if c["passed"])
failed = len(checks) - passed
result = {
    "project": "Pulse Messenger",
    "version": "4.40.0",
    "scope": "feature 3.1 registration and sign-in",
    "validator": "tools/validate_auth_3_1.py",
    "passed": passed,
    "failed": failed,
    "total": len(checks),
    "checks": checks,
}
out = ROOT / "AUTH_3_1_VALIDATION_4.40.0.json"
out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"Auth 3.1 static validation: {passed} PASS / {failed} FAIL ({len(checks)} checks)")
for item in checks:
    if not item["passed"]:
        print("FAIL:", item["name"], item["detail"])
if failed:
    sys.exit(1)
