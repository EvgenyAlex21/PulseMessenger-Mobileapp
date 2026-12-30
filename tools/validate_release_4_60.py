#!/usr/bin/env python3
"""Static source/contract validation for Pulse Messenger 4.60.0.

This deliberately does not pretend to run Android, PostgreSQL, Deno, Stripe or device tests.
"""
from __future__ import annotations

import json
import re
import sys
import zipfile
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
checks: list[dict[str, object]] = []

def check(name: str, ok: bool, detail: str = "") -> None:
    checks.append({"name": name, "status": "PASS" if ok else "FAIL", "detail": detail})

def read(rel: str) -> str:
    p = ROOT / rel
    return p.read_text(encoding="utf-8") if p.exists() else ""

# Release metadata and release docs.
gradle = read("app/build.gradle.kts")
check("versionCode_91", "versionCode = 91" in gradle)
check("versionName_4_60_0", 'versionName = "4.60.0"' in gradle)
for rel in ["README.md", "CHANGELOG.md", "SCOPE_IMPLEMENTATION_4.60.0.md", "ACCEPTANCE_4.60.0.md", "RELEASE_VALIDATION_4.60.0.md", "REMAINING_ROADMAP_4.60.0.md", "DEPLOY_4.60.0.md"]:
    check(f"release_doc_{rel}", (ROOT / rel).is_file())

# App lock and hidden-chat vault.
hidden = read("app/src/main/java/com/pulse/messenger/security/HiddenChatVaultStore.kt")
lock_ui = read("app/src/main/java/com/pulse/messenger/security/AppLockScreens.kt")
app_lock = read("app/src/main/java/com/pulse/messenger/security/AppLockStore.kt")
cache = read("app/src/main/java/com/pulse/messenger/data/EncryptedConversationCache.kt")
main_activity = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
for token, label in [
    ("PBKDF2WithHmacSHA256", "hidden_chat_pbkdf2"),
    ("310_000", "hidden_chat_pbkdf2_iterations"),
    ("KEY_ALIAS_PREFIX", "hidden_chat_per_chat_keystore_alias"),
    ("AES/GCM/NoPadding", "hidden_chat_aes_gcm"),
    ("updateAAD(aad(userId, chatId))", "hidden_chat_account_chat_aad"),
    ("LEGACY_MASTER_ALIAS", "hidden_chat_legacy_key_migration"),
    ("validateConfig", "hidden_chat_config_validation"),
    ("locked_until", "hidden_chat_lockout_state"),
    ("biometric", "hidden_chat_biometric_preference"),
    ("status.corrupt", "hidden_chat_corrupt_fail_closed_ui"),
    ("AppLockStore.verifyPin", "hidden_chat_recovery_requires_global_pin"),
]:
    check(label, token in hidden or token in lock_ui)
check("per_chat_cache_key_alias", "keyAliasFor(fileKey)" in cache)
check("per_chat_cache_aad", "private fun aad(userId: String, scope: String)" in cache and "write(messageFileKey(userId, chatId), aad(userId, chatId)" in cache)
check("cache_corruption_write_guard", "check(!isCorrupt(userId, messageFileKey(userId, chatId)))" in cache)
check("hidden_chat_biometric_android_api", "setAllowedAuthenticators" in lock_ui and "BIOMETRIC_STRONG" in lock_ui)
check("app_lock_config_validates_fields", "config.failedAttempts in 0..32" in app_lock and "salt.size == 16 && hash.size == 32" in app_lock)
check("app_lock_atomic_keystore_file", "AtomicFile(configFile(context))" in app_lock and "atomic.finishWrite(stream)" in app_lock)
check("app_lock_success_requires_persisted_reset", "if (valid) return write(context, current.copy(failedAttempts = 0" in app_lock)
check("hidden_chat_success_requires_persisted_reset", "if (valid) {\n            // Fail closed" in hidden)
check("hidden_chat_relocks_on_every_background", "Hidden chats always relock on background" in main_activity and "unlockedHiddenChatIds = emptySet()" in main_activity)

# Social feed and creator analytics.
social_migration = read("backend/migrations/20261228280000_account_privacy_commerce_business_analytics.sql")
social_screen = read("app/src/main/java/com/pulse/messenger/SocialFeedScreen.kt")
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
for token, label in [
    ("social_feed_feedback", "social_feedback_table"),
    ("not_interested", "social_feedback_not_interested"),
    ("hide_author", "social_feedback_hide_author"),
    ("set_social_feed_feedback", "social_feedback_rpc"),
    ("create or replace function public.list_social_feed_v2", "social_feed_v2"),
    ("p_sort='recommended'", "social_recommended_sort"),
    ("get_my_social_analytics_period", "creator_period_analytics_rpc"),
    ("generate_series(0,days_value-1)", "creator_daily_series"),
    ("top_posts", "creator_top_posts"),
    ("clip_completion_rate", "creator_clip_completion"),
]:
    check(label, token in social_migration)
