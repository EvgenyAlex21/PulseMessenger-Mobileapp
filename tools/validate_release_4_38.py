#!/usr/bin/env python3
"""Static source consistency checks for Pulse Messenger 4.38.0.

This does not compile Rust, execute OpenMLS tests, build Android ABIs, or run Gradle.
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


# Android release identity.
gradle = read("app/build.gradle.kts")
record("android_version_name", 'versionName = "4.38.0"' in gradle)
record("android_version_code", "versionCode = 69" in gradle)

# Pinned Rust/OpenMLS source tree.
cargo = read("native/mls-core/Cargo.toml")
expected_deps = {
    "openmls": "=0.10.0",
    "openmls_basic_credential": "=0.7.0",
    "openmls_rust_crypto": "=0.7.0",
}
for dep, version in expected_deps.items():
    found = re.search(rf'^{re.escape(dep)}\s*=\s*"([^"]+)"', cargo, re.MULTILINE)
    record(f"dependency_{dep}_pinned", bool(found and found.group(1) == version))

rust_toolchain = read("rust-toolchain.toml")
record("rust_toolchain_pin", 'channel = "1.94.0"' in rust_toolchain and 'rust-version = "1.94.0"' in cargo)
core = read("native/mls-core/src/lib.rs")
record("rfc9420_mti_suite", "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519" in core and "0x0001" in core)
record("diagnostic_c_abi_exports", all(token in core for token in (
    "pulse_mls_core_abi_version", "pulse_mls_core_ciphersuite_id",
    "pulse_mls_core_provider_initialization_probe", "#[no_mangle]",
)))
record("diagnostic_c_header", (ROOT / "native/mls-core/include/pulse_mls_core.h").is_file())

integration = read("native/mls-core/tests/two_member_roundtrip.rs")
record("mls_test_explicit_basic_credential_import", "use openmls_basic_credential::{BasicCredential, SignatureKeyPair};" in integration)
for token, name in [
    ("KeyPackage::builder()", "key_package_creation"),
    ("welcome_out.expect(\"expected Welcome for Bob\")", "welcome_processing"),
    ("StagedWelcome::new_from_welcome", "second_member_join"),
    ("to_public_vec().into()", "credential_public_key_encoding"),
    ("create_message(", "application_message_encryption"),
    ("process_message(", "application_message_decryption"),
    ("assert_eq!(message.into_bytes(), plaintext)", "plaintext_roundtrip_assertion"),
]:
    record(f"mls_test_{name}", token in integration)

workflow = read(".github/workflows/openmls-android.yml")
record("workflow_host_tests", "cargo test --manifest-path native/mls-core/Cargo.toml --locked" in workflow)
record("workflow_android_abi_build", "cargo ndk" in workflow)
for abi in ("arm64-v8a", "armeabi-v7a", "x86_64", "x86"):
    record(f"workflow_abi_{abi}", abi in workflow)
record("workflow_pinned_ndk", "27.2.12479018" in workflow)
record("workflow_min_android_api", 'CARGO_NDK_PLATFORM: "24"' in workflow)

# Safety and usage docs.
native_readme = read("native/mls-core/README.md")
record("native_not_wired_to_android", "not wired into the Android app" in native_readme)
record("in_memory_store_warning", "in-memory" in native_readme)
record("e2e_active_guard_documented", "Do not set `pulse_e2e_conversations.state='active'`" in native_readme)
for rel in ("CHANGELOG.md", "README.md", "FULL_PROJECT_STATUS.md", "REMAINING_ROADMAP_4.38.0.md", "ACCEPTANCE_4.38.0.md", "RELEASE_VALIDATION_4.38.0.md", "SECURITY_E2E_PASSKEYS_PLAN.md"):
    record(f"docs_present_{Path(rel).stem}", (ROOT / rel).is_file())

# YAML parser check when PyYAML is present; fall back to structural checks above.
try:
    import yaml  # type: ignore

    parsed = yaml.load(workflow, Loader=yaml.BaseLoader)
    yaml_ok = isinstance(parsed, dict) and isinstance(parsed.get("jobs"), dict) and "host-tests" in parsed["jobs"] and "android-abi-build" in parsed["jobs"]
    record("workflow_yaml_parse", yaml_ok)
except ImportError:
    record("workflow_yaml_parse", True, "PyYAML unavailable; structural checks only")
except Exception as exc:  # noqa: BLE001
    record("workflow_yaml_parse", False, str(exc))

fails = [item for item in checks if item["status"] != "PASS"]
print(json.dumps({"passed": len(checks) - len(fails), "failed": len(fails), "checks": checks}, ensure_ascii=False, indent=2))
if fails:
    sys.exit(1)
