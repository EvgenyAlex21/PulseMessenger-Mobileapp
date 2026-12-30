#!/usr/bin/env python3
"""Static source-contract validator for Pulse Messenger 4.55.0.

This validator checks that key implementation contracts remain present. It does not
execute PostgreSQL, Deno, Android Gradle, Stripe, or external provider workflows.
"""
from __future__ import annotations
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
checks: list[dict[str, object]] = []

def check(name: str, ok: bool, detail: str = "") -> None:
    checks.append({"name": name, "status": "PASS" if ok else "FAIL", "detail": detail})

def read(rel: str) -> str:
    p = ROOT / rel
    return p.read_text(encoding="utf-8") if p.exists() else ""

def has(rel: str, *needles: str) -> bool:
    content = read(rel)
    return bool(content) and all(n in content for n in needles)

# Release identity and documentation.
gradle = read("app/build.gradle.kts")
check("versionName 4.55.0", 'versionName = "4.55.0"' in gradle)
check("versionCode 86", "versionCode = 86" in gradle)
for file in [
    "BUSINESS_COMMERCE_ANALYTICS_HISTORY_4.54.0.md",
    "ACCEPTANCE_4.55.0.md",
    "RELEASE_VALIDATION_4.55.0.md",
    "REMAINING_ROADMAP_4.55.0.md",
    "SCOPE_IMPLEMENTATION_4.55.0.md",
]:
    check(f"release documentation {file}", (ROOT / file).is_file())
check("README current release", "Pulse Messenger — Android 4.55.0" in read("README.md"))
check("changelog current release", "## 4.55.0 (versionCode 86)" in read("CHANGELOG.md"))

# Migration chain.
migrations = [
    "20261228110000_business_commerce_analytics_history_import.sql",
    "20261228120000_commerce_connect_and_analytics_depth.sql",
    "20261228130000_commerce_connect_and_analytics_depth.sql",
    "20261228140000_business_auto_reply_time_windows.sql",
    "20261228150000_commerce_connect_generation.sql",
    "20261228160000_commerce_subscription_management.sql",
    "20261228170000_history_import_job_leases.sql",
    "20261228180000_business_analytics_event_capture_and_locale_guard.sql",
    "20261228190000_channel_subscription_monetization.sql",
    "20261228200000_business_api_idempotency_and_assignment_queue.sql",
]
for migration in migrations:
    check(f"migration present {migration}", (ROOT / "backend/migrations" / migration).is_file())

# Business profile and workspace.
business_sql = "backend/migrations/20261228110000_business_commerce_analytics_history_import.sql"
business_ui = "app/src/main/java/com/pulse/messenger/BusinessSuiteScreen.kt"
business_migration_extra = "backend/migrations/20261228180000_business_analytics_event_capture_and_locale_guard.sql"
for needle, label in [
    ("business_profiles", "business profile table"),
    ("business_members", "business team roles"),
    ("business_hours", "seven-day opening hours"),
    ("business_products", "business catalogue"),
    ("business_quick_replies", "quick replies"),
    ("business_auto_replies", "auto replies"),
    ("business_labels", "customer labels"),
    ("business_assignments", "operator assignment"),
    ("business_templates", "business templates"),
    ("business_crm_connections", "CRM connections"),
    ("business_api_keys", "Business API credentials"),
    ("business_events", "business event ledger"),
]:
    check(label, needle in read(business_sql))