check("creator_analytics_period_selector", "analyticsPeriodDays" in social_screen and "FilterChip" in social_screen)
check("creator_analytics_rpc_gateway", "loadMySocialAnalytics" in gateway and "get_my_social_analytics_period" in gateway)
check("hidden_chat_global_search_fail_closed", "глобальный поиск временно закрыт" in gateway)
check("hidden_chat_search_filters_parent_and_direct_chat", "parentId in hiddenChats" in gateway and "resultType == \"chat\" && resultId in hiddenChats" in gateway)
check("hidden_search_paginates_all_settings", "hiddenOffset += 500" in gateway and "hiddenRows.length() < 500" in gateway)

# Business routing, CRM and SLA.
business_screen = read("app/src/main/java/com/pulse/messenger/BusinessSuiteScreen.kt")
crm_fn = read("backend/supabase/functions/business-crm-delivery/index.ts")
for token, label in [
    ("business_operator_profiles", "business_operator_profiles_table"),
    ("set_business_operator_profile", "business_operator_profile_rpc"),
    ("auto_assign_business_conversation", "business_auto_assignment_rpc"),
    ("skip locked", "business_auto_assignment_concurrency_guard"),
    ("business_sla_policies", "business_sla_policy_table"),
    ("apply_business_assignment_sla", "business_sla_assignment_trigger"),
    ("record_business_first_response", "business_sla_first_response_trigger"),
    ("save_business_sla_policy", "business_sla_save_rpc"),
    ("get_business_sla_summary", "business_sla_summary_rpc"),
    ("target_connection_id", "crm_test_event_connection_scoped"),
    ("sent_at", "crm_delivery_sent_timestamp"),
    ("retry_business_crm_failed_jobs", "crm_bounded_retry_rpc"),
]:
    check(label, token.lower() in social_migration.lower())
check("sla_policy_updates_open_assignments", "Apply policy changes to currently open assignments" in social_migration and "a.created_at + make_interval" in social_migration)
check("business_sla_ui", "SLA и сроки обработки обращений" in business_screen and "saveBusinessSlaPolicy" in gateway)
check("business_auto_assignment_ui", "autoAssignBusinessConversation" in business_screen)
check("crm_health_ui", "loadBusinessCrmHealth" in business_screen and "get_business_crm_health" in social_migration)
check("crm_test_event_ui", "recordBusinessCrmTestEvent" in business_screen and "record_business_crm_test_event" in social_migration)
check("crm_retry_ui", "retryBusinessCrmFailedJobs" in business_screen)
check("crm_transient_retry_logic", "providerStatus === 408" in crm_fn and "providerStatus === 429" in crm_fn and "providerStatus >= 500" in crm_fn)
check("crm_permanent_4xx_terminal", "const retry = attempts < 10 && retryableStatus" in crm_fn and "status: retry ? " in crm_fn)

# Commerce, refunds, disputes and payouts.
refund_fn = read("backend/supabase/functions/commerce-refund-request/index.ts")
webhook = read("backend/supabase/functions/commerce-webhook/index.ts")
connect_webhook = read("backend/supabase/functions/commerce-connect-webhook/index.ts")
for token, label in [
    ("commerce_refunds", "commerce_refunds_table"),
    ("commerce_disputes", "commerce_disputes_table"),
    ("commerce_payout_events", "commerce_payout_events_table"),
    ("get_business_conversion_funnel", "business_conversion_funnel_rpc"),
    ("get_business_commerce_reconciliation", "business_commerce_reconciliation_rpc"),
    ("refunded_minor", "payment_refunded_minor_column"),
]:
    check(label, token in social_migration)
check("refund_edge_function_exists", bool(refund_fn))
check("refund_auth_user_check", "auth.getUser()" in refund_fn)
check("refund_aal2_gate", "requireAal2WhenEnrolled" in refund_fn)
check("refund_remaining_balance", "refundAmount = Number(payment.amount_minor) - alreadyRefunded" in refund_fn)
check("refund_stripe_idempotency", "idempotencyKey: `pulse-refund-${refundId}`" in refund_fn)
check("refund_stripe_payment_intent_only", "provider_payment_id.startsWith(\"pi_\")" in refund_fn)
check("refund_webhook_signature_verification", "constructEventAsync" in webhook)
check("refund_terminal_state_guard", "currentTerminal" in webhook and '["succeeded", "failed", "cancelled"]' in webhook)
check("dispute_webhook_reconciliation", "charge.dispute." in webhook and "commerce_disputes" in webhook)
check("connect_webhook_signature_verification", "constructEventAsync" in connect_webhook)
check("connect_payout_transfer_events", "payout_events" in connect_webhook and "transfer." in connect_webhook)
check("commerce_service_role_only_tables", "revoke all on public.commerce_refunds,public.commerce_disputes,public.commerce_payout_events" in social_migration and "grant all on public.commerce_refunds" in social_migration)
check("commerce_analytics_ui_refunds", "requestCommerceRefund" in business_screen and "Возвраты" in business_screen)
check("commerce_analytics_ui_payouts", "payoutRecent" in business_screen and "Последние события выплат" in business_screen)

