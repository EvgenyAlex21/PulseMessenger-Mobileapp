#!/usr/bin/env python3
"""Static source contract checks for Pulse Messenger 4.45.0 (3.8–3.10)."""
from pathlib import Path
import json
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
checks = []

def check(name: str, ok: bool, detail: str = "") -> None:
    checks.append({"name": name, "passed": bool(ok), "detail": detail})

def read(path: str) -> str:
    p = ROOT / path
    return p.read_text(encoding="utf-8") if (ROOT / path).exists() else ""

build = read("app/build.gradle.kts")
main = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
cache = read("app/src/main/java/com/pulse/messenger/data/EncryptedConversationCache.kt")
cache_worker = read("app/src/main/java/com/pulse/messenger/data/ConversationCacheSyncWorker.kt")
outbox = read("app/src/main/java/com/pulse/messenger/data/PendingMessageOutbox.kt")
outbox_worker = read("app/src/main/java/com/pulse/messenger/data/OutboxSyncWorker.kt")
media_cache = read("app/src/main/java/com/pulse/messenger/media/MediaCacheManager.kt")
draft_crypto = read("app/src/main/java/com/pulse/messenger/data/PortableDraftCrypto.kt")
backup = read("app/src/main/java/com/pulse/messenger/account/AccountBackupArchive.kt")
edge = read("backend/supabase/functions/account-management/index.ts")
maintenance = read("backend/supabase/functions/message-maintenance/index.ts")
migration = read("backend/migrations/20261227130000_offline_backup_viewonce_v2.sql")

check("versionName 4.45.0", 'versionName = "4.45.0"' in build)
check("versionCode 76", re.search(r"versionCode\s*=\s*76\b", build) is not None)

# Encrypted local conversation history and bounded sync.
for token in ["noBackupFilesDir", "AES/GCM/NoPadding", "AndroidKeyStore", "MAX_MESSAGES = 10_000", "MAX_CHATS = 500", "MAX_FILE_BYTES = 16 * 1024 * 1024", "syncRevision", "revision"]:
    check(f"Encrypted history cache: {token}", token in cache)
for token in ["MAX_CHATS_PER_RUN = 40", "PAGE_SIZE = 100", "MAX_PAGES_PER_CHAT = 100", "MAX_MESSAGES_PER_RUN = 20_000", "APPEND_OR_REPLACE", "schedulePeriodic", "cachePageMedia"]:
    check(f"Bounded WorkManager hydration: {token}", token in cache_worker)
check("Media prefetch requires explicit auto-download setting", "if (!mediaCache.autoDownloadEnabled) return" in cache_worker)
check("View-once and deleted media skipped by prefetch", "if (message.viewOnce || message.deleted) continue" in cache_worker)
check("Media cache persists ciphertext only", "Cipher.ENCRYPT_MODE" in media_cache and "prefetchEncrypted" in cache_worker)
check("Media prefetch is streaming instead of buffering all plaintext", "cipher.update(buffer, 0, count)" in media_cache and "ByteArrayOutputStream" not in media_cache)
check("Media cache decrypts with authenticated GCM finalization", "cipher.doFinal() // authenticates the full GCM payload" in media_cache)
check("Media cache uses private no-backup directory", "noBackupFilesDir, \"pulse_media_cache_encrypted\"" in media_cache)
check("Media cache quota configurable", "MIN_QUOTA" in media_cache and "MAX_QUOTA" in media_cache)
check("Temporary plaintext cache cleaned on startup", "mediaCache.cleanupPlaintextTemps()" in main)
check("Temporary plaintext cache deleted after viewing", "mediaCache.deletePlaintextTemp(it)" in main)

# Outbox, server idempotency, revisions and conflicts.
for kind in ["edit", "delete", "reaction", "pin", "chat_settings", "group_member_role", "group_member_remove", "group_rename", "group_permissions", "group_invite_revoke", "retention_policy"]:
    check(f"Outbox supports operation {kind}", kind in outbox and kind in outbox_worker)
for token in ["baseRevision", "serverRevision", "markMutationConflict", "mutationConflicts", "updateMutationBaseRevision", "coalesceChatMutations"]:
    check(f"Outbox conflict contract: {token}", token in outbox)
check("Conflict freezes a mutation until user resolution", 'nextAttemptAtEpochMs = Long.MAX_VALUE' in outbox and 'mutationConflicts' in outbox)
check("Drain blocks later operations for a chat after conflict/retry", "blockedChats += mutation.chatId" in outbox_worker and "mutation.chatId in blockedChats" in outbox_worker)
check("Offline group invite revocation has a base revision", "baseRevision = baseRevision, payloadJson = JSONObject().put(\"invite_id\"" in read("app/src/main/java/com/pulse/messenger/GroupModerationPanel.kt"))
check("Group moderation panel receives live chat revision", "baseRevision = chat.syncRevision" in main)
for token in ["chat_operation_receipts", "payload_hash", "operation_id", "p_base_revision", "current_revision", "operation_id_reused_with_different_payload"]:
    check(f"Server idempotency and revision SQL: {token}", token in migration)
