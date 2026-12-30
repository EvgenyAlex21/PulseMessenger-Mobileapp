#!/usr/bin/env python3
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
checks = []
def check(name, condition):
    checks.append((name, bool(condition)))

build = (ROOT / 'app/build.gradle.kts').read_text()
rust = (ROOT / 'native/mls-core/tests/two_member_roundtrip.rs').read_text()
readme = (ROOT / 'README.md').read_text()
changelog = (ROOT / 'CHANGELOG.md').read_text()
security = (ROOT / 'SECURITY_E2E_4.48.0.md').read_text()
acceptance = (ROOT / 'ACCEPTANCE_4.48.0.md').read_text()

check('versionCode 79', 'versionCode = 79' in build)
check('versionName 4.48.0', 'versionName = "4.48.0"' in build)
check('baseline Welcome flow retained', 'two_members_join_and_exchange_encrypted_application_message' in rust)
check('removal regression test present', 'removed_member_becomes_inactive_and_old_epoch_messages_are_rejected' in rust)
check('OpenMLS Remove Commit used', '.remove_members(&alice_provider, &alice_signer, &[bob_leaf])' in rust)
check('removed member inactive assertion', 'assert!(!bob_group.is_active()' in rust)
check('removed member cannot send assertion', '"removed member must not create application messages"' in rust)
check('stale epoch rejection assertion', '"current epoch must reject a message from the removed member\'s old epoch"' in rust)
check('remaining member send assertion', '"remaining member can still send"' in rust)
check('release doc does not claim production E2E', 'does **not** ship an Android MLS runtime' in security)
check('release doc records in-memory provider', 'provider remains in-memory' in security)
check('acceptance records Rust tests not run', 'Rust toolchain/Cargo is not installed' in acceptance)
check('readme includes release notes', 'Release 4.48.0' in readme)
check('changelog includes release', '## 4.48.0 (versionCode 79)' in changelog)
check('E2E activation remains fail-closed', 'E2E activation remains blocked' in readme)

failed = [name for name, ok in checks if not ok]
for name, ok in checks:
    print(f"{'PASS' if ok else 'FAIL'}: {name}")
print(f"\n{len(checks)-len(failed)}/{len(checks)} checks passed")
sys.exit(1 if failed else 0)