# History import parser, UI and server validation.
parser = read("app/src/main/java/com/pulse/messenger/data/HistoryImportParser.kt")
parser_tests = read("app/src/test/java/com/pulse/messenger/data/HistoryImportParserTest.kt")
server_import = read("backend/supabase/functions/history-import/index.ts")
for token, label in [
    ("enum class WhatsAppDateOrder", "import_whatsapp_date_order_enum"),
    ("DAY_MONTH", "import_day_month_option"),
    ("MONTH_DAY", "import_month_day_option"),
    ("ParsePosition", "import_strict_full_timestamp_parse"),
    ("12/24-hour", "import_twelve_hour_documentation"),
    ("yyyy-MM-dd", "import_iso_date_pattern_support"),
    ("не подставлять вымышленную дату", "import_missing_timestamp_fail_closed"),
    ("findNestedMediaPath", "import_nested_vk_media"),
    ("date_unixtime", "import_unix_timestamp"),
]:
    check(label, token.lower() in parser.lower())
check("import_ui_date_order_selector", "WhatsAppDateOrder.DAY_MONTH" in business_screen and "WhatsAppDateOrder.MONTH_DAY" in business_screen)
check("import_preview_shows_warnings", "archive.warnings.forEach" in business_screen)
check("hidden_inbox_filter_regression_test", "hiddenChatsNeverAppearInNormalInboxFiltersOrTextSearch" in read("app/src/test/java/com/pulse/messenger/data/ChatOrganizationTest.kt"))
check("import_tests_telegram", "parsesTelegramDesktopExport" in parser_tests)
check("import_tests_vk_sidecar", "parsesVkProfileSidecarAttachments" in parser_tests)
check("import_tests_whatsapp_us_ios", "parsesWhatsAppUsMonthFirstAndIosBracketedTimestamps" in parser_tests)
check("import_tests_ambiguous_dates", "WarnsForAmbiguousLocale" in parser_tests)
check("import_tests_seconds_ampm", "TwelveHourClockWithSeconds" in parser_tests)
check("import_tests_reject_missing_timestamp", "rejectsMessagesWithoutTimestamps" in parser_tests)
check("import_server_missing_timestamp_rejected", "!createdAt" in server_import and "function safeTimestamp" in server_import)
check("import_server_no_date_fallback", "new Date().toISOString()" not in server_import[server_import.find("function safeTimestamp"):server_import.find("function validateChats")])

# Schema/migration and project structure.
migration_path = ROOT / "backend/migrations/20261228280000_account_privacy_commerce_business_analytics.sql"
sql = migration_path.read_text(encoding="utf-8") if migration_path.exists() else ""
check("migration_4_60_exists", migration_path.is_file())
check("migration_begin_commit", bool(re.search(r"(?im)^begin;\s*$", sql)) and sql.strip().lower().endswith("commit;"))
check("migration_plpgsql_dollar_quote_pairs", sql.count("$$") % 2 == 0, f"dollar_quotes={sql.count('$$')}")
check("migration_functions_revoke_public", "revoke all on function public.set_social_feed_feedback" in sql and "revoke all on function public.save_business_sla_policy" in sql)
check("migration_rls_enabled_social_feedback", "alter table public.social_feed_feedback enable row level security" in sql)
check("migration_rls_enabled_commerce", all(x in sql for x in ["alter table public.commerce_refunds enable row level security", "alter table public.commerce_disputes enable row level security", "alter table public.commerce_payout_events enable row level security"]))
check("manifest_xml_parses", False)
try:
    ET.parse(ROOT / "app/src/main/AndroidManifest.xml")
    checks[-1]["status"] = "PASS"
except Exception as exc:
    checks[-1]["detail"] = str(exc)

# Test files and docs.
for rel in ["app/src/test/java/com/pulse/messenger/data/HistoryImportParserTest.kt", "backend/supabase/functions/commerce-refund-request/index.ts", "backend/supabase/functions/commerce-webhook/index.ts", "backend/supabase/functions/commerce-connect-webhook/index.ts"]:
    check(f"expected_source_{rel}", (ROOT / rel).is_file())

# Create report.
passed = sum(1 for row in checks if row["status"] == "PASS")
failed = len(checks) - passed
report = {
    "version": "4.60.0",
    "version_code": 91,
    "validation_type": "static_source_contract_checks",
    "checks_total": len(checks),
    "checks_passed": passed,
    "checks_failed": failed,
    "production_acceptance": "NOT_RUN",
    "checks": checks,
    "limitations": [
        "No Gradle/Kotlin build is implied by these static checks.",
        "No deployed Supabase/PostgreSQL migration or RLS test is implied.",
        "No Deno runtime or Stripe test-mode webhook acceptance is implied.",
        "No physical Android OEM/biometric/privacy acceptance is implied.",
    ],
}
(ROOT / "STATIC_VALIDATION_4.60.0.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"4.60.0 static validation: {passed}/{len(checks)} PASS; {failed} FAIL")
for row in checks:
    if row["status"] != "PASS":
        print(f"FAIL: {row['name']} {row.get('detail','')}")
sys.exit(1 if failed else 0)
