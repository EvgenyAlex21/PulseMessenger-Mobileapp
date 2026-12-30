#!/usr/bin/env python3
"""Static source contract checks for Pulse Messenger 4.52.0 platform work.
Not a substitute for Android, PostgreSQL, Deno or device acceptance tests.
"""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
checks = []

def check(name: str, ok: bool):
    checks.append((name, bool(ok)))


def read(rel: str) -> str:
    p = ROOT / rel
    return p.read_text(encoding="utf-8") if p.exists() else ""

build = read("app/build.gradle.kts")
manifest = read("app/src/main/AndroidManifest.xml")
main = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
hub = read("app/src/main/java/com/pulse/messenger/PlatformHubScreen.kt")
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
service = read("app/src/main/java/com/pulse/messenger/location/LiveLocationService.kt")
sql = read("backend/migrations/20261227200000_linked_devices_bots_miniapps_communities_live_location.sql")
mfa_sql = read("backend/migrations/20261227190000_mfa_totp_aal2_enforcement.sql")
bot_api = read("backend/supabase/functions/bot-api/index.ts")
webhook = read("backend/supabase/functions/deliver-bot-webhooks/index.ts")
mini_api = read("backend/supabase/functions/mini-app-api/index.ts")
maintenance = read("backend/supabase/functions/message-maintenance/index.ts")

# Release identity and packaging documentation.
check("versionName 4.52.0", 'versionName = "4.52.0"' in build)
check("versionCode 83", "versionCode = 83" in build)
for rel in ["PLATFORM_FEATURES_4.52.0.md", "BOT_API_4.52.0.md", "ACCEPTANCE_4.52.0.md", "RELEASE_VALIDATION_4.52.0.md", "REMAINING_ROADMAP_4.52.0.md"]:
    check(f"documentation {rel}", bool(read(rel)))

# 4.3 Linked devices.
for token in [
    "pulse_create_device_pairing", "pulse_request_device_pairing",
    "pulse_list_device_pairing_requests", "pulse_reject_device_pairing_request",
    "pulse_finalize_device_pairing", "pulse_device_pairing_status",
    "pulse_list_linked_devices", "pulse_revoke_linked_device",
    "pulse_put_device_sync_blob", "pulse_touch_linked_device",
]:
    check(f"linked-device SQL {token}", token in sql)
check("pairing secret hashed", "pair_secret_hash" in sql and "digest(coalesce(p_pair_secret" in sql)
check("old device signature is verified in Edge function", "crypto.subtle.verify" in read("backend/supabase/functions/linked-device/index.ts"))
check("pairing request can be rejected", "rejectDevicePairing" in gateway and "pulse_reject_device_pairing_request" in gateway)
check("QR scanner and QR renderer", "GmsBarcodeScanning.getClient" in hub and "makeHubQr" in hub)
check("device heartbeat scheduled", "touchLinkedDevice" in main and "5 * 60 * 1000L" in main)
check("revoked session is denied by shared auth/RLS gate", "exists (\n       select 1 from auth.sessions" in sql and "pulse_mfa_aal2_allowed" in sql)
check("local-only sync limits documented", "not yet a full multi-device" in read("PLATFORM_FEATURES_4.52.0.md").lower())

# 4.4 Bots.
for token in [
    "pulse_bots", "pulse_bot_tokens", "pulse_bot_commands",
    "pulse_bot_chat_permissions", "pulse_bot_channel_permissions",
    "pulse_bot_updates", "pulse_bot_webhooks", "pulse_bot_webhook_queue",
    "pulse_enqueue_bot_group_membership_updates", "pulse_enqueue_bot_channel_membership_updates",
    "pulse_claim_bot_webhooks", "pulse_purge_old_bot_updates", "pulse_bot_api_windows",
    "pulse_consume_bot_api_limit", "pulse_purge_bot_api_windows",
]:
    check(f"bot SQL {token}", token in sql)
for method in ["getMe", "sendMessage", "sendChannelMessage", "getUpdates", "setWebhook", "deleteWebhook", "getWebhookInfo", "setMyCommands", "getMyCommands"]:
    check(f"Bot API method {method}", f'action === "{method}"' in bot_api)
check("webhook exact-host allowlist", "PULSE_BOT_WEBHOOK_HOST_ALLOWLIST" in bot_api and "isWebhookHostAllowed" in bot_api)
check("worker repeats allowlist and rejects redirects", "PULSE_BOT_WEBHOOK_HOST_ALLOWLIST" in webhook and 'redirect: "error"' in webhook)
check("webhook queue uses atomic lease", "for update skip locked" in sql.lower() and "claimed_at" in sql)
check("webhook ack marks update delivered", 'from("pulse_bot_updates").update({ delivered_at: deliveredAt })' in webhook)
check("bot commands and start message UI", "setBotStartMessage" in hub and "setBotCommands" in hub)
check("bot API rate limits enforced", "pulse_consume_bot_api_limit" in bot_api and "bot_rate_limited" in bot_api)
check("maintenance prunes bot API rate windows", "pulse_purge_bot_api_windows" in maintenance)