check("Server records operation result for replay", "insert into public.chat_operation_receipts" in migration and "return prior.result" in migration)
check("Chat revisions track group/settings changes", "bump_chat_sync_revision_from_row" in migration and "chat_retention_category_settings_bump_sync_revision" in migration)
check("Gateway loads chat sync_revision", '"sync_revision"' in gateway and "syncRevision" in gateway)

# Cross-device draft crypto and CAS.
for token in ["PBKDF2WithHmacSHA256", "310_000", "AES/GCM/NoPadding", "SecretKeySpec", "payloadHash", "passphrase.size >= 12", "Android Keystore key"]:
    check(f"Cross-device draft crypto: {token}", token in draft_crypto or token in read("app/src/main/java/com/pulse/messenger/data/AdvancedMessagingPolicies.kt"))
check("Draft cloud CAS is used in UI", "saveEncryptedChatDraftCas" in main and "loadEncryptedChatDraft" in main)
check("Draft cloud conflicts require user resolution", "showDraftConflict" in main and "Использовать облачную" in main)
for token in ["upsert_chat_draft_cas", "p_base_revision", "p_encrypted_payload", "payload_hash", "status','conflict"]:
    check(f"Draft CAS SQL: {token}", token in migration)

# Portable backup export/restore.
for token in ["MAX_MEDIA_ITEMS = 10_000", "MAX_SINGLE_MEDIA_BYTES = 32L * 1024L * 1024L", "MAX_TOTAL_MEDIA_BYTES = 2L * 1024L * 1024L * 1024L", "media_manifest", "ZipFile", "verifiedBytes", "normalizePath"]:
    check(f"Backup archive validation: {token}", token in backup)
for token in ["restore_full_archive", "backup_restore_id", "messageIdMap", "ensureStorageCopy", "pulse-backup-staging", "restore_interrupted", "account_backup_restore_jobs"]:
    check(f"Full archive importer: {token}", token.lower() in edge.lower())
check("Restore writes imported chats as read-only archive", "is_backup_archive: true" in edge and "archived_member_labels" in edge)
check("Restore moves media into destination pulse-media", 'storage.from("pulse-media").upload(destination' in edge)
check("Restore retry cleans orphaned storage tree", "listStorageTree" in edge and "backup_restore_partial_storage_cleanup" in edge)
check("Active MLS chats excluded from export", "active MLS chats" in edge and "activeE2eIds" in edge)
check("View-once messages excluded from backup", "row.view_once !== true" in edge)
check("Backup restore UI stages media before RPC", "AccountBackupArchive.stageMedia" in main and "restoreFullAccountArchive" in main)

# View-once and retention.
for token in ["view_once", "view_once_deadline", "message_view_once_receipts", "claim_view_once_message", "access_expires_at", "90 seconds", "interval '7 days'", "pulse_media_read_members", "can_read_pulse_media_path"]:
    check(f"View-once SQL contract: {token}", token.lower() in migration.lower())
check("View-once bypasses persistent media cache", "if (message.viewOnce || message.deleted) continue" in cache_worker)
check("View-once media excluded from backup", "view_once !== true" in edge)
check("View-once viewer sets secure window flag", "FLAG_SECURE" in main)
check("View-once viewer deletes temp file", "viewOnceTempFile?.delete()" in main)
check("View-once recipient claim uses server RPC", "claim_view_once_message" in gateway)
for token in ["chat_retention_category_settings", "excluded_sender_ids", "after_send", "after_read", "purge_expired_messages", "expired_media_cleanup", "exclude_pinned"]:
    check(f"Retention SQL contract: {token}", token in migration)
check("Maintenance Edge Function purges expired messages", 'admin.rpc("purge_expired_messages"' in maintenance)
check("Maintenance Edge Function cleans expired media", "cleanExpiredMedia" in maintenance and 'admin.storage.from(row.bucket_id).remove' in maintenance)
check("Maintenance endpoint requires trusted secret", "PULSE_MAINTENANCE_SECRET" in maintenance and "x-pulse-maintenance-secret" in maintenance)

# Docs and acceptance.
for path in [
    "OFFLINE_BACKUP_VIEWONCE_4.45.0.md", "ACCEPTANCE_4.45.0.md", "RELEASE_VALIDATION_4.45.0.md",
    "REMAINING_ROADMAP_4.45.0.md", "backend/tests/offline_backup_viewonce_4_45_acceptance.md"
]:
    check(f"Documentation exists: {path}", (ROOT / path).exists())

passed = sum(1 for c in checks if c["passed"])
result = {"version": "4.45.0", "versionCode": 76, "passed": passed, "failed": len(checks) - passed,
          "total": len(checks), "checks": checks}
(ROOT / "STATIC_VALIDATION_4.45.0.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"Static validation: {passed}/{len(checks)} PASS")
for item in checks:
    if not item["passed"]:
        print("FAIL:", item["name"], item["detail"])
sys.exit(0 if passed == len(checks) else 1)
