#!/usr/bin/env python3
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
checks = []
def check(name, condition):
    checks.append((name, bool(condition)))

build = (ROOT / 'app/build.gradle.kts').read_text()
vault = (ROOT / 'app/src/main/java/com/pulse/messenger/security/MlsEncryptedRecordVault.kt').read_text()
tests = (ROOT / 'app/src/androidTest/java/com/pulse/messenger/security/MlsEncryptedRecordVaultTest.kt').read_text()
readme = (ROOT / 'README.md').read_text()
changelog = (ROOT / 'CHANGELOG.md').read_text()
security = (ROOT / 'SECURITY_E2E_4.49.0.md').read_text()
acceptance = (ROOT / 'ACCEPTANCE_4.49.0.md').read_text()
roadmap = (ROOT / 'REMAINING_ROADMAP_4.49.0.md').read_text()

check('versionCode 80', 'versionCode = 80' in build)
check('versionName 4.49.0', 'versionName = "4.49.0"' in build)
check('database schema v2', 'private const val DATABASE_VERSION = 2' in vault)
check('legacy v1 ciphertext migration is non-destructive', 'ALTER TABLE $TABLE_RECORDS ADD COLUMN $COLUMN_ACCOUNT_TAG TEXT' in vault and 'LEGACY_FORMAT_VERSION -> decrypt' in vault)
check('new format uses account-scoped key', 'loadOrCreateAccountAesKey(accountId, db)' in vault and 'ACCOUNT_AES_KEY_PREFIX' in vault)
check('account alias excludes raw account ID', 'MessageDigest.getInstance("SHA-256").digest(accountId).toHex()' in vault)
check('AAD binds account/group/type/row', all(x in vault for x in ['accountTag.toByteArray', 'groupTag.toByteArray', 'typeTag.toByteArray', 'rowId.toByteArray']))
check('record key stored in encrypted payload', 'output.write(recordKey)' in vault and 'COLUMN_RECORD_KEY' not in vault)
check('account/type HMAC indexes added', 'COLUMN_ACCOUNT_TAG' in vault and 'COLUMN_RECORD_TYPE_TAG' in vault)
check('record enumeration API exists', 'fun listRecords(accountId: ByteArray, groupId: ByteArray, recordType: String)' in vault)
check('enumeration is bounded', 'MAX_LIST_RECORDS = 10_000' in vault)
check('enumeration authenticates each row', 'val encoded = decrypt(' in vault and 'expectedRowId = recordId(' in vault)
check('account scoped state wipe exists', 'fun destroyAccountScopedState(accountId: ByteArray): Int' in vault)
check('wipe deletes Android Keystore account alias', 'keyStore.deleteEntry(accountAesAlias(accountId))' in vault)
check('missing key with remaining rows fails closed', 'Ключ MLS-аккаунта отсутствует, хотя зашифрованные записи ещё существуют' in vault)
check('transaction boundary remains', 'db.beginTransaction()' in vault and 'db.setTransactionSuccessful()' in vault and 'db.endTransaction()' in vault)
check('enumeration test source present', 'indexedEnumerationReturnsOnlyAuthenticatedKeysForRequestedAccountGroupAndType' in tests)
check('account key destruction test source present', 'accountKeyDestructionInvalidatesOnlyThatAccountsScopedState' in tests)
check('release doc does not claim OpenMLS StorageProvider', 'not a production `openmls_traits::storage::StorageProvider`' in security)
check('per-epoch forward secrecy limitation explicit', 'not per-epoch/per-secret deletion' in security)
check('E2E activation remains fail-closed', 'Keep `pulse_e2e_conversations.state=\'active\'` blocked' in security)
check('acceptance records Kotlin stub compile scope', 'minimal Android API stubs' in acceptance)
check('acceptance does not claim Android instrumentation ran', 'Android Gradle compile, JUnit and instrumentation tests on API 24+' in acceptance)
check('README includes release section', '## 4.49.0 — account-scoped MLS vault' in readme)
check('changelog includes release', '## 4.49.0 (versionCode 80)' in changelog)
check('roadmap still requires complete OpenMLS trait', 'Implement and compile the complete OpenMLS 0.10 `StorageProvider` contract' in roadmap)

failed = [name for name, ok in checks if not ok]
for name, ok in checks:
    print(f"{'PASS' if ok else 'FAIL'}: {name}")
print(f"\n{len(checks)-len(failed)}/{len(checks)} checks passed")
sys.exit(1 if failed else 0)