# 4.5 Mini Apps.
for token in ["pulse_mini_apps", "pulse_mini_app_launch_grants", "pulse_consume_mini_app_api_limit", "pulse_revoke_mini_app_launch", "pulse_purge_mini_app_artifacts"]:
    check(f"Mini App SQL {token}", token in sql)
check("Mini App explicit permissions dialog", "Разрешения Mini App" in hub and "Разрешить и открыть" in hub)
check("Unknown Mini App scopes block launch", 'app.permissions.all { it in setOf("basic_profile", "open_chat", "send_message") }' in hub)
check("Mini App exact Origin required", "!requestOrigin || requestOrigin.replace" in mini_api)
check("Mini App rate limit enforced", "pulse_consume_mini_app_api_limit" in mini_api and "mini_app_rate_limited" in mini_api)
check("Mini App grant is revoked on close", "revokeMiniAppLaunch" in hub)
check("WebView disables file/content access", "settings.allowFileAccess = false" in hub and "settings.allowContentAccess = false" in hub)
check("WebView restricts external resources", "shouldInterceptRequest" in hub and "Blocked by Mini App origin policy" in hub)
check("user Supabase session never passed to Mini App", "Supabase access/refresh tokens are never passed" in read("PLATFORM_FEATURES_4.52.0.md"))

# 4.6 Communities.
for token in [
    "pulse_communities", "pulse_community_members", "pulse_community_chats",
    "pulse_community_channels", "pulse_community_child_memberships",
    "pulse_discover_public_communities", "pulse_join_public_community",
    "pulse_list_community_children", "pulse_unlink_community_chat",
    "pulse_unlink_community_channel", "pulse_delete_community",
]:
    check(f"community SQL {token}", token in sql)
check("announcement channel kind", "is_announcement" in sql and "'announcement'" in sql)
check("community public discovery UI", "discoverPublicCommunities" in hub and "joinPublicCommunity" in hub)
check("community child unlink UI", "unlinkCommunityChild" in hub)
check("bot chat permission rejects missing admin role", "role_value is distinct from 'owner' and role_value is distinct from 'admin' then raise exception 'chat_admin_required'" in sql)
check("bot channel permission rejects missing admin role", "role_value is distinct from 'owner' and role_value is distinct from 'admin' then raise exception 'channel_admin_required'" in sql)
check("community admin checks reject NULL role", sql.count("actor_role is distinct from 'owner' and actor_role is distinct from 'admin'") >= 4)
check("community group linking rejects NULL chat role", "owner_role is distinct from 'owner' and owner_role is distinct from 'admin'" in sql)

# 4.7 Live location.
for token in ["pulse_live_location_sessions", "pulse_live_location_points", "pulse_start_live_location", "pulse_update_live_location", "pulse_stop_live_location", "pulse_list_live_locations", "pulse_purge_expired_live_locations"]:
    check(f"live-location SQL {token}", token in sql)
check("Realtime publication", "alter publication supabase_realtime add table public.pulse_live_location_points" in sql)
check("foreground location permission", "android.permission.FOREGROUND_SERVICE_LOCATION" in manifest)
check("foreground service declaration", ".location.LiveLocationService" in manifest)
check("foreground service notification", "startForeground" in service and "FOREGROUND_SERVICE_TYPE_LOCATION" in service)
check("live location updates are latest point only", "Only latest point per session" in read("PLATFORM_FEATURES_4.52.0.md"))
check("maintenance purges location sessions", "pulse_purge_expired_live_locations" in maintenance)

# 4.8 View once.
viewonce_sql = read("backend/migrations/20261227130000_offline_backup_viewonce_v2.sql")
check("view-once atomic per-user claim", "claim_view_once_message" in viewonce_sql and "view_once_already_opened" in viewonce_sql)
check("view-once short download lease", "interval '90 seconds'" in viewonce_sql)
check("view-once final cleanup waits for recipients", "complete_view_once_message" in sql and "message_view_once_receipts" in sql)
check("view-once queues Storage cleanup", "expired_media_cleanup" in sql)
check("view-once viewer sets secure window", "FLAG_SECURE" in main)
check("view-once viewer disables image cache", "CachePolicy.DISABLED" in main)
check("view-once close completes receipt", "completeViewOnceMessage" in main)
check("view-once limitations accurately documented", "external" in read("PLATFORM_FEATURES_4.52.0.md").lower() and "cannot be fully prevented" in read("PLATFORM_FEATURES_4.52.0.md"))

# Deployment / server hygiene.
check("maintenance cleans Mini App artifacts", "pulse_purge_mini_app_artifacts" in maintenance)
check("MFA migration remains in source", bool(mfa_sql))
check("new edge functions configured", "[functions.bot-api]" in read("backend/supabase/config.toml") and "[functions.mini-app-api]" in read("backend/supabase/config.toml"))
check("production acceptance boundaries are listed", "Not claimed as complete" in read("ACCEPTANCE_4.52.0.md"))

passed = sum(ok for _, ok in checks)
failed = len(checks) - passed
print(f"Pulse Messenger 4.52.0 static validation: {passed}/{len(checks)} PASS, {failed} FAIL")
for name, ok in checks:
    print(("PASS" if ok else "FAIL") + ": " + name)
sys.exit(1 if failed else 0)
