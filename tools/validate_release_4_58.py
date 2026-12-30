#!/usr/bin/env python3
"""Static source/consistency checks for Pulse Messenger 4.58.0.

This validator deliberately does not claim PostgreSQL, Android runtime, Edge runtime,
cryptographic audit, or physical-device staging acceptance.
"""
from __future__ import annotations
import json
import re
import subprocess
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
checks: list[dict[str, object]] = []

def check(name: str, ok: bool, detail: str = "") -> None:
    checks.append({"name": name, "passed": bool(ok), "detail": detail})

def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")

# Release identity and documentation.
build = read("app/build.gradle.kts")
check("version_name_4_58_0", 'versionName = "4.58.0"' in build)
check("version_code_89", re.search(r"versionCode\s*=\s*89\b", build) is not None)
for path in [
    "README.md", "CHANGELOG.md", "SCOPE_IMPLEMENTATION_4.58.0.md", "ACCEPTANCE_4.58.0.md",
    "RELEASE_VALIDATION_4.58.0.md", "REMAINING_ROADMAP_4.58.0.md", "STAGING_TWO_DEVICE_ACCEPTANCE_4.58.0.md",
    "tools/run_two_device_staging_acceptance.py", "backend/migrations/20261228240000_linked_devices_bots_miniapps_communities_v2.sql",
]:
    check(f"artifact_exists:{path}", (ROOT / path).is_file())

# Linked-device cryptographic sync.
sync = read("app/src/main/java/com/pulse/messenger/security/DeviceSyncKeyStore.kt")
for label, needle in [
    ("linked_sync_ecdH", 'KeyAgreement.getInstance("ECDH")'),
    ("linked_sync_hkdf_sha256", 'Mac.getInstance("HmacSHA256")'),
    ("linked_sync_aes_gcm", 'Cipher.getInstance("AES/GCM/NoPadding")'),
    ("linked_sync_aad", "updateAAD(aad)"),
    ("linked_sync_android_keystore_agree_key", "KeyProperties.PURPOSE_AGREE_KEY"),
    ("linked_sync_api_31_guard", "Build.VERSION_CODES.S"),
    ("linked_sync_fallback_wrapped_key", "wrapPrivate(userId, privateBytes)"),
    ("linked_sync_plaintext_bound", "MAX_PLAINTEXT_BYTES = 256 * 1024"),
    ("linked_sync_ciphertext_sha256", "sha256(encoded.toByteArray(Charsets.UTF_8))"),
]:
    check(label, needle in sync)
proof_store = read("app/src/main/java/com/pulse/messenger/security/DeviceProofKeyStore.kt")
check("linked_sync_peer_signature_verify", "fun verifyPeerPayload" in proof_store and "EcdsaSignatureCodec.joseToDer" in proof_store)
check("linked_sync_jose_der_codec", "fun joseToDer" in proof_store)
platform = read("app/src/main/java/com/pulse/messenger/PlatformHubScreen.kt")
for label, needle in [
    ("linked_sync_register_key", "gateway.registerDeviceSyncKey(context, session, proof.id, publicKey, fingerprint)"),
    ("linked_sync_peer_key_signature_check", "verifyPeerPayload(envelope.senderProofPublicKey"),
    ("linked_sync_decrypt_before_apply", "syncStore.decryptFromPeer"),
    ("linked_sync_ack_after_apply", "gateway.ackDeviceSyncEnvelope(session, envelope.id)"),
    ("linked_sync_preferences_payload", '"preferences" to prefsPayload'),
    ("linked_sync_drafts_payload", '"drafts" to draftsPayload'),
    ("linked_sync_conflict_safe_merge", "mergeDeviceDrafts(session.userId, drafts)"),
    ("linked_sync_polling", "delay(45_000)"),
]:
    check(label, needle in platform)
