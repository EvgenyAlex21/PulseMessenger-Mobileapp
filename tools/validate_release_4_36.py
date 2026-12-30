#!/usr/bin/env python3
"""Static source consistency checks for Pulse Messenger 4.36.0; not a compiler."""
from pathlib import Path
import json, re, sys
ROOT = Path(__file__).resolve().parents[1]
checks=[]
def check(name, ok, detail=""):
    checks.append({"check":name,"status":"PASS" if ok else "FAIL","detail":detail})
def read(path):
    p=ROOT/path
    return p.read_text(encoding="utf-8") if p.exists() else ""
build=read(Path("app/build.gradle.kts"))
check("versionName 4.36.0", 'versionName = "4.36.0"' in build)
check("versionCode 67", re.search(r"versionCode\s*=\s*67\b",build) is not None)
live=read(Path("app/src/main/java/com/pulse/messenger/calls/LiveKitGroupCallClient.kt"))
check("LiveKit stats effect refreshes on state", "LaunchedEffect(room, connectionState)" in live)
check("LiveKit subscriber byte counter", 'members["bytesReceived"]' in live)
check("LiveKit inbound FPS", 'members["framesPerSecond"]' in live)
check("Bitrate counter reset and interval bounds", "currentBytes < previousBytes" in live and "elapsedMs !in 1..120_000" in live)
check("Bitrate appears in UI", 'sample.bitrateKbps?.let' in live)
check("FPS appears in UI", 'sample.videoFps?.let' in live)
gateway=read(Path("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt"))
check("Gateway sends bitrate", '.put("bitrate_kbps", bitrateKbps ?: JSONObject.NULL)' in gateway)
check("Gateway sends video FPS", '.put("video_fps", videoFps ?: JSONObject.NULL)' in gateway)
check("Gateway validates metric ranges", "it !in 0..100_000" in gateway and "it !in 0.0..240.0" in gateway)
migration=read(Path("backend/migrations/20261226220000_group_call_quality_extended_metrics.sql"))
check("Migration adds bitrate", "add column if not exists bitrate_kbps integer" in migration)
check("Migration adds FPS", "add column if not exists video_fps numeric(6,2)" in migration)
check("Migration server constraints", "group_call_quality_bitrate_range_check" in migration and "group_call_quality_fps_range_check" in migration)
test=read(Path("app/src/test/java/com/pulse/messenger/calls/LiveKitQualityMetricsTest.kt"))
check("Bitrate tests", all(x in test for x in ["computesKilobitsPerSecondFromByteCounterDelta", "rejectsCounterResetAndNegativeValues", "rejectsUnreasonableSamplingIntervals", "zeroDeltaIsAValidZeroBitrateSample"]))
for path in ["ACCEPTANCE_4.36.0.md","RELEASE_VALIDATION_4.36.0.md","REMAINING_ROADMAP_4.36.0.md"]:
    check(f"{path} exists", (ROOT/path).is_file())
changelog=read(Path("CHANGELOG.md")); readme=read(Path("README.md")); status=read(Path("FULL_PROJECT_STATUS.md"))
check("Changelog current version", "## 4.36.0" in changelog)
check("README current version", "Android 4.36.0" in readme and "versionCode 67" in readme)
check("Status keeps E2E blocker explicit", "Native bridge не симулируется" in status and "не реализовано" in status.lower())
result={"version":"4.36.0","check_type":"static_source_consistency_not_build","passed":sum(x["status"]=="PASS" for x in checks),"failed":sum(x["status"]=="FAIL" for x in checks),"checks":checks}
(ROOT/"STATIC_VALIDATION_4.36.0.json").write_text(json.dumps(result,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
print(f"Static validation: {result['passed']} PASS / {result['failed']} FAIL")
for x in checks:
    if x["status"]=="FAIL": print("FAIL:",x["check"],x["detail"])
sys.exit(1 if result["failed"] else 0)
