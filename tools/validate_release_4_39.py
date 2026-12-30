#!/usr/bin/env python3
"""Static source consistency checks for Pulse Messenger 4.39.0.

This does not run Android instrumentation tests, compile the full app, or verify
Android Keystore behavior on a real device/emulator.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
checks: list[dict[str, str]] = []


def record(name: str, ok: bool, detail: str = "") -> None:
    checks.append({"name": name, "status": "PASS" if ok else "FAIL", "detail": detail})


def read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8")


# Release identity.
gradle = read("app/build.gradle.kts")
record("android_version_name", 'versionName = "4.39.0"' in gradle)
record("android_version_code", "versionCode = 70" in gradle)
record("android_test_core_dependency", 'androidTestImplementation("androidx.test:core:1.6.1")' in gradle)
record("android_test_runner_dependency", 'androidTestImplementation("androidx.test:runner:1.6.2")' in gradle)

# Keystore-backed record vault.
vault_path = "app/src/main/java/com/pulse/messenger/security/MlsEncryptedRecordVault.kt"
vault = read(vault_path)
record("vault_file_exists", (ROOT / vault_path).is_file())
for token, name in [
    ('Cipher.getInstance(TRANSFORMATION)', "aes_gcm_cipher"),
    ('TRANSFORMATION = "AES/GCM/NoPadding"', "aes_gcm_transformation"),
    ('KeyProperties.KEY_ALGORITHM_AES', "android_keystore_aes"),
    ('.setKeySize(256)', "aes_256_key_size"),
    ('.setRandomizedEncryptionRequired(true)', "randomized_encryption_required"),
    ('cipher.iv', "keystore_generated_nonce"),
    ('cipher.updateAAD(associatedData(rowId, groupTag))', "aead_associated_data"),
    ('KeyProperties.KEY_ALGORITHM_HMAC_SHA256', "hmac_index_key"),
    ('HmacSHA256', "hmac_sha256"),
    ('lengthPrefix(accountId)', "account_scoped_index"),
    ('lengthPrefix(groupId)', "group_scoped_index"),
    ('noBackupFilesDir', "no_backup_database_location"),
    ('PRAGMA secure_delete = ON', "sqlite_secure_delete_flag"),
    ('PRAGMA synchronous = FULL', "sqlite_full_synchronous"),
    ('db.beginTransaction()', "transaction_begin"),
    ('db.setTransactionSuccessful()', "transaction_commit_marker"),
    ('db.endTransaction()', "transaction_finally_end"),
    ('MlsVaultKeyUnavailableException', "keystore_key_loss_fail_closed"),
    ('databaseFile.length() > 0L', "existing_database_key_guard"),
    ('MlsVaultIntegrityException', "aead_integrity_error"),
    ('MAX_RECORD_BYTES = 16 * 1024 * 1024', "record_size_limit"),
    ('SQLiteDatabase.CONFLICT_REPLACE', "atomic_record_upsert"),
    ('is not an OpenMLS StorageProvider implementation', "not_misrepresented_as_openmls_provider"),
]:
    record(name, token in vault)
record("raw_identifiers_not_schema_columns", all(
    token not in vault[vault.index('CREATE TABLE'):vault.index('CREATE INDEX')]
    for token in ("account_id", "group_id", "record_type", "record_key")
))
record("no_wal_explicitly_enabled", "enableWriteAheadLogging" not in vault and "journal_mode = WAL" not in vault)

# Instrumentation tests.
test_path = "app/src/androidTest/java/com/pulse/messenger/security/MlsEncryptedRecordVaultTest.kt"
tests = read(test_path)
record("vault_instrumentation_test_file", (ROOT / test_path).is_file())
for token, name in [
    ("recordRoundTripsAcrossVaultReopenAndIsScopedToItsIdentity", "test_reopen_and_namespace_scope"),
    ("transactionRollsBackEveryWriteWhenBlockFails", "test_batch_rollback"),
    ("groupDeletionRemovesOnlyTheSelectedGroup", "test_group_deletion"),
    ("modifiedCiphertextFailsAuthenticationInsteadOfReturningData", "test_ciphertext_tamper"),
    ("containsBytes(payload)", "test_no_plaintext_in_database"),
    ("otherAccount", "test_account_isolation"),
]:
    record(name, token in tests)

# Explicit security boundary and documentation consistency.
for rel, token, name in [
    ("native/mls-core/ANDROID_STORAGE_VAULT.md", "is **not** an implementation of `openmls_traits::storage::StorageProvider`", "vault_boundary_doc"),
    ("native/mls-core/ANDROID_STORAGE_VAULT.md", "logical database deletion", "forward_secrecy_limit_documented"),
    ("native/mls-core/README.md", "does **not** implement OpenMLS `StorageProvider`", "native_readme_boundary"),
    ("CHANGELOG.md", "4.39.0", "changelog_version"),
    ("README.md", "4.39.0", "readme_version"),
    ("FULL_PROJECT_STATUS.md", "4.39.0", "status_version"),
    ("REMAINING_ROADMAP_4.39.0.md", "после 4.39.0", "roadmap_version"),
    ("ACCEPTANCE_4.39.0.md", "Pulse Messenger 4.39.0", "acceptance_version"),
    ("RELEASE_VALIDATION_4.39.0.md", "Pulse Messenger 4.39.0", "validation_version"),
    ("SECURITY_E2E_PASSKEYS_PLAN.md", "Обновление 4.39.0", "security_plan_version"),
]:
    record(name, token in read(rel))

# Android emulator workflow.
emulator_workflow = read(".github/workflows/android-mls-vault.yml")
record("android_emulator_workflow_present", (ROOT / ".github/workflows/android-mls-vault.yml").is_file())
record("android_emulator_workflow_runs_connected_tests", "connectedDebugAndroidTest" in emulator_workflow)
record("android_emulator_workflow_api35", "api-level: 35" in emulator_workflow)
record("android_emulator_workflow_java17", 'java-version: "17"' in emulator_workflow)

# E2E activation remains explicitly forbidden.
record("native_e2e_activation_guard", "Do not set `pulse_e2e_conversations.state='active'`" in read("native/mls-core/README.md"))
record("vault_not_production_provider", "must not be used as a production MLS `StorageProvider`" in read("native/mls-core/ANDROID_STORAGE_VAULT.md"))
record("acceptance_keeps_e2e_blocked", "before allowing `pulse_e2e_conversations.state='active'`" in read("ACCEPTANCE_4.39.0.md"))

# Existing native core must remain explicitly unconnected.
record("native_core_not_wired", "not wired into the Android app" in read("native/mls-core/README.md"))

fails = [item for item in checks if item["status"] != "PASS"]
result = {"release": "4.39.0", "passed": len(checks) - len(fails), "failed": len(fails), "checks": checks}
output = json.dumps(result, ensure_ascii=False, indent=2)
print(output)
(ROOT / "STATIC_VALIDATION_4.39.0.json").write_text(output + "\n", encoding="utf-8")
if fails:
    sys.exit(1)
