#!/usr/bin/env python3
"""Static source contract checks for Pulse Messenger 4.44.0."""
from pathlib import Path
import json
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
checks = []

def check(name: str, ok: bool, detail: str = "") -> None:
    checks.append({"name": name, "passed": bool(ok), "detail": detail})

def read(path: str) -> str:
    p = ROOT / path
    return p.read_text(encoding="utf-8") if p.exists() else ""

build = read("app/build.gradle.kts")
manifest = read("app/src/main/AndroidManifest.xml")
turn_fn = read("backend/supabase/functions/turn-credentials/index.ts")
livekit_fn = read("backend/supabase/functions/livekit-token/index.ts")
push_fn = read("backend/supabase/functions/send-push/index.ts")
call_client = read("app/src/main/java/com/pulse/messenger/calls/WebRtcCallClient.kt")
call_controller = read("app/src/main/java/com/pulse/messenger/calls/CallController.kt")
call_service = read("app/src/main/java/com/pulse/messenger/calls/PulseCallForegroundService.kt")
push_service = read("app/src/main/java/com/pulse/messenger/push/PulseMessagingService.kt")
push_cache = read("app/src/main/java/com/pulse/messenger/push/NotificationSettingsCache.kt")
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
main = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
media_cache = read("app/src/main/java/com/pulse/messenger/media/MediaCacheManager.kt")
policy = read("app/src/main/java/com/pulse/messenger/data/AdvancedMessagingPolicies.kt")
policy_test = read("app/src/test/java/com/pulse/messenger/data/CallQualityRecoveryPolicyTest.kt")
notification_revision_policy = read("app/src/main/java/com/pulse/messenger/data/NotificationMasterRevisionPolicy.kt")
notification_revision_test = read("app/src/test/java/com/pulse/messenger/data/NotificationMasterRevisionPolicyTest.kt")
migration = read("backend/migrations/20261227110000_call_push_hardening.sql")

check("versionName 4.44.0", 'versionName = "4.44.0"' in build)
check("versionCode 75", re.search(r"versionCode\s*=\s*75\b", build) is not None)
check("Firebase remains optional without google-services.json", 'file("google-services.json").exists()' in build)
check("Core library version supports CallStyle", 'androidx.core:core-ktx:1.15.0' in build)
check("Android Full-screen intent declared", "android.permission.USE_FULL_SCREEN_INTENT" in manifest)
check("Call microphone foreground service declared", "android:foregroundServiceType=\"microphone" in manifest)
check("Call camera foreground service declared", "camera" in manifest and "PulseCallForegroundService" in manifest)

# TURN function shape and credential hardening.
for token in ["TURN_URLS", "TURN_SHARED_SECRET", "TURN_TTL_SECONDS", "validTurnUri", "relay_available", "HMAC", "SHA-1", "auth/v1/user"]:
    check(f"TURN function contract: {token}", token in turn_fn)
check("TURN URI syntax is validated by RFC 7065 scheme parser", "^turns?:([^/?#]+)(?:\\?transport=(udp|tcp))?$" in turn_fn)
check("TURN custom scheme avoids invalid URL.hostname assumption", "new URL(value)" not in turn_fn)
check("TURN IPv6 host validated by URL authority parser", 'new URL(`http://${host}:${port}`)' in turn_fn)
check("TURN DNS labels are validated", "labels.every" in turn_fn)
check("TURN TTL is bounded", "Math.min(Math.max(Math.floor(requestedTtl), 300), 86400)" in turn_fn)
check("TURN URI count is bounded", ".slice(0, 8)" in turn_fn)
check("TURN secret is not returned", "credential: base64(signature)" in turn_fn and "sharedSecret," not in turn_fn)

# WebRTC and signaling.
for token in ["configuredIceServers", "buildRtcConfiguration", "IceTransportsType.RELAY", "updateTurnServers", "preferRelayTransport"]:
    check(f"WebRTC relay support: {token}", token in call_client)
check("All TURN URI variants are retained", "turnUrls.filter" in call_client and ".distinct().forEach" in call_client)
check("TURN credentials refreshed before relay restart", "refreshTurnAndRestart" in call_controller and "fetchTurnCredentials" in call_controller)
check("Relay fallback event consumed by initiator", 'event.eventType == "relay_restart_request" && isCaller' in call_controller)
check("Relay fallback event sent by callee", '"relay_restart_request"' in call_controller)
check("Call quality policy requires 3 consecutive poor samples", "requiredConsecutiveBadSamples: Int = 3" in policy)
check("Call quality policy cooldown is 60 seconds", "cooldownMs: Long = 60_000L" in policy)
check("Call quality policy max is 2 retries", "maxRecoveries: Int = 2" in policy)
check("Recovery policy exposes retry limit", "fun hasReachedLimit(): Boolean" in policy)
check("Call policy unit tests cover retry cap", "hasReachedLimit()" in policy_test)
check("Call Foreground service remains present", "class PulseCallForegroundService" in call_service)

