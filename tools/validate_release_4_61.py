#!/usr/bin/env python3
"""Static source/contract validator for Pulse Messenger 1.0.0 (not a build/test suite)."""
from __future__ import annotations
import json, re, sys, tomllib, xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
checks: list[dict[str, object]] = []

def check(name: str, ok: bool, detail: str = "") -> None:
    checks.append({"name": name, "status": "PASS" if ok else "FAIL", "detail": detail})

def read(rel: str) -> str:
    path = ROOT / rel
    return path.read_text(encoding="utf-8") if path.exists() else ""

# Version / release metadata
build = read("app/build.gradle.kts")
check("version_code_92", bool(re.search(r"versionCode\s*=\s*92\b", build)))
check("version_name_4_61", 'versionName = "1.0.0"' in build)
for doc in ["SCOPE_IMPLEMENTATION_1.0.0.md", "E2E_PRODUCTION_BLOCKERS_1.0.0.md", "ACCEPTANCE_1.0.0.md", "RELEASE_VALIDATION_1.0.0.md", "REMAINING_ROADMAP_1.0.0.md", "DEPLOY_1.0.0.md"]:
    check(f"doc_{doc}", (ROOT / doc).is_file())

# Migration framing and block structure
migration_rel = "backend/migrations/20261228290000_mls_recovery_ads_wallet_ml_miniapps_ops.sql"
sql = read(migration_rel)
check("migration_exists", bool(sql))
check("migration_one_begin_commit", len(re.findall(r"(?im)^begin\s*;", sql)) == 1 and len(re.findall(r"(?im)^commit\s*;", sql)) == 1)
check("migration_dollar_quotes_balanced", sql.count("$$") % 2 == 0)
blocks = list(re.finditer(r"(?is)as\s+\$\$(.*?)\$\$", sql))
pl_blocks = 0
bad_decl = []
for m in blocks:
    body = m.group(1)
    begin = re.search(r"\bbegin\b", body, re.I)
    if begin:
        prefix = body[:begin.start()]
        if re.search(r"\bdeclare\b", prefix, re.I):
            pl_blocks += 1
            n = len(re.findall(r"\bdeclare\b", prefix, re.I))
            if n != 1: bad_decl.append((n, m.start()))
check("plpgsql_single_declare_section", pl_blocks > 0 and not bad_decl, f"blocks={pl_blocks}, invalid={len(bad_decl)}")
for marker in ["pulse_mls_release_attestations_v2", "guard_pulse_mls_activation_v2", "pulse_mls_recovery_envelopes", "pulse_handle_mls_device_revocation", "pulse_ad_campaigns", "pulse_ads_serve_impression", "pulse_wallet_runtime", "pulse_wallet_entries", "pulse_wallet_set_runtime_flags", "pulse_recommendation_models", "pulse_recommendation_assignments", "pulse_recommendation_feedback", "pulse_mini_app_versions", "pulse_mini_app_launch_grants", "pulse_support_tickets", "pulse_ops_incidents", "pulse_ops_claim_monitor_event", "pulse_ops_finish_monitor_event"]:
    check(f"sql_marker_{marker}", marker in sql)
check("mls_attestation_fields_default_false", all(x in sql for x in ["jni_runtime_tests_passed boolean not null default false", "android_runtime_tests_passed boolean not null default false", "independent_audit_passed boolean not null default false", "approved boolean not null default false"]))
check("mls_gate_requires_v2_review", "MLS activation blocked: required production gates are incomplete" in sql and "activation_attestation_v2_id is null" in sql)
check("mls_recovery_aal2", "aal2_required_for_mls_recovery" in sql)
check("wallet_flags_default_false", all(x in sql for x in ["transfers_enabled boolean not null default false", "escrow_enabled boolean not null default false", "provider_topups_enabled boolean not null default false", "withdrawals_enabled boolean not null default false"]))
check("wallet_deferred_balance_constraint", re.search(r"deferrable\s+initially\s+deferred", sql, re.I) is not None and "debit_total" in sql and "credit_total" in sql)
check("wallet_aal2_guard", "aal2_required_for_wallet_mutation" in sql)
check("wallet_runtime_evidence_gate", "legal_review_passed" in sql and "psp_live_acceptance_passed" in sql and "pulse_wallet_set_runtime_flags" in sql)
check("ads_idempotent_impression_claim", "pulse_ad_impression_claims" in sql and "pulse_ads_serve_impression" in sql)
check("ads_sensitive_targeting_rejected", "pulse_json_contains_sensitive_targeting" in sql)
check("recommendation_direct_feedback_insert_revoked", "pulse_recommendation_feedback" in sql and "feedback_rate_limited" in sql)
check("recommendation_server_candidate_contract", "pulse_recommendation_publish_candidates" in sql and "service_role_required" in sql)
check("mini_app_version_hash_binding", "manifest_sha256" in sql and "pulse_mini_app_launch_grants" in sql)
check("ops_hmac_monitor_contract", "pulse_ops_claim_monitor_event" in sql and "pulse_ops_finish_monitor_event" in sql)

