#!/usr/bin/env python3
"""Source/static consistency checks for Pulse Messenger 4.57.0.

This validator intentionally does not claim PostgreSQL, Android, or Deno runtime acceptance.
"""
from __future__ import annotations

import json
import re
import subprocess
from pathlib import Path
from datetime import datetime, timezone

ROOT = Path(__file__).resolve().parents[1]
checks: list[dict[str, object]] = []

def check(name: str, ok: bool, detail: str = "") -> None:
    checks.append({"name": name, "passed": bool(ok), "detail": detail})


def read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8")

# Release identity and documentation.
build = read("app/build.gradle.kts")
check("versionName_4_57_0", 'versionName = "4.57.0"' in build)
check("versionCode_88", re.search(r"versionCode\s*=\s*88\b", build) is not None)
for doc in [
    "README.md", "CHANGELOG.md", "SCOPE_IMPLEMENTATION_4.57.0.md",
    "ACCEPTANCE_4.57.0.md", "RELEASE_VALIDATION_4.57.0.md",
    "REMAINING_ROADMAP_4.57.0.md",
]:
    check(f"document_exists:{doc}", (ROOT / doc).is_file())

# Backup archive integrity.
backup = read("app/src/main/java/com/pulse/messenger/account/AccountBackupArchive.kt")
for label, needle in [
    ("backup_sha256_build", '"sha256", digest.digest().toHex()'),
    ("backup_sha256_verify", "digest.digest().toHex()"),
    ("backup_reject_duplicate_zip_names", "дублирующиеся имена"),
    ("backup_reject_unindexed_entries", "неизвестные или неописанные файлы"),
    ("backup_reject_path_traversal", "row.optString(\"source_path\")"),
    ("backup_limit_16mib_snapshot", "MAX_SNAPSHOT_BYTES = 16L * 1024L * 1024L"),
    ("backup_limit_32mib_media", "MAX_SINGLE_MEDIA_BYTES = 32L * 1024L * 1024L"),
    ("backup_limit_2gib_total", "MAX_TOTAL_MEDIA_BYTES = 2L * 1024L * 1024L * 1024L"),
    ("backup_actual_copied_bytes", "copied == actualCopied"),
]:
    check(label, needle in backup)

tests = read("app/src/test/java/com/pulse/messenger/account/AccountBackupArchiveTest.kt")
for label in [
    "buildInspectAndStageVerifyMediaHash",
    "inspectRejectsMediaTamperingEvenWhenZipIsStructurallyValid",
    "inspectRejectsUnindexedZipEntries",
    "buildRejectsSourceThatLiesAboutCopiedByteCount",
    "inspectAllowsOnlyAccountJsonInLegacySnapshotOnlyArchive",
]:
    check(f"unit_test_source:{label}", label in tests)

account = read("backend/supabase/functions/account-management/index.ts")
for label, needle in [
    ("restore_atomic_claim_rpc", 'rpc("pulse_claim_account_backup_restore"'),
    ("restore_concurrency_conflict", '"restore_in_progress", status: 409'),
    ("restore_staging_abort", "async function abortRestoreStaging"),
    ("restore_exact_staging_inventory", "backup_staging_manifest_mismatch"),
    ("restore_sha256_server_verification", "staged_media_hash_mismatch"),
    ("restore_http_status_preserved", "Number(restored.status ?? 400)"),
    ("restore_reject_unsupported_backup", "unsupported_backup_format"),
    ("restore_call_history_import", '"История звонков"'),
    ("restore_call_signaling_secrets_scrubbed", "livekit_room: _livekitRoom"),
]:
    check(label, needle in account)

maintenance = read("backend/supabase/functions/message-maintenance/index.ts")
check("restore_staging_48h_cleanup", "48 * 60 * 60 * 1000" in maintenance)
check("maintenance_calls_1to1_sweeper", 'rpc("pulse_sweep_stale_call_sessions"' in maintenance)
check("maintenance_calls_group_sweeper", 'rpc("pulse_sweep_stale_group_call_participants"' in maintenance)
check("maintenance_backup_restore_sweeper", "cleanStaleBackupRestores(20)" in maintenance)

