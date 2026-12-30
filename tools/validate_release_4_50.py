#!/usr/bin/env python3
"""Static source/doc consistency checks for Pulse Messenger 4.50.0."""
from pathlib import Path
import json
import sys

ROOT = Path(__file__).resolve().parents[1]
checks = []
def check(name: str, condition: bool) -> None:
    checks.append((name, bool(condition)))

build = (ROOT / 'app/build.gradle.kts').read_text()
vault = (ROOT / 'app/src/main/java/com/pulse/messenger/security/MlsEncryptedRecordVault.kt').read_text()
tests = (ROOT / 'app/src/androidTest/java/com/pulse/messenger/security/MlsEncryptedRecordVaultTest.kt').read_text()
readme = (ROOT / 'README.md').read_text()
changelog = (ROOT / 'CHANGELOG.md').read_text()
security = (ROOT / 'SECURITY_E2E_4.50.0.md').read_text()
acceptance = (ROOT / 'ACCEPTANCE_4.50.0.md').read_text()
roadmap = (ROOT / 'REMAINING_ROADMAP_4.50.0.md').read_text()
storage_doc = (ROOT / 'MLS_STORAGE_4.50.0.md').read_text()

check('versionCode 81', 'versionCode = 81' in build)
check('versionName 4.50.0', 'versionName = "4.50.0"' in build)
check('database schema remains v2', 'private const val DATABASE_VERSION = 2' in vault)
check('legacy v1 ciphertext migration remains non-destructive', 'ALTER TABLE $TABLE_RECORDS ADD COLUMN $COLUMN_ACCOUNT_TAG TEXT' in vault and 'LEGACY_FORMAT_VERSION -> decrypt' in vault)
check('new format uses account-scoped key', 'loadOrCreateAccountAesKey(accountId, db)' in vault and 'ACCOUNT_AES_KEY_PREFIX' in vault)
check('account alias excludes raw account ID', 'MessageDigest.getInstance("SHA-256").digest(accountId).toHex()' in vault)
check('AAD binds account/group/type/row', all(x in vault for x in ['accountTag.toByteArray', 'groupTag.toByteArray', 'typeTag.toByteArray', 'rowId.toByteArray']))
check('record key stored in encrypted payload', 'output.write(recordKey)' in vault and 'COLUMN_RECORD_KEY' not in vault)
check('account/type HMAC indexes remain', 'COLUMN_ACCOUNT_TAG' in vault and 'COLUMN_RECORD_TYPE_TAG' in vault)
check('record enumeration API exists', 'fun listRecords(accountId: ByteArray, groupId: ByteArray, recordType: String)' in vault)
check('enumeration is bounded', 'MAX_LIST_RECORDS = 10_000' in vault)
check('enumeration authenticates each row', 'val encoded = decrypt(' in vault and 'expectedRowId = recordId(' in vault)
check('account scoped state wipe exists', 'fun destroyAccountScopedState(accountId: ByteArray): Int' in vault)
check('wipe deletes Android Keystore account alias', 'keyStore.deleteEntry(accountAesAlias(accountId))' in vault)
check('missing key with remaining rows fails closed', 'Ключ MLS-аккаунта отсутствует, хотя зашифрованные записи ещё существуют' in vault)
check('transaction still has begin/commit/end', 'db.beginTransaction()' in vault and 'db.setTransactionSuccessful()' in vault and 'db.endTransaction()' in vault)
check('transaction receiver records owner thread', 'private val ownerThread = Thread.currentThread()' in vault)
check('transaction receiver has volatile lifetime state', '@Volatile private var active = true' in vault)
check('all receiver operations guard access', vault.count('ensureActive()') >= 5)
tx_block = vault[vault.index('fun <T> transaction('):vault.index('inner class Transaction')]
check('receiver invalidated before SQLite close', tx_block.index('transaction.finish()') < tx_block.index('db.endTransaction()'))
check('escaped receiver regression test exists', 'transactionHandleCannotEscapeItsBlockOrTouchSqliteAfterCommit' in tests)
check('cross-thread regression test exists', 'transactionHandleRejectsCrossThreadAccessWhileBlockIsActive' in tests)
check('release doc does not claim production StorageProvider', 'does not wire `MlsEncryptedRecordVault` into a production `openmls_traits::storage::StorageProvider`' in security)
check('per-epoch forward secrecy limitation explicit', 'per-epoch/per-secret forward-secrecy deletion' in security)
check('E2E activation remains fail-closed', "Keep `pulse_e2e_conversations.state='active'` blocked" in security)
check('README includes release section', '## 4.50.0 — Passkeys, session security и MLS vault hardening' in readme)
check('changelog includes release', '## 4.50.0 (versionCode 81)' in changelog)
check('acceptance records not-run runtime scope', 'connectedDebugAndroidTest` — not executed' in acceptance)
check('roadmap requires complete OpenMLS trait', 'Implement every required OpenMLS 0.10 `StorageProvider` operation' in roadmap)
native_storage_doc = (ROOT / 'native/mls-core/ANDROID_STORAGE_VAULT.md').read_text()
gateway = (ROOT / 'app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt').read_text()
passkey_policy = (ROOT / 'app/src/main/java/com/pulse/messenger/cloud/PasskeyInputPolicy.kt').read_text()
passkey_tests = (ROOT / 'app/src/test/java/com/pulse/messenger/cloud/PasskeyInputPolicyTest.kt').read_text()
main_activity = (ROOT / 'app/src/main/java/com/pulse/messenger/MainActivity.kt').read_text()
passkey_setup = (ROOT / 'PASSKEYS_ANDROID_SETUP.md').read_text()
passkey_security = (ROOT / 'PASSKEYS_SECURITY_4.50.0.md').read_text()
check('storage doc distinguishes Kotlin guard from native transaction', 'does not extend the SQLite transaction across native calls or process boundaries' in native_storage_doc)
check('Passkey opaque IDs are restricted to URL-safe values', 'opaqueIdPattern = Regex("^[A-Za-z0-9_-]{1,256}$")' in passkey_policy)
check('WebAuthn RP ID must be a bare DNS host name', 'fun isValidRpId(value: String)' in passkey_policy and 'PasskeyInputPolicy.isValidRpId(rpId)' in gateway)
check('Passkey name policy enforces 120 characters without truncation', 'MAX_FRIENDLY_NAME_LENGTH = 120' in passkey_policy and 'it.length <= MAX_FRIENDLY_NAME_LENGTH' in passkey_policy)
check('Passkey input policy test covers invalid IDs and names', 'opaqueIdsAcceptUrlSafeCharactersAndRejectPathOrControlCharacters' in passkey_tests and 'friendlyNameRejectsBlankControlCharactersAndMoreThan120Characters' in passkey_tests and 'rpIdMustBeBareValidDnsHostName' in passkey_tests)
check('registration challenge options are structurally checked', 'hasValidRegistrationOptions(options)' in gateway and 'pubKeyCredParams' in gateway)
check('authentication challenge options are structurally checked', 'hasValidAuthenticationOptions(options)' in gateway and 'rpId' in gateway)
check('credential response structure and size are checked', 'parsePasskeyCredential(credentialResponseJson' in gateway and 'MAX_WEBAUTHN_CREDENTIAL_JSON_LENGTH' in gateway and 'attestationObject' in gateway and 'authenticatorData' in gateway)
check('challenge IDs are validated before verify', 'PasskeyInputPolicy.isValidOpaqueId(challengeId)' in gateway)
check('Passkey IDs are validated before URL construction', 'PasskeyInputPolicy.isValidOpaqueId(passkeyId)' in gateway)
check('friendly names are validated, not silently truncated', 'PasskeyInputPolicy.normalizeFriendlyName(friendlyName)' in gateway and 'friendlyName.trim().take(120)' not in gateway)
check('Passkey deletion requires explicit confirmation', 'deletePasskeyTarget = key' in main_activity and 'Удалить ключ доступа?' in main_activity)
check('last Passkey removal warns about fallback sign-in', 'Это последний Passkey в аккаунте' in main_activity and 'val isLastPasskey = passkeys.size <= 1' in main_activity)
check('Passkey list shows last-used time', 'key.lastUsedAt' in main_activity and 'Использован:' in main_activity)
check('Passkey UI separates Passkey from MFA', 'не автоматическая двухфакторная защита' in main_activity)
check('Passkey docs preserve experimental status', 'experimental' in passkey_setup.lower())
check('Passkey docs state TOTP/AAL2 is not complete', 'TOTP enrollment/challenge/recovery flow' in passkey_security and '`aal2`' in passkey_security)
check('README and changelog describe Passkey security increment', 'Passkey не является автоматической MFA' in readme and 'Hardened Supabase Passkey flows' in changelog)

failed = [name for name, ok in checks if not ok]
for name, ok in checks:
    print(f"{'PASS' if ok else 'FAIL'}: {name}")
passed = len(checks) - len(failed)
print(f"\n{passed}/{len(checks)} checks passed")
report = {
    "release": "4.50.0",
    "versionCode": 81,
    "validator": "tools/validate_release_4_50.py",
    "passed": passed,
    "failed": len(failed),
    "checks": [
        {"name": name, "status": "PASS" if ok else "FAIL"}
        for name, ok in checks
    ],
}
(ROOT / 'STATIC_VALIDATION_4.50.0.json').write_text(
    json.dumps(report, ensure_ascii=False, indent=2) + "\n",
    encoding='utf-8'
)
sys.exit(1 if failed else 0)