outbox = read("app/src/main/java/com/pulse/messenger/data/PendingMessageOutbox.kt")
check("linked_sync_draft_export", "exportDraftsForDeviceSync" in outbox)
check("linked_sync_draft_conflict_protection", "DeviceDraftSyncMergeResult" in outbox and "conflicts" in outbox)
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
for label, needle in [
    ("linked_sync_edge_registration", '"register_sync_key"'),
    ("linked_sync_targets_rpc", "pulse_list_device_sync_targets"),
    ("linked_sync_envelope_put_rpc", "pulse_put_device_sync_envelope"),
    ("linked_sync_envelope_inbox_rpc", "pulse_list_pending_device_sync_envelopes"),
    ("linked_sync_envelope_ack_rpc", "pulse_ack_device_sync_envelope"),
]:
    check(label, needle in gateway)
edge_linked = read("backend/supabase/functions/linked-device/index.ts")
for label, needle in [
    ("linked_sync_edge_session_binding", "claims.session_id"),
    ("linked_sync_edge_active_device", 'from("pulse_linked_devices")'),
    ("linked_sync_edge_device_signature", "crypto.subtle.verify"),
    ("linked_sync_edge_fingerprint", 'crypto.subtle.digest("SHA-256"'),
    ("linked_sync_edge_mfa", "requireAal2WhenEnrolled"),
]:
    check(label, needle in edge_linked)

# SQL linked-device inbox/outbox permissions and ACK identity.
sql = read("backend/migrations/20261228240000_linked_devices_bots_miniapps_communities_v2.sql")
for label, needle in [
    ("sql_sync_envelopes_table", "create table if not exists public.pulse_device_sync_envelopes"),
    ("sql_sync_rls_enabled", "alter table public.pulse_device_sync_envelopes enable row level security"),
    ("sql_sync_direct_table_access_revoked", "revoke all on public.pulse_device_sync_envelopes from public,anon,authenticated"),
    ("sql_sync_current_session_check", "pulse_assert_current_linked_device_active"),
    ("sql_sync_sender_signature_metadata", "sync_key_signature text"),
    ("sql_sync_immutable_envelope_insert", "insert into public.pulse_device_sync_envelopes"),
    ("sql_sync_ack_by_envelope_id", "where id=p_envelope_id and user_id=auth.uid() and recipient_linked_device_id=target_id"),
    ("sql_sync_no_plain_key_rpc", "Device sync key registration is performed only by linked-device Edge Function"),
    ("sql_sync_authenticated_rpc_grants", "grant execute on function public.pulse_ack_device_sync_envelope(uuid) to authenticated"),
]:
    check(label, needle in sql)

# Bot API: inline, callback, markup, team and analytics.
bot_edge = read("backend/supabase/functions/bot-api/index.ts")
for label, needle in [
    ("bot_inline_answer_action", '"answerInlineQuery"'),
    ("bot_callback_answer_action", '"answerCallbackQuery"'),
    ("bot_analytics_action", '"getAnalytics"'),
    ("bot_inline_result_bounds", "raw.length > 20"),
    ("bot_inline_answer_one_time", '.eq("answered", false)'),
    ("bot_callback_answer_one_time", '.is("answered_at", null)'),
    ("bot_markup_rpc", "pulse_bot_send_message_with_markup"),
]:
    check(label, needle in bot_edge)
for label, needle in [
    ("bot_inline_query_table", "create table if not exists public.pulse_bot_inline_queries"),
    ("bot_callback_table", "create table if not exists public.pulse_bot_callback_queries"),
    ("bot_keyboard_table", "create table if not exists public.pulse_bot_message_markup"),
    ("bot_team_table", "create table if not exists public.pulse_bot_team_members"),
    ("bot_audit_table", "create table if not exists public.pulse_bot_audit_events"),
    ("bot_inline_query_rpc", "pulse_submit_bot_inline_query"),
    ("bot_callback_user_membership_check", "callback_forbidden"),
    ("bot_e2e_callback_fail_closed", "bot_callbacks_disabled_for_e2e_chat"),
    ("bot_webhook_trigger", "pulse_bot_update_webhook_enqueue"),
    ("bot_owner_team_membership_controls", "bot_owner_required"),
    ("bot_manager_developer_permissions", "t.role in ('manager','developer')"),
    ("bot_analyst_readonly_analytics", "bot_analytics_access_denied"),
    ("bot_team_member_listing", "team.user_id=auth.uid()"),
    ("bot_list_my_bots_grant", "grant execute on function public.pulse_list_my_bots() to authenticated"),
]:
    check(label, needle in sql)