check("business suite profile entry", "Бизнес, платежи и импорт" in read("app/src/main/java/com/pulse/messenger/MainActivity.kt"))
check("business profile/timezone/currency UI", has(business_ui, "Часовой пояс IANA", "Валюта (EUR/USD/RUB/GBP)", "Публичный бизнес-профиль"))
check("business 7-day schedule UI", has(business_ui, "График работы", "Понедельник", "Сохранить график"))
check("business quick reply UI", "Быстрые ответы" in read(business_ui))
check("business auto reply UI", "Автоответы" in read(business_ui))
check("business labels UI", "Метки" in read(business_ui))
check("business operator assignment UI", "Оператор" in read(business_ui) and "Назначить" in read(business_ui))
check("business assignment queue visible in UI", has(business_ui, "Очередь обращений", "listBusinessAssignments", "onAssignmentsChanged"))
check("business API assignment queue gateway", has("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt", "data class BusinessAssignmentUi", "suspend fun listBusinessAssignments"))
check("public catalogue product views captured", has(business_ui, "recordPublicBusinessView", "item.businessId", "Подробнее") and has("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt", "business_id,title,description,product_type"))
check("business template approval model", has(business_sql, "pending_review", "approved", "rejected"))
check("business hours validates complete weekdays", has(business_migration_extra, "distinct_days <> 7", "business_hours_must_cover_all_weekdays"))
check("business currency guard", has(business_migration_extra, "business_product_currency_must_match_profile", "business_currency_change_requires_product_repricing"))
check("auto reply uses business-local window", has("backend/migrations/20261228140000_business_auto_reply_time_windows.sql", "timezone", "weekdays", "active_from", "active_until"))
check("auto reply trigger checks explicit linked chat", has(business_sql, "business_chat_links", "apply_business_auto_reply"))

# Business API and CRM edge endpoints.
api = "backend/supabase/functions/business-api/index.ts"
api_key = "backend/supabase/functions/business-api-key/index.ts"
crm = "backend/supabase/functions/business-crm-delivery/index.ts"
check("Business API hashes bearer token", has(api, "SHA-256", "key_hash", "business_api_keys"))
check("Business API rate limit", has(api, "consume_business_api_rate_limit", "rate_limit_exceeded"))
check("Business API enforces scopes", has(api, "business.read", "products.read", "messages.send", "analytics.read"))
check("Business API requires idempotency key", has(api, "Idempotency-Key", "valid_idempotency_key_required", "send_business_api_message"))
check("Business API idempotency persisted atomically", has("backend/migrations/20261228200000_business_api_idempotency_and_assignment_queue.sql", "business_api_idempotency", "request_hash", "p_required_scope", "saved_response", "on conflict", "send_business_api_message"))
check("Business API rejects idempotency payload mismatch", has("backend/migrations/20261228200000_business_api_idempotency_and_assignment_queue.sql", "business_api_idempotency_conflict"))
check("Business API final send authorization is transaction-owned", has(api, "send_business_api_message", "TOCTOU gap") and has("backend/migrations/20261228200000_business_api_idempotency_and_assignment_queue.sql", "send_business_api_message"))
check("Business API validates action-specific scope in database", has("backend/migrations/20261228200000_business_api_idempotency_and_assignment_queue.sql", "messages.send","templates.send","p_required_scope is null"))
check("Business API maps idempotency conflict to HTTP 409", has(api, "idempotency_key_reused_with_different_request", "request_in_progress_retry_same_key", "}, 409)"))
business_send_sql = "backend/migrations/20261228200000_business_api_idempotency_and_assignment_queue.sql"
check("Business API requires linked customer chat", has(business_send_sql, "business_chat_links", "business_chat_not_linked", "linked_customer_is_no_longer_chat_member"))
check("Business API blocks backup archive", has(business_send_sql, "is_backup_archive", "archive_chat_is_read_only"))
check("Business API blocks unsupported E2E path", has(business_send_sql, "pulse_e2e_conversations", "e2e_chat_requires_supported_encrypted_client"))
check("Business API requires operator in chat", has(business_send_sql, "business_members", "chat_members", "no_business_operator_in_chat"))
check("Business API key issuance one-time", has(api_key, "key_hash", "The raw token is shown once", "allowedScopes"))
check("CRM delivery uses hostname allowlist", has(crm, "BUSINESS_CRM_ALLOWED_HOSTS", "hostname", "https:"))
check("CRM delivery signs requests", has(crm, "HMAC", "X-Pulse-Signature", "Idempotency-Key"))
check("CRM worker uses atomic delivery leases", has(business_sql, "claim_business_crm_delivery_jobs", "for update skip locked"))

