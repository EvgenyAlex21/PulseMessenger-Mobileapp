#!/usr/bin/env python3
"""Static source-scope validator for Pulse Messenger 4.56.0 (not E2E/production tests)."""
from __future__ import annotations
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
checks: list[dict[str, object]] = []

def read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8", errors="replace")

def check(name: str, ok: bool) -> None:
    checks.append({"name": name, "status": "PASS" if ok else "FAIL"})

build = read("app/build.gradle.kts")
auth = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
auth_ui = read("app/src/main/java/com/pulse/messenger/cloud/AuthScreen.kt")
redirect = read("app/src/main/java/com/pulse/messenger/cloud/AuthRedirectPolicy.kt")
pkce = read("app/src/main/java/com/pulse/messenger/cloud/OAuthPkceStore.kt")
session = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseSession.kt")
token_policy = read("app/src/main/java/com/pulse/messenger/cloud/AuthSessionTokenPolicy.kt")
models = read("app/src/main/java/com/pulse/messenger/data/MessengerModels.kt")
cache = read("app/src/main/java/com/pulse/messenger/data/EncryptedConversationCache.kt")
outbox = read("app/src/main/java/com/pulse/messenger/data/PendingMessageOutbox.kt")
outbox_worker = read("app/src/main/java/com/pulse/messenger/data/OutboxSyncWorker.kt")
cache_worker = read("app/src/main/java/com/pulse/messenger/data/ConversationCacheSyncWorker.kt")
push_worker = read("backend/supabase/functions/send-push/index.ts")
media_cache = read("app/src/main/java/com/pulse/messenger/media/MediaCacheManager.kt")
main = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
migration = read("backend/migrations/20261228220000_auth_e2e_inbox_preview_and_safe_offline.sql")
activation = read("backend/migrations/20261227180000_device_proof_and_e2e_activation_gate.sql")
mls = read("native/mls-core/src/lib.rs")

