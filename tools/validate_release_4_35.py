#!/usr/bin/env python3
"""Static source consistency checks for Pulse Messenger 4.35.0.

This is not a Kotlin/Gradle/SQL/Deno compiler and must not be reported as one.
"""
from pathlib import Path
import json
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
checks = []

def check(name: str, ok: bool, detail: str = "") -> None:
    checks.append({"check": name, "status": "PASS" if ok else "FAIL", "detail": detail})

def read(path: str) -> str:
    p = ROOT / path
    return p.read_text(encoding="utf-8") if p.exists() else ""

build = read("app/build.gradle.kts")
check("versionName 4.35.0", 'versionName = "4.35.0"' in build)
check("versionCode 66", re.search(r"versionCode\s*=\s*66\b", build) is not None)

crypto = read("app/src/main/java/com/pulse/messenger/account/ChunkedBackupCrypto.kt")
check("PULSEBACKUP2 format", 'PULSEBACKUP2' in crypto)
check("AES-GCM authenticated chunks", 'AES/GCM/NoPadding' in crypto and 'updateAAD' in crypto)
check("PBKDF2 SHA-256 iterations", 'PBKDF2WithHmacSHA256' in crypto and 'ITERATIONS = 310_000' in crypto)
check("Authenticated terminal and EOF", 'expectedChunks == index' in crypto and 'input.read() == -1' in crypto)

archive = read("app/src/main/java/com/pulse/messenger/account/AccountBackupArchive.kt")
check("ZIP media manifest", 'media/index.json' in archive and 'account.json' in archive)
check("Allowed binary Storage buckets", all(x in archive for x in ['pulse-media', 'pulse-social-media', 'pulse-stories', 'pulse-avatars', 'pulse-stickers']))
check("Archive verifies full media reads", 'verifiedBytes == size' in archive and 'getInputStream(entry)' in archive)
check("Archive media limits", 'MAX_SINGLE_MEDIA_BYTES' in archive and 'MAX_TOTAL_MEDIA_BYTES' in archive and 'MAX_MEDIA_ITEMS' in archive)

main = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
check("Backup password UI minimum 12", 'backupPassword.length >= 12' in main and 'не короче 12 символов' in main)
check("Backup v2 encrypt and decrypt wired", 'ChunkedBackupCrypto.encrypt' in main and 'ChunkedBackupCrypto.decrypt' in main)
check("Legacy PULSEBACKUP1 restore retained", 'AccountBackupCrypto.decrypt' in main)
check("Retention UI wiring", 'updateChatRetentionSettings' in main and 'loadChatRetentionSettings' in main)
check("One-shot location action wiring", 'sendLocationMessage' in main and 'awaitCurrentLocation' in main)
check("Built-in sticker action wiring", 'sendStickerMessage' in main)

gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
check("E2E plaintext send guard", 'Отправка обычного текста заблокирована' in gateway and 'isE2EChatActive' in gateway)
check("Scheduled messages API uses opaque MLS payload", 'encryptedPayloadBase64Url' in gateway and 'crypto_protocol", "MLS"' in gateway)
check("Group LiveKit QoS persistence API", 'recordGroupCallQualitySample' in gateway and 'group_call_quality_samples' in gateway)

livekit = read("app/src/main/java/com/pulse/messenger/calls/LiveKitGroupCallClient.kt")
check("LiveKit adaptive stream/dynacast", 'RoomOptions(adaptiveStream = true, dynacast = true)' in livekit)
check("LiveKit subscriber stats polling", 'getSubscriberRTCStats' in livekit and '15_000L' in livekit)
check("LiveKit metric extraction", all(x in livekit for x in ['currentRoundTripTime', 'packetsLost', 'jitter']))
check("LiveKit metrics are persisted", 'recordGroupCallQualitySample' in livekit)

migrations = read("backend/migrations/20261226210000_group_call_quality_sampling.sql")
check("Group call quality RLS table", 'group_call_quality_samples' in migrations and 'enable row level security' in migrations)
check("Group quality rate limit and retention", 'interval \'10 seconds\'' in migrations and 'interval \'30 days\'' in migrations and 'offset 1500' in migrations)
maintenance = read("backend/supabase/functions/message-maintenance/index.ts")
config = read("backend/supabase/config.toml")
check("Maintenance worker constant-time secret", 'constantTimeEqual' in maintenance and 'x-pulse-maintenance-secret' in maintenance)
check("Maintenance worker JWT disabled only for scheduled function", '[functions.message-maintenance]' in config and 'verify_jwt = false' in config)

changelog = read("CHANGELOG.md")
readme = read("README.md")
status = read("FULL_PROJECT_STATUS.md")
check("Changelog current version", '## 4.35.0' in changelog)
check("README current version", '# Pulse Messenger — Android 4.35.0' in readme and 'versionCode 66' in readme)
check("Audit explicitly discloses E2E blocker", 'Native bridge не симулируется' in status and 'Нельзя переводить' in status)
check("Acceptance and release docs", (ROOT / 'ACCEPTANCE_4.35.0.md').exists() and (ROOT / 'RELEASE_VALIDATION_4.35.0.md').exists())

result = {
    "version": "4.35.0",
    "check_type": "static_source_consistency_not_build",
    "passed": sum(item["status"] == "PASS" for item in checks),
    "failed": sum(item["status"] == "FAIL" for item in checks),
    "checks": checks,
}
out = ROOT / "STATIC_VALIDATION_4.35.0.json"
out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"Static validation: {result['passed']} PASS / {result['failed']} FAIL")
for item in checks:
    if item["status"] != "PASS":
        print(f"FAIL: {item['check']} {item['detail']}")
sys.exit(1 if result["failed"] else 0)