for label, needle in [
    ("bot_inline_ui_query_loop", "for (attempt in 0 until 15)"),
    ("bot_inline_ui_send_selected_result", "gateway.sendMessage(session, chosenChat, result.messageText)"),
    ("bot_team_ui_role_gate", 'chosenBotRole in setOf("owner", "manager", "developer")'),
    ("bot_team_owner_only_roster", 'chosenBotRole == "owner"'),
]:
    check(label, needle in platform)
main = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
check("bot_keyboard_render", "message.botInlineKeyboard.forEach" in main)
check("bot_callback_ui", "gateway.pressBotCallback" in main and "gateway.getBotCallbackResult" in main)

# Mini Apps.
for label, needle in [
    ("miniapp_registry_metadata", "p_developer_contact"),
    ("miniapp_catalog_search", "pulse_discover_mini_apps"),
    ("miniapp_https_policy", "privacy_policy_url"),
    ("miniapp_terms_metadata", "terms_url"),
    ("miniapp_icon_metadata", "icon_url"),
    ("miniapp_catalog_rpc_grant", "grant execute on function public.pulse_discover_mini_apps(text) to authenticated"),
]:
    check(label, needle in sql)
for label, needle in [
    ("miniapp_publisher_display", "Разработчик:"),
    ("miniapp_policy_display", "Политика конфиденциальности"),
    ("miniapp_terms_display", "Условия использования"),
    ("miniapp_explicit_consent", "Разрешить и открыть"),
    ("miniapp_file_access_disabled", "settings.allowFileAccess = false"),
    ("miniapp_content_access_disabled", "settings.allowContentAccess = false"),
    ("miniapp_file_url_access_disabled", "settings.allowUniversalAccessFromFileURLs = false"),
    ("miniapp_third_party_cookies_disabled", "setAcceptThirdPartyCookies(this, false)"),
    ("miniapp_mixed_content_disabled", "MIXED_CONTENT_NEVER_ALLOW"),
    ("miniapp_popups_disabled", "settings.setSupportMultipleWindows(false)"),
    ("miniapp_ssl_errors_canceled", "handler.cancel()"),
    ("miniapp_fragment_token_removed", "params.delete('pulseLaunchToken')"),
    ("miniapp_same_origin_policy", "target.host.equals(registered.host, true)"),
]:
    check(label, needle in platform)

# Communities.
for label, needle in [
    ("community_parent_column", "parent_community_id uuid references public.pulse_communities"),
    ("community_tree_serialization", "pg_advisory_xact_lock(hashtextextended('pulse-community-tree-v1',0))"),
    ("community_cycle_detection", "community_hierarchy_cycle"),
    ("community_subtree_depth_check", "depth_to_parent + 1 + subtree_depth > 8"),
    ("community_effective_role", "pulse_community_effective_role"),
    ("community_direct_role_priority", "case when a.depth=0 then 100 else 50-a.depth end priority"),
    ("community_grant_reconcile", "pulse_reconcile_community_tree_memberships"),
    ("community_audit_table", "pulse_community_audit_events"),
    ("community_audit_triggers", "pulse_community_audit_members"),
    ("community_owner_immutable", "community_owner_role_immutable"),
    ("community_admin_role_limit", "only_owner_can_promote_admin"),
    ("community_member_management_rpc", "pulse_list_community_members"),
    ("community_audit_reader_role_gate", "community_audit_access_denied"),
    ("community_list_rpc_grant", "grant execute on function public.pulse_list_communities() to authenticated"),
]:
    check(label, needle in sql)