check("versionName 4.56.0 / versionCode 87", 'versionName = "4.56.0"' in build and "versionCode = 87" in build)
check("phone login and registration are separate", "createUser = isPhoneSignUp" in auth_ui and 'put("create_user", createUser)' in auth)
check("Auth callback allowlist has exact URI policy", "pulse" in redirect and "com.pulse.messenger" in redirect and "uri.query == null" in redirect and "uri.fragment == null" in redirect and "isAllowedCallback" in redirect)
check("Auth callback only accepts unique, known Supabase parameters", "allowedKeys" in redirect and "keys.distinct().size == keys.size" in redirect and "redirect_to" not in redirect)
check("OAuth PKCE verifier has five-minute TTL and one-time consume", "MAX_AGE_MILLIS = 5 * 60 * 1000L" in pkce and 'remove("pending")' in pkce and "AES/GCM/NoPadding" in pkce)
check("Auth session validates JWT subject and expiry", "AuthSessionTokenPolicy.isConsistent" in auth and "identityMatches" in session and "AuthSessionTokenPolicy.effectiveExpiry" in session)
check("secure session envelope uses versioned AES-GCM AAD", '"v2:"' in session and "updateAAD(SESSION_AAD)" in session)
check("MFA verification requires AAL2", "MfaAssurancePolicy.isAal2" in auth)
check("cached inbox cold start marks security state unverified", "isSecurityStateVerified = false" in cache and "Подключитесь к сети для проверки безопасности" in cache)
check("chat UI blocks unverified or E2E-protected content", "chat.isE2EProtected || !chat.isSecurityStateVerified" in main)
check("Realtime and selected-history refresh verify E2E before rendering", "refreshCloudChatSafely(active, chatId, markRead = true)" in main and "Realtime event payloads are not rendered directly" in main and "isSecurityStateVerified = false" in main)
check("push worker suppresses E2E message previews and fails closed on state lookup errors", "pulse_e2e_conversations" in push_worker and "if (e2eLookupError) throw e2eLookupError" in push_worker and 'suppressed: "e2e_active"' in push_worker)
check("unverified inbox hides message previews and history", "messages = emptyList()" in cache and "unread = 0" in cache)
check("outbox encryption AAD is account and purpose bound", '"pulse-outbox-v2|$userId|$purpose"' in outbox)
check("attachment encryption AAD is account and message bound", '"pulse-outbox-attachment-v2|$userId|$clientMessageId"' in outbox and "ATTACHMENT_MAGIC" in outbox)
check("legacy outbox envelope read migration exists", "val isV2 = parts.size == 3 && parts[0] == \"v2\"" in outbox and "if (decrypted.second) write(userId, parsed)" in outbox)
check("outbox worker refuses automatic plaintext downgrade", "never silently downgraded" in outbox_worker and "if (originalItem.lastError?.startsWith(\"E2E_BLOCKED:\") == true) continue" in outbox_worker)
check("user consent UI exists for explicit plaintext send", "Подтвердить отправку без E2E" in main and "releaseE2EBlock" in main and "releaseMutationE2EBlock" in main)
check("plaintext downgrade requires verified server state at display and confirmation", "e2eStateVerified && item.chatId !in e2eProtectedChatIds" in main and "currentChats.any { it.id == selectedChatId && it.isE2EProtected }" in main and "Отправка не разрешена" in main)
check("outbox checks server E2E state before any send", "api.loadChats(session)" in outbox_worker and "protectedChatIds" in outbox_worker)
check("E2E cache purge is chat/media scoped", "protectedChats.forEach { cache.clearChat(session.userId, it.id) }" in cache_worker and "clearStoragePaths(protectedPaths)" in cache_worker)
check("media cache purges selected storage paths", "fun clearStoragePaths(storagePaths: Set<String>)" in media_cache and "private fun encryptedFile(storagePath: String)" in media_cache)
check("history cursor has created_at plus message ID", "MessageHistoryCursor" in cache_worker and "messageId = oldest.serverId" in cache_worker)
check("inbox preview RPC filters E2E", "pulse_chat_inbox_previews" in migration and "protected.state = 'active'" in migration)
check("global search wrappers filter E2E message hits", "search_pulse_unfiltered_internal" in migration and "search_pulse_advanced_unfiltered_internal" in migration and "result_type not in ('message', 'message_attachment')" in migration)
check("View-once server RPCs reject active E2E", "claim_view_once_message" in migration and "complete_view_once_message" in migration and "E2E view-once content" in migration)
check("live location server read/write paths reject active E2E", "reject_plaintext_live_location_in_e2e" in migration and "E2E live location requires" in migration)
check("PostgreSQL restrictive RLS blocks plaintext messages in active E2E chats", "messages_no_plaintext_in_active_e2e" in migration and "pulse_can_access_plaintext_chat(chat_id)" in migration and "as restrictive for all to authenticated" in migration)
check("PostgreSQL restrictive RLS protects attachments, reactions, receipts and locations", all(name in migration for name in ["attachments_no_plaintext_in_active_e2e", "reactions_no_plaintext_in_active_e2e", "receipts_no_plaintext_in_active_e2e", "locations_no_plaintext_in_active_e2e"]))
check("MLS envelope rows are schema-valid without plaintext body", "messages_crypto_envelope_consistency" in migration and "crypto_protocol='MLS'" in migration and "ciphertext is not null" in migration)
check("SECURITY DEFINER bypasses cannot write plaintext auxiliary metadata into active E2E chats", "reject_plaintext_child_data_in_e2e" in migration and "message_attachments_e2e_metadata_guard" in migration and "message_reactions_e2e_metadata_guard" in migration and "pinned_messages_e2e_metadata_guard" in migration)
check("Dedicated private MLS media bucket only allows active member paths", "pulse-mls-media" in migration and "pulse_mls_media_path_is_active_member" in migration)
check("OCR/transcription index is hidden for active E2E attachments", "attachment_search_no_plaintext_in_active_e2e" in migration and "pulse_attachment_allows_plaintext(attachment_id)" in migration)
check("Supabase Storage denies new plaintext reads/uploads for active E2E media", "pulse_media_no_plaintext_e2e_read" in migration and "pulse_media_no_plaintext_e2e_insert" in migration and "pulse_media_path_allows_plaintext" in migration)
check("MLS activation gate remains fail-closed", "pulse_mls_release_attestations" in activation and "approved" in activation)
check("native MLS crate clearly labels in-memory experimental provider", "no Android-facing message API yet" in mls and "in-memory storage" in mls)
check("new Android outbox E2E tests exist", (ROOT / "app/src/androidTest/java/com/pulse/messenger/data/PendingMessageOutboxTest.kt").exists())
check("scope document declares production E2E not ready", "производственную E2E" in read("E2E_READINESS_4.56.0.md").lower() or "Production E2E status: NOT READY" in read("E2E_READINESS_4.56.0.md"))
check("acceptance and release docs distinguish source from production", "production" in read("ACCEPTANCE_4.56.0.md").lower() and "Not executed" in read("RELEASE_VALIDATION_4.56.0.md"))
check("README and changelog identify release 4.56.0", read("README.md").startswith("# Pulse Messenger — Android 4.56.0") and read("CHANGELOG.md").startswith("## 4.56.0"))

passed = sum(c["status"] == "PASS" for c in checks)
failed = len(checks) - passed
result = {
    "version": "4.56.0",
    "versionCode": 87,
    "validationType": "static source checks only",
    "passed": passed,
    "failed": failed,
    "total": len(checks),
    "checks": checks,
    "limitations": [
        "No full Gradle build or Android instrumentation execution",
        "No Cargo/native Android build or MLS interoperability execution",
        "No live Supabase migration/RLS/PostgreSQL test",
        "No live SMTP/SMS/OAuth/WebAuthn/MFA provider acceptance",
        "No independent security or cryptographic audit",
        "Production MLS E2E remains not ready"
    ]
}
(ROOT / "STATIC_VALIDATION_4.56.0.json").write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
print(f"{passed}/{len(checks)} static checks PASS; {failed} FAIL")
for c in checks:
    if c["status"] == "FAIL":
        print("FAIL:", c["name"])
raise SystemExit(1 if failed else 0)