# Kotlin implementation and tests
kotlin = read("app/src/main/java/com/pulse/messenger/security/MlsRecoveryEnvelopeCrypto.kt")
check("recovery_crypto_pbkdf2_aes_gcm", "PBKDF2WithHmacSHA256" in kotlin and "AES/GCM/NoPadding" in kotlin)
check("recovery_crypto_context_aad", "associatedData(userId, generation)" in kotlin and "cipher.updateAAD(aad)" in kotlin)
check("recovery_crypto_bounded_bundle", "MAX_PLAINTEXT_BYTES" in kotlin and "3 * 1024 * 1024" in kotlin)
check("recovery_crypto_not_overclaimed", "does NOT export OpenMLS state" in kotlin)
check("recovery_crypto_tests", (ROOT / "app/src/test/java/com/pulse/messenger/security/MlsRecoveryEnvelopeCryptoTest.kt").is_file())
business = read("app/src/main/java/com/pulse/messenger/BusinessSuiteScreen.kt")
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
check("ads_tab_visible", 'ADS("Реклама")' in business and "BusinessSuiteTab.ADS -> AdsCampaignPanel" in business)
check("ads_campaign_ui_workflows", all(x in business for x in ["create_campaign", "add_creative", "submit_campaign", "campaign_report", "createAdsCheckout"]))
platform_hub = read("app/src/main/java/com/pulse/messenger/PlatformHubScreen.kt")
check("wallet_read_only_ui", "WalletPanel(" in platform_hub and "walletAccountApi" in platform_hub and "Денежные операции отключены" in platform_hub)
check("ops_dashboard_ui", "OperationsPanel(" in platform_hub and "opsAdminApi" in platform_hub)
check("mini_app_owner_version_controls", "submit_version" in platform_hub and "version_history" in platform_hub)
check("ads_checkout_gateway", "suspend fun createAdsCheckout" in gateway and "functions/v1/ads-checkout" in gateway)
check("ads_campaign_gateway", "suspend fun adsCampaignApi" in gateway and "functions/v1/ads-campaign-api" in gateway)

# Offline recommender trainer contract
trainer = read("tools/train_recommendation_model.py")
check("ml_trainer_exists", bool(trainer))
check("ml_grouped_split", "deterministic_split" in trainer and "user_key" in trainer)
check("ml_metrics", all(x in trainer for x in ["ndcg_at_10", "recall_at_20", "catalog_coverage", "author_diversity"]))
check("ml_sensitive_features_rejected", "SENSITIVE_NAMES" in trainer and "extra_features" in trainer)
check("ml_promotion_blocked_without_redteam", '"anti_gaming_passed": False' in trainer and '"promotion_ready": False' in trainer)

# Edge Functions and configuration
edge_names = ["ads-campaign-api", "ads-checkout", "ads-billing-webhook", "ads-delivery", "wallet-account-api", "wallet-topup-checkout", "wallet-webhook", "mini-app-developer-api", "mini-app-api", "ops-admin-api", "ops-ingest-monitor", "ops-maintenance"]
config_path = ROOT / "backend/supabase/config.toml"
config = tomllib.loads(config_path.read_text(encoding="utf-8")) if config_path.exists() else {}
funcs = config.get("functions", {})
for name in edge_names:
    check(f"edge_config_{name}", name in funcs)
    check(f"edge_source_{name}", (ROOT / "backend/supabase/functions" / name / "index.ts").is_file())
check("edge_config_no_duplicate_sections", len(re.findall(r"(?m)^\[functions\.[^]]+\]", config_path.read_text(encoding="utf-8"))) == len(set(re.findall(r"(?m)^\[functions\.([^]]+)\]", config_path.read_text(encoding="utf-8")))) if config_path.exists() else False)
mini_api = read("backend/supabase/functions/mini-app-api/index.ts")
check("mini_app_exact_origin_and_hash", "manifest_sha256" in mini_api and "origin" in mini_api and "revoked" in mini_api)
ops_func = read("backend/supabase/functions/ops-maintenance/index.ts")
check("ops_webhook_retry_dispatch", "PULSE_OPS_ALERT_WEBHOOK_URL" in ops_func and "PULSE_OPS_ALERT_WEBHOOK_SECRET" in ops_func)

# Parse manifest and TOML, verify no accidental placeholder secrets in Android config.
manifest = ROOT / "app/src/main/AndroidManifest.xml"
try:
    ET.parse(manifest)
    manifest_ok = True
except Exception:
    manifest_ok = False
check("android_manifest_xml", manifest_ok)
check("config_toml_parse", bool(config))

# Python syntax check (compile source strings without emitting pyc files).
for rel in ["tools/train_recommendation_model.py", "tools/validate_release_4_61.py"]:
    src = read(rel)
    try:
        compile(src, rel, "exec")
        ok = True
    except Exception as exc:
        ok = False
        checks.append({"name": f"python_syntax_{rel}", "status": "FAIL", "detail": str(exc)})
    else:
        check(f"python_syntax_{rel}", ok)

passed = sum(c["status"] == "PASS" for c in checks)
failed = len(checks) - passed
result = {
    "release": "1.0.0",
    "versionCode": 92,
    "validation_type": "static_source_contract_checks_only",
    "passed": passed,
    "failed": failed,
    "total": len(checks),
    "checks": checks,
    "not_claimed": ["Gradle/Kotlin build", "Cargo/OpenMLS native build", "PostgreSQL migration execution", "Deno runtime/type-check", "Supabase staging acceptance", "Stripe provider acceptance", "physical Android tests", "independent security/crypto audit"],
}
(ROOT / "STATIC_VALIDATION_1.0.0.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
print(json.dumps({"passed": passed, "failed": failed, "total": len(checks), "report": "STATIC_VALIDATION_1.0.0.json"}, indent=2))
sys.exit(1 if failed else 0)