# Existing LiveKit authorization and config validation.
for token in ["LIVEKIT_URL", "LIVEKIT_API_KEY", "LIVEKIT_API_SECRET", "invalid_livekit_url", "auth.getUser", "chat_members", "is_banned", "expires_in"]:
    check(f"LiveKit token contract: {token}", token in livekit_fn)
check("LiveKit requires secure WebSocket or HTTPS URL", "^wss:" in livekit_fn and "^https:" in livekit_fn)

# FCM incoming call and notification preferences.
for token in ["NotificationCompat.CallStyle", "forIncomingCall", "setIsVideo", "setFullScreenIntent", "canUseFullScreenIntent", "EXTRA_CALL_ACTION"]:
    check(f"Incoming CallStyle contract: {token}", token in push_service or token in main)
check("FCM incoming-call payload is high priority", 'priority: "HIGH"' in push_fn)
check("FCM incoming call uses short TTL", '}, serviceAccount, 65)' in push_fn)
check("Notification master local cache is used", "NotificationSettingsCache.isMasterEnabled" in push_service and "cacheServerMasterEnabled" in push_service)
check("Queued FCM is dropped without an active local account", "if (userId.isNullOrBlank()) return" in push_service)
check("Notification master setting is account scoped", "PREFIX + userId" in push_cache)
check("Notification master setting RPC returns server revision", "NotificationMasterSettingUi" in gateway and "updated_at_epoch_ms" in gateway)
check("Notification master FCM payload carries server revision", "notification_master_updated_at_ms" in push_service and "notification_master_updated_at_ms" in push_fn)
check("Notification revision policy rejects stale payloads", "NotificationMasterRevisionPolicy.shouldApplyServerRevision" in push_cache and "shouldApplyServerRevision" in notification_revision_policy)
check("Notification revision policy tests added", (ROOT / "app/src/test/java/com/pulse/messenger/data/NotificationMasterRevisionPolicyTest.kt").exists())
check("Notification master setting RPC client methods exist", "loadNotificationsMasterEnabled" in gateway and "setNotificationsMasterEnabled" in gateway)
check("Server filters global preference", "user_notification_settings" in push_fn and "notifications_enabled === false" in push_fn)
check("Server keeps category preference filtering", "app_notification_preferences" in push_fn and "disabledByCategory" in push_fn)
check("Quiet hours stay integrated", "user_notification_quiet_hours" in push_fn and "isWithinQuietHours" in push_fn)
check("Profile master toggle is wired to gateway", "onNotificationsChanged = { enabled" in main and "gateway.setNotificationsMasterEnabled" in main)
check("Profile full-screen intent setting is wired", "ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT" in main)
check("Profile FCM configuration warning is wired", "pushConfigured=BuildConfig.FCM_CONFIGURED" in main or "pushConfigured = BuildConfig.FCM_CONFIGURED" in main)
check("Media auto-download preference affects cache", "autoDownloadEnabled" in media_cache and "if (mediaCache.autoDownloadEnabled)" in main)

# SQL and docs.
for token in ["relay_restart_request", "user_notification_settings", "get_my_notifications_enabled", "set_my_notifications_enabled", "call_signaling_events_sdp_check"]:
    check(f"Migration contract: {token}", token in migration)
for path in [
    "CALLS_PUSH_4.44.0.md", "ACCEPTANCE_4.44.0.md", "RELEASE_VALIDATION_4.44.0.md",
    "REMAINING_ROADMAP_4.44.0.md", "backend/tests/calls_push_4_44_acceptance.md",
    "firebase/SETUP.md"
]:
    check(f"Documentation exists: {path}", (ROOT / path).exists())

passed = sum(1 for c in checks if c["passed"])
result = {
    "version": "4.44.0",
    "versionCode": 75,
    "passed": passed,
    "failed": len(checks) - passed,
    "total": len(checks),
    "checks": checks,
}
out = ROOT / "STATIC_VALIDATION_4.44.0.json"
out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"Static validation: {passed}/{len(checks)} PASS")
for item in checks:
    if not item["passed"]:
        print("FAIL:", item["name"], item["detail"])
sys.exit(0 if passed == len(checks) else 1)