# Commerce, payments, Stripe Connect and subscriptions.
commerce_sql = read(business_sql)
connect_sql = read("backend/migrations/20261228120000_commerce_connect_and_analytics_depth.sql")
channel_sql = read("backend/migrations/20261228190000_channel_subscription_monetization.sql")
checkout = "backend/supabase/functions/commerce-checkout/index.ts"
webhook = "backend/supabase/functions/commerce-webhook/index.ts"
connect_onboarding = "backend/supabase/functions/commerce-connect-onboarding/index.ts"
connect_webhook = "backend/supabase/functions/commerce-connect-webhook/index.ts"
subscription_manage = "backend/supabase/functions/commerce-subscription-manage/index.ts"
check("commerce payment ledger", all(x in commerce_sql for x in ("commerce_payments", "commerce_webhook_events")))
check("commerce supports subscriptions and tips", all(x in commerce_sql for x in ("'purchase','tip','subscription'", "creator_monetization")))
check("commerce server-owned payment writes", all(x in commerce_sql for x in ("Payment state is written exclusively", "revoke insert,update,delete")))
check("Stripe Checkout server pricing", has(checkout, "business_products", "amount_minor", "price_data"))
check("Stripe Connect recipient readiness guard", has(checkout, "charges_enabled", "payouts_enabled", "details_submitted"))
check("Stripe Connect onboarding endpoint", has(connect_onboarding, "accountLinks.create", "express"))
check("Stripe Connect webhook signature validation", has(connect_webhook, "constructEventAsync", "account.updated"))
check("Stripe Checkout platform fee configuration", has(checkout, "COMMERCE_PLATFORM_FEE_BPS", "application_fee_amount"))
check("Stripe checkout uses connected destination", has(checkout, "transfer_data", "connected.stripe_account_id"))
check("Stripe webhook durable idempotency", has(webhook, "commerce_webhook_events", "provider_event_id", "duplicate"))
check("Stripe async payment events", has(webhook, "checkout.session.async_payment_succeeded", "checkout.session.async_payment_failed"))
check("Stripe subscription cancellation/resume", has(subscription_manage, 'new Set(["cancel", "resume"])', "cancel_at_period_end"))
check("creator subscriptions and monetization", all(x in connect_sql for x in ("creator_subscription_tiers", "get_creator_analytics", "paid_subscribers")))
check("paid channel tier schema", all(x in channel_sql for x in ("channel_subscription_tiers", "subscription_required")))
check("paid channel subscriptions included in commerce", all(x in channel_sql for x in ("channel_subscription", "channel_tier_id")))
check("paid channel server-side membership guard", all(x in channel_sql for x in ("guard_paid_channel_membership", "has_active_channel_subscription", "channel_subscription_required")))
check("paid channel subscription membership lifecycle", all(x in channel_sql for x in ("sync_paid_channel_subscription_membership", "paid_subscription")))
check("private channel invite resolves paywall", all(x in channel_sql for x in ("resolve_channel_invite", "subscription_required")))
check("paid channel channel messages still require membership", has("backend/migrations/20261227200000_linked_devices_bots_miniapps_communities_live_location.sql", "list_channel_messages", "pulse_channel_members"))
check("Android channel subscription UI", has("app/src/main/java/com/pulse/messenger/MainActivity.kt", "Платные подписки на канал", "loadChannelSubscriptionTiers", "Оформить подписку"))
check("Android subscription management UI", "commerce-subscription-manage" in read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt"))

# Analytics.
analytics_sql = read("backend/migrations/20261228120000_commerce_connect_and_analytics_depth.sql")
check("business analytics RPC and access check", all(x in commerce_sql for x in ("get_business_analytics", "is_business_member(p_business_id,'analyst')")))
check("business revenue reports currency", has(business_migration_extra, "currency_value", "e.currency = currency_value", "get_business_analytics"))
check("channel analytics reach and retention", all(x in analytics_sql for x in ("get_channel_analytics_detailed", "unique_reach", "retention_7d", "join_sources")))
check("creator analytics followers and tips", all(x in analytics_sql for x in ("get_creator_analytics", "follower_sources", "tip_revenue_minor")))
check("creator tip analytics respects selected period", has("backend/migrations/20261228120000_commerce_connect_and_analytics_depth.sql", "p.created_at >= now() - make_interval(days => greatest(1,least(coalesce(p_days,30),365)))"))
check("community analytics RPC", all(x in analytics_sql for x in ("get_community_analytics", "community_analytics_forbidden")))
check("legacy attribution is explicit", all(x in analytics_sql for x in ("default 'legacy'", "join_source")))
check("daily analytics trends", all(x in analytics_sql for x in ("generate_series", "daily_followers")))
check("channel analytics UI CSV export", has("app/src/main/java/com/pulse/messenger/MainActivity.kt", "Экспорт CSV", "joinSources", "retention7d"))
check("business analytics UI CSV export", "Экспортировать CSV" in read(business_ui))

# History import.
parser = "app/src/main/java/com/pulse/messenger/data/HistoryImportParser.kt"
parser_tests = "app/src/test/java/com/pulse/messenger/data/HistoryImportParserTest.kt"
import_fn = "backend/supabase/functions/history-import/index.ts"
import_ui = business_ui
check("Telegram Desktop JSON parser", has(parser, "parseTelegram", "Telegram"))
check("WhatsApp text parser", has(parser, "parseWhatsAppText", "parseWhatsAppDate"))
check("VK JSON parser with profile/group sidecars", has(parser, "profiles", "groups", "VK"))
check("history parser tests cover provider formats", has(parser_tests, "telegram", "whatsapp", "vk"))
check("import upload has bounded request sizes", has(import_fn, "MAX_BODY_BYTES", "MAX_CHATS", "MAX_MESSAGES"))
check("import media limits", has(import_fn, "MAX_MEDIA_ITEMS", "MAX_MEDIA_BYTES", "MAX_TOTAL_MEDIA_BYTES"))
check("import media MIME allowlist", has(import_fn, "SAFE_MEDIA_TYPES", "image/jpeg", "audio/mpeg"))
check("import requires MFA when enrolled", has(import_fn, "requireAal2WhenEnrolled", "mfa.allowed"))
check("import lease claim/refresh", has(import_fn, "claim_history_import_job", "refresh_history_import_job_lease"))
check("import per-chat message identity", has(import_fn, "source_chat_id", "source_message_id", "reply_to_source_id"))
check("import staged media composite identity", has(import_fn, "source_chat_id}::${message.source_id", "message_source_id", "expectedMediaKeys"))
check("import maps reply IDs to new UUIDs", has(import_fn, "newIds.get(msg.reply_to_source_id", "reply_to:"))
check("import preserves historical reactions", has(import_fn, "archived_reactions", "reactions"))
check("import creates read-only archive chat", has(import_fn, "is_backup_archive: true", "archived_member_labels"))
check("read-only import chat writes blocked at DB", has("backend/migrations/20261227130000_offline_backup_viewonce_v2.sql", "block_writes_to_backup_archives", "backup_archive_read_only"))
check("import preview and read-only description in UI", has(import_ui, "Предпросмотр импорта", "read-only", "archive"))
check("media import path is exact in Android", "private fun findImportedMedia(files: Map<String,File>, path:String):File? = files[path]" in read(import_ui))

# AAL2, secrets and deployment boundaries.
check("sensitive business and payment functions require AAL2", has(checkout, "requireAal2WhenEnrolled", "mfa.allowed") and has(connect_onboarding, "requireAal2WhenEnrolled", "mfa.allowed"))
check("project does not embed Stripe secrets", not re.search(r"sk_live_[A-Za-z0-9]{12,}|whsec_[A-Za-z0-9]{12,}", "\n".join(p.read_text(errors="ignore") for p in ROOT.rglob("*") if p.is_file() and p.suffix in {".kt", ".kts", ".ts", ".sql", ".md", ".json"})))
check("release docs state runtime boundaries", has("ACCEPTANCE_4.55.0.md", "Full Android Gradle build", "PostgreSQL migrations", "Deno typecheck/integration tests"))

# 4.55 media upload hardening.
media = "app/src/main/java/com/pulse/messenger/media/MediaPreparation.kt"
main_ui = "app/src/main/java/com/pulse/messenger/MainActivity.kt"
check("media MIME fallback and broad type mapping", has(media, "resolveMimeType", "application/octet-stream", "video/quicktime", "audio/flac", "application/pdf"))
check("bounded URI stream reading", has(media, "readUriBytesBounded", "MAX_ATTACHMENT_BYTES", "total > maxBytes"))
check("single attachment and album size limits", has(main_ui, "MediaPreparation.MAX_ATTACHMENT_BYTES", "Суммарный размер альбома превышает лимит 30 МБ"))

# Forum topic preferences, unread markers and pagination.
forum_sql = "backend/migrations/20261228211000_group_forum_preferences_and_read_state.sql"
forum_ui = "app/src/main/java/com/pulse/messenger/GroupTopicsScreen.kt"
gateway = "app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt"
check("topic personal settings schema", has(forum_sql, "group_topic_preferences", "notification_mode", "is_pinned", "last_read_at"))
check("topic preferences RPCs", has(forum_sql, "set_group_topic_preferences", "mark_group_topic_read", "update_group_topic"))
check("topic unread count and pin ordering", has(forum_sql, "unread_count", "coalesce(pref.is_pinned,false) desc"))
check("forum topic UI preferences and unread", has(forum_ui, "Только упоминания", "Уведомления выкл.", "непрочитано", "Закрепить"))
check("forum older message pagination", has(forum_ui, "Загрузить предыдущие сообщения", "loadOlderMessages") and has(gateway, "beforeCreatedAt", "created_at=lt."))
check("closed topic composer follows server policy", has(forum_ui, "if (topic.isClosed)", "if (!topic.isClosed)"))
check("topic push preferences enforced", has("backend/supabase/functions/send-push/index.ts", "group_topic_preferences", "notification_mode", "mentions"))

# Group moderation review notes.
moderation_sql = "backend/migrations/20261228212000_group_report_review_notes.sql"
moderation_ui = "app/src/main/java/com/pulse/messenger/GroupModerationPanel.kt"
check("group report review note stored and audited", has(moderation_sql, "review_note", "p_review_note", "group_admin_actions"))
check("moderator note UI and gateway", has(moderation_ui, "Комментарий к решению", "reviewNote") and has(gateway, "p_review_note"))
check("closed reports no longer expose review actions", has(moderation_ui, "report.status == \"open\" || report.status == \"reviewing\""))

# Permission-scoped full-text search and private attachment OCR.
search_sql = "backend/migrations/20261228210000_global_search_full_text_indexes.sql"
check("global full text search uses websearch tsquery", has(search_sql, "websearch_to_tsquery('simple'", "to_tsvector('simple'"))
check("GIN full text indexes for major search entities", has(search_sql, "messages_body_fts_search_idx", "social_posts_body_fts_search_idx", "profiles_name_fts_search_idx", "message_attachments_file_fts_search_idx"))
check("OCR search remains private and membership-scoped", has(search_sql, "message_attachment_search_index", "idx.user_id = auth.uid()", "mine.user_id = auth.uid()"))
check("search retains trigram and authorization behavior", has(search_sql, "gin_trgm_ops", "join public.chat_members mine", "auth.uid() is not null"))
check("release scope states outstanding architecture limits", has("SCOPE_IMPLEMENTATION_4.55.0.md", "Production MLS", "миллионов", "enterprise", "30 MiB"))

# Manifest XML.
manifest = ROOT / "app/src/main/AndroidManifest.xml"
try:
    ET.parse(manifest)
    check("AndroidManifest parses", True)
except Exception as exc:
    check("AndroidManifest parses", False, str(exc))

passed = sum(c["status"] == "PASS" for c in checks)
failed = len(checks) - passed
result = {
    "version": "4.55.0",
    "version_code": 86,
    "check_count": len(checks),
    "passed": passed,
    "failed": failed,
    "checks": checks,
    "scope_note": "Static source-contract checks only. They do not execute Android, PostgreSQL, Deno, Stripe or third-party imports.",
}
(ROOT / "STATIC_VALIDATION_4.55.0.json").write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
print(f"Pulse Messenger 4.55.0 static validation: {passed}/{len(checks)} PASS, {failed} FAIL")
for item in checks:
    if item["status"] == "FAIL":
        print(f"FAIL: {item['name']} {item.get('detail','')}")
sys.exit(1 if failed else 0)