for label, needle in [
    ("community_hierarchy_ui", "Вложенная структура"),
    ("community_member_management_ui", "Участники и роли"),
    ("community_audit_ui", "Журнал действий сообщества"),
]:
    check(label, needle in platform)

# Two physical device acceptance runner and current real environment result.
runner = read("tools/run_two_device_staging_acceptance.py")
check("acceptance_runner_two_device_requirement", "Two distinct authorized physical Android devices are required." in runner)
check("acceptance_runner_14_scenarios", "len(STEPS)" in runner and runner.count('("') >= 14)
check("acceptance_runner_screenshot", 'exec-out", "screencap", "-p"' in runner)
check("acceptance_runner_logcat", '"logcat", "-d"' in runner)
check("acceptance_runner_explicit_manual_attestation", "operator attestation" in runner)
check("acceptance_docs_explain_not_run", "NOT RUN" in read("STAGING_TWO_DEVICE_ACCEPTANCE_4.58.0.md"))
report_path = ROOT / "acceptance_evidence/4.58.0/acceptance-report.json"
if report_path.exists():
    staging_report = json.loads(report_path.read_text(encoding="utf-8"))
    check("physical_staging_report_honest_not_run", staging_report.get("status") == "NOT RUN", str(staging_report.get("blocker", "")))
else:
    check("physical_staging_report_honest_not_run", False, "The runner report is missing")

# Unit test source and basic syntax checks.
codec_test = ROOT / "app/src/test/java/com/pulse/messenger/security/DeviceProofSignatureCodecTest.kt"
check("ecdsa_signature_codec_test_source", codec_test.is_file())
if codec_test.exists():
    kt_test = codec_test.read_text(encoding="utf-8")
    check("ecdsa_signature_roundtrip_test", "derToJose" in kt_test and "joseToDer" in kt_test and "verify" in kt_test)
else:
    check("ecdsa_signature_roundtrip_test", False)

# SQL lexical sanity only; not a PostgreSQL parser.
dollar = sql.count("$$") % 2 == 0
single = 0
idx = 0
while idx < len(sql):
    if sql[idx] == "'":
        if idx + 1 < len(sql) and sql[idx + 1] == "'":
            idx += 2
            continue
        single += 1
    idx += 1
check("sql_dollar_quotes_balanced", dollar)
check("sql_single_quotes_balanced", single % 2 == 0)
check("sql_transaction_wrapped", sql.lstrip().startswith("-- Pulse Messenger") and "begin;" in sql.lower() and sql.rstrip().lower().endswith("commit;"))

# Python syntax of the actual validators/runner.
try:
    compile(read("tools/run_two_device_staging_acceptance.py"), "tools/run_two_device_staging_acceptance.py", "exec")
    compile(read("tools/validate_release_4_58.py"), "tools/validate_release_4_58.py", "exec")
    check("python_syntax_acceptance_and_validator", True)
except SyntaxError as exc:
    check("python_syntax_acceptance_and_validator", False, str(exc))

passed = sum(1 for item in checks if item["passed"])
report = {
    "version": "4.58.0",
    "version_code": 89,
    "checked_at_utc": datetime.now(timezone.utc).isoformat(),
    "passed": passed,
    "failed": len(checks) - passed,
    "total": len(checks),
    "checks": checks,
    "limitations": [
        "Static source checks only; not Gradle compilation, Android runtime, PostgreSQL execution, Supabase deployment, Deno runtime or crypto audit.",
        "Two-device staging acceptance is NOT RUN because adb and physical devices were unavailable.",
        "No claims of production readiness are made.",
    ],
}
(ROOT / "STATIC_VALIDATION_4.58.0.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"4.58.0 static validation: {passed}/{len(checks)} PASS; {len(checks)-passed} FAIL")
for item in checks:
    if not item["passed"]:
        print(f"FAIL: {item['name']} {item.get('detail','')}")
raise SystemExit(0 if passed == len(checks) else 1)