# Call liveness and E2E concurrency guards.
migration = read("backend/migrations/20261228230000_backup_calls_viewonce_reliability.sql")
for label, needle in [
    ("restore_claim_function", "pulse_claim_account_backup_restore"),
    ("call_heartbeat_rpc", "pulse_call_heartbeat"),
    ("call_liveness_index", "call_sessions_liveness_idx"),
    ("ringing_timeout_from_creation", "status='ringing' and created_at < now()-interval '75 seconds'"),
    ("accepted_call_timeout_from_heartbeat", "status='accepted' and last_heartbeat_at < now()-interval '75 seconds'"),
    ("group_call_heartbeat_rpc", "pulse_group_call_heartbeat"),
    ("group_participant_90sec_timeout", "last_seen_at < now()-interval '90 seconds'"),
    ("call_creation_e2e_trigger", "reject_call_session_for_e2e"),
    ("group_room_e2e_trigger", "reject_group_call_room_for_e2e"),
    ("mls_activation_shared_lock", "pg_advisory_xact_lock(hashtextextended(new.chat_id::text,0))"),
    ("call_sweeper_service_only", "grant execute on function public.pulse_sweep_stale_call_sessions(integer) to service_role"),
]:
    check(label, needle in migration)
call_controller = read("app/src/main/java/com/pulse/messenger/calls/CallController.kt")
main_activity = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
group_client = read("app/src/main/java/com/pulse/messenger/calls/LiveKitGroupCallClient.kt")
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
check("android_1to1_heartbeat_20sec", "heartbeatCallSession(session, callId)" in call_controller and "20_000L" in call_controller)
check("android_group_heartbeat_20sec", "heartbeatGroupCall(session, roomId)" in group_client and "20_000L" in group_client)
check("android_group_heartbeat_retry", "восстанавливаем присутствие" in group_client)
check("gateway_call_heartbeat_rpc", 'pulse_call_heartbeat' in gateway)
check("gateway_group_heartbeat_rpc", 'pulse_group_call_heartbeat' in gateway)

# View-once authorization, bounded body/object and lease-fenced stream.
main = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
view_once = read("backend/supabase/functions/view-once-media/index.ts")
for label, needle in [
    ("view_once_auth_get_user", "auth.getUser()"),
    ("view_once_mfa_aal2", "requireAal2WhenEnrolled"),
    ("view_once_membership_check", 'from("chat_members")'),
    ("view_once_e2e_fail_closed", "e2e_view_once_requires_mls_client"),
    ("view_once_bounded_request_body", "readBoundedBody(request, 8192)"),
    ("view_once_storage_preflight_size", "view_once_file_too_large_or_unbounded"),
    ("view_once_no_reusable_signed_url", "/storage/v1/object/pulse-media/"),
    ("view_once_service_role_storage_fetch", "Authorization: `Bearer ${serviceKey}`"),
    ("view_once_stream_byte_limit", "streamedBytes > MAX_BYTES"),
    ("view_once_stream_exact_size", "streamedBytes !== expectedBytes"),
    ("view_once_no_store", '"cache-control": "no-store, private, max-age=0"'),
    ("view_once_nosniff", '"x-content-type-options": "nosniff"'),
]:
    check(label, needle in view_once)
check("viewonce_download_content_length_verification", "expectedLength >= 0L && total != expectedLength" in gateway)
check("viewonce_presented_only_after_decoded_media", "onContentPresented = { if (content.ephemeral) markViewOnceContentPresented() }" in main_activity and "onSuccess = { reportContentPresented() }" in main_activity and "onRenderedFirstFrame()" in main_activity)
check("viewonce_claim_released_on_failed_download", "releaseViewOnceClaim(active, messageId, acquiredLease)" in main_activity)
check("call_heartbeat_denial_ends_local_call", "Сеанс звонка завершён или потерял участника." in call_controller and "finishLocal()" in call_controller)
check("view_once_config_verify_jwt", "[functions.view-once-media]\nverify_jwt = true" in read("backend/supabase/config.toml"))
for label, needle in [
    ("view_once_lease_token", "lease_token uuid"),
    ("view_once_lease_completion_fence", "p_lease_token"),
    ("view_once_claim_release_rpc", "release_view_once_message"),
    ("view_once_proxy_size_max", "const MAX_BYTES = 30 * 1024 * 1024"),
]:
    check(label, needle in migration or needle in view_once)
check("view_once_temp_cleanup", "finishViewOnceViewer" in main and 'file.name.startsWith("pulse-view-once-")' in main)
check("view_once_cancellation_cleanup", "openedFile?.let" in main and "CancellationException" in main)
check("view_once_flag_secure", "FLAG_SECURE" in main)
check("view_once_download_error_deletes_temp", "file.delete()" in gateway[gateway.find("suspend fun downloadViewOnceToTempFile"):gateway.find("suspend fun listStickerCatalog")])

# Lexical sanity of the migration only (not a PostgreSQL parser).
dollar_pairs = migration.count("$$") % 2 == 0
single_quotes = 0
idx = 0
while idx < len(migration):
    if migration[idx] == "'":
        if idx + 1 < len(migration) and migration[idx + 1] == "'":
            idx += 2
            continue
        single_quotes += 1
    idx += 1
check("migration_dollar_quotes_balanced", dollar_pairs)
check("migration_single_quotes_balanced", single_quotes % 2 == 0)
check("migration_transaction_wrapped", migration.strip().lower().startswith("-- pulse messenger") and "begin;" in migration and migration.strip().lower().endswith("commit;"))

# TypeScript syntax transpilation for changed Edge Functions.
ts_files = [
    "backend/supabase/functions/account-management/index.ts",
    "backend/supabase/functions/message-maintenance/index.ts",
    "backend/supabase/functions/start-group-call/index.ts",
    "backend/supabase/functions/livekit-token/index.ts",
    "backend/supabase/functions/view-once-media/index.ts",
]
node_code = r'''const fs=require('fs'); const ts=require('typescript'); const files=JSON.parse(process.argv[1]); let errors=[]; for (const f of files) { const src=fs.readFileSync(f,'utf8'); const r=ts.transpileModule(src,{fileName:f,reportDiagnostics:true,compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}); for (const d of (r.diagnostics||[]).filter(x=>x.category===ts.DiagnosticCategory.Error)) errors.push(f+': '+ts.flattenDiagnosticMessageText(d.messageText,' ')); } if(errors.length){console.error(errors.join('\n'));process.exit(1);} console.log(files.length);'''
try:
    result = subprocess.run(["node", "-e", node_code, json.dumps(ts_files)], cwd=ROOT, text=True, capture_output=True, check=True)
    parsed = int(result.stdout.strip())
    check("edge_functions_typescript_syntax", parsed == len(ts_files), f"transpiled {parsed}/{len(ts_files)} Edge Functions; syntax only")
except Exception as exc:
    check("edge_functions_typescript_syntax", False, str(exc))

passed = sum(1 for item in checks if item["passed"])
report = {
    "version": "4.57.0",
    "version_code": 88,
    "checked_at_utc": datetime.now(timezone.utc).isoformat(),
    "passed": passed,
    "failed": len(checks) - passed,
    "total": len(checks),
    "checks": checks,
    "scope_note": "Static source checks only. Not a substitute for Gradle, Deno, PostgreSQL, Supabase, TURN/LiveKit, physical-device, or independent security acceptance.",
}
output = ROOT / "STATIC_VALIDATION_4.57.0.json"
output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"{passed}/{len(checks)} checks passed; report: {output}")
for item in checks:
    if not item["passed"]:
        print("FAIL:", item["name"], item.get("detail", ""))
raise SystemExit(0 if passed == len(checks) else 1)
