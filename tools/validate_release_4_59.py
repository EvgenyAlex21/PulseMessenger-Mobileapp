#!/usr/bin/env python3
"""Static source/consistency checks for Pulse Messenger 4.59.0.

This does not compile Kotlin, execute PostgreSQL, run Deno, or certify Android/OEM
runtime behaviour. Those require external toolchains and deployed services.
"""
from __future__ import annotations

import json
import re
import subprocess
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
checks: list[dict[str, object]] = []


def check(name: str, ok: bool, detail: str = "") -> None:
    checks.append({"name": name, "passed": bool(ok), "detail": detail})


def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


# Release identity and documentation.
build = read("app/build.gradle.kts")
check("version_name_4_59_0", 'versionName = "4.59.0"' in build)
check("version_code_90", re.search(r"versionCode\s*=\s*90\b", build) is not None)
for path in [
    "README.md", "CHANGELOG.md", "SCOPE_IMPLEMENTATION_4.59.0.md", "ACCEPTANCE_4.59.0.md",
    "RELEASE_VALIDATION_4.59.0.md", "REMAINING_ROADMAP_4.59.0.md", "DEPLOY_4.59.0.md", "tools/validate_release_4_59.py",
    "backend/migrations/20261228250000_live_route_clips_music_schedule.sql",
    "backend/migrations/20261228260000_media_creator_and_schedule_maturity.sql",
    "backend/supabase/functions/message-maintenance/index.ts",
    "app/src/main/java/com/pulse/messenger/music/PulseMusicService.kt",
    "app/src/main/java/com/pulse/messenger/music/OfflineMusicCache.kt",
    "app/src/main/java/com/pulse/messenger/location/LiveLocationSessionStore.kt",
]:
    check(f"artifact_exists:{path}", (ROOT / path).is_file())

# Live location: explicit route opt-in, 24h contract and encrypted service recovery.
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
platform = read("app/src/main/java/com/pulse/messenger/PlatformHubScreen.kt")
location_service = read("app/src/main/java/com/pulse/messenger/location/LiveLocationService.kt")
location_store = read("app/src/main/java/com/pulse/messenger/location/LiveLocationSessionStore.kt")
route_sql = read("backend/migrations/20261228250000_live_route_clips_music_schedule.sql")
for label, ok in [
    ("location_android_24h_durations", "durationMinutes !in setOf(15,30,60,120,240,480,720,1440)" in gateway),
    ("location_ui_24h_slider", "valueRange = 15f..1440f" in platform),
    ("location_ui_24h_quick_options", "listOf(15,30,60,120,240,480,720,1440)" in platform),
    ("location_route_toggle", 'Text("Сохранять маршрут"' in platform and "recordRoute = recordRoute" in platform),
    ("location_route_rpc", "pulse_list_live_location_route" in gateway),
    ("location_dual_gps_network", "LocationManager.GPS_PROVIDER" in location_service and "LocationManager.NETWORK_PROVIDER" in location_service),
    ("location_start_sticky", "return START_STICKY" in location_service),
    ("location_service_restore", "if (intent == null) stateStore.read()" in location_service),
    ("location_keystore_aes_gcm", 'Cipher.getInstance("AES/GCM/NoPadding")' in location_store and '"AndroidKeyStore"' in location_store),
    ("location_sql_24h_duration", "15,30,60,120,240,480,720,1440" in route_sql),
    ("location_sql_route_points", "pulse_live_location_route_points" in route_sql),
    ("location_sql_15s_sampling", "interval '15 seconds'" in route_sql),
    ("location_sql_6000_route_limit", "p_limit integer default 6000" in route_sql and "),6000)" in route_sql),
    ("location_retention_from_session_end", "Keep the complete route until 24h after the session expires" in route_sql),
    ("location_no_point_age_truncation", "where recorded_at<now()-interval '24 hours'" not in route_sql),
    ("location_e2e_guard", "live_location_disabled_for_e2e_chat" in route_sql),
]:
    check(label, ok)

# Stickers / GIF: bounded trim and square video export.
stickers = read("app/src/main/java/com/pulse/messenger/StickerComponents.kt")
preparation = read("app/src/main/java/com/pulse/messenger/media/MediaPreparation.kt")
for label, ok in [
    ("sticker_video_trim_range", "RangeSlider(" in stickers and "animationRange" in stickers),
    ("sticker_trim_1_to_8_seconds", "<= 8000f" in stickers and ">= 1000f" in stickers),
    ("sticker_square_export", "squareSticker = true" in stickers),
    ("sticker_h264_aac_export", "MimeTypes.VIDEO_H264" in preparation and "MimeTypes.AUDIO_AAC" in preparation),
    ("sticker_tenor_edge_key_dependency", "TENOR_API_KEY" in read("backend/supabase/functions/tenor-search/index.ts") if (ROOT / "backend/supabase/functions/tenor-search/index.ts").exists() else any("TENOR_API_KEY" in p.read_text(encoding="utf-8", errors="ignore") for p in (ROOT / "backend/supabase/functions").rglob("*.ts"))),
]:
    check(label, ok)

# Short clips: telemetry, non-looping viewer, creator analytics and stable cursor.
feed = read("app/src/main/java/com/pulse/messenger/SocialFeedScreen.kt")
clip_sql = read("backend/migrations/20261228260000_media_creator_and_schedule_maturity.sql")
for label, ok in [
    ("clip_watch_rpc_client", "recordSocialClipWatch" in gateway and "record_social_clip_watch" in gateway),
    ("clip_watch_player_callback", "onWatch = { postId" in feed and "watchedMs" in feed),
    ("clip_player_no_repeat_one", "A clip must reach STATE_ENDED" in feed and "repeatMode = Player.REPEAT_MODE_OFF" in feed),
    ("clip_watch_table", "create table if not exists public.social_clip_watch_events" in route_sql),
    ("clip_watch_session_dedupe", "p_watch_session_id uuid" in clip_sql and "watch_session_id uuid" in clip_sql and "primary key(post_id,viewer_id,watch_date,watch_session_id)" in clip_sql),
    ("clip_watch_client_session", "val watchSessionId = remember(post.id)" in feed and '"p_watch_session_id", watchSessionId' in gateway),
    ("clip_skips_only_after_visible_play", "startedViewing && duration > 0L" in feed),
    ("clip_completion_on_natural_end", "playbackState == Player.STATE_ENDED" in feed and "completionReported = true" in feed),
    ("clip_watch_session_stable_id", "UUID.randomUUID().toString()" in feed and "remember(post.id)" in feed),
    ("clip_watch_security_rpc", "public.can_view_social_post(p_post_id,auth.uid())" in route_sql),
    ("clip_recommendation_heuristic", "list_social_recommended_clips_v3" in clip_sql and "avg_watch_ratio" in clip_sql and "least(s.skips,4)" in clip_sql),
    ("clip_creator_insights", "list_social_clip_creator_insights" in clip_sql and "p.author_id=auth.uid()" in clip_sql),
    ("clip_caption_edit", "update_own_social_clip" in clip_sql and "gateway.updateOwnSocialClip" in feed),
    ("clip_composite_cursor_sql", "p_before_id uuid default null" in clip_sql and "p.created_at=p_before and p_before_id is not null and p.id<p_before_id" in clip_sql),
    ("clip_composite_cursor_client", '"p_before_id", beforeId' in gateway and "beforeId = cursorClip.id" in feed),
]:
    check(label, ok)

# Music: background MediaSessionService and private streamed offline files.
music = read("app/src/main/java/com/pulse/messenger/music/MusicLibraryScreen.kt")
music_service = read("app/src/main/java/com/pulse/messenger/music/PulseMusicService.kt")
music_cache = read("app/src/main/java/com/pulse/messenger/music/OfflineMusicCache.kt")
manifest = read("app/src/main/AndroidManifest.xml")
for label, ok in [
    ("music_media3_session_dependency", 'implementation("androidx.media3:media3-session:1.11.1")' in build),
    ("music_manifest_service", 'android:name=".music.PulseMusicService"' in manifest and "MediaSessionService" in manifest),
    ("music_media_playback_permission", "FOREGROUND_SERVICE_MEDIA_PLAYBACK" in manifest),
    ("music_service_owns_exoplayer", "ExoPlayer.Builder(this)" in music_service and "MediaSession.Builder(this, exoPlayer)" in music_service),
    ("music_service_releases_resources", "mediaSession?.release()" in music_service and "player?.release()" in music_service),
    ("music_screen_releases_only_controller", "MediaController.releaseFuture(controllerFuture)" in music and "activePlayer.setMediaItems" in music),
    ("music_media_controller_client", "MediaController.Builder" in music and "SessionToken" in music),
    ("music_offline_app_private_path", "noBackupFilesDir" in music_cache),
    ("music_offline_cache_hash_filename", "MessageDigest.getInstance(\"SHA-256\")" in music_cache),
    ("music_offline_stream_download", "downloadMusicTrackToFile" in gateway and "byteStream()" in gateway),
    ("music_offline_signed_url_host_guard", "media.host != base.host" in gateway and "/storage/v1/object/sign/pulse-music/" in gateway),
    ("music_offline_100mb_limit", "100L * 1024L * 1024L" in gateway),
    ("music_offline_2gb_ui_limit", "2L * 1024L * 1024L * 1024L" in music),
]:
    check(label, ok)

# Cloud scheduled messages: server RPCs, E2E fail-closed, and maintenance.
schedule_ui = read("app/src/main/java/com/pulse/messenger/scheduling/ScheduledMessagesDialog.kt")
schedule_sql_a = read("backend/migrations/20261228250000_live_route_clips_music_schedule.sql")
schedule_sql_b = read("backend/migrations/20261228260000_media_creator_and_schedule_maturity.sql")
maintenance = read("backend/supabase/functions/message-maintenance/index.ts")
for label, ok in [
    ("schedule_cloud_default_mode", "mutableStateOf(true)" in schedule_ui and "Облачное расписание" in schedule_ui),
    ("schedule_local_encrypted_fallback", "ScheduledMessageScheduler.schedule" in schedule_ui and "Локальная очередь" in schedule_ui),
    ("schedule_cloud_create_rpc", "pulse_schedule_plaintext_message" in gateway and "scheduleCloudMessage" in gateway),
    ("schedule_cloud_list", "listCloudScheduledMessages" in gateway and "rest/v1/scheduled_messages" in gateway),
    ("schedule_cloud_reschedule", "pulse_reschedule_cloud_scheduled_message" in schedule_sql_b),
    ("schedule_cloud_cancel_wipes_body", "status='cancelled',message_body=null" in schedule_sql_b),
    ("schedule_plaintext_warns_user", "текст временно хранится на сервере" in schedule_ui),
    ("schedule_server_e2e_trigger", "reject_server_stored_schedule_in_e2e" in schedule_sql_b),
    ("schedule_e2e_activation_cancels", "cancel_cloud_schedules_when_e2e_activates" in schedule_sql_b and "message_body=null" in schedule_sql_b),
    ("schedule_terminal_body_cleared", '"sent", "cancelled", "failed", "expired"' in maintenance and "update.message_body = null" in maintenance),
    ("schedule_edge_membership_check", 'from("chat_members")' in maintenance and 'from("pulse_e2e_conversations")' in maintenance),
    ("schedule_edge_delivers_server_stored", 'row.crypto_protocol === "SERVER_STORED"' in maintenance and "deliverServerStoredScheduled" in maintenance),
    ("schedule_edge_secret_gate", "PULSE_MAINTENANCE_SECRET" in maintenance and "x-pulse-maintenance-secret" in maintenance),
    ("schedule_sql_terminal_constraint", "status in ('sent','cancelled','failed','expired') and message_body is null" in schedule_sql_b),
]:
    check(label, ok)

# Structural sanity for migrations and manifest. This is intentionally not called SQL parsing.
for migration in [
    "backend/migrations/20261228250000_live_route_clips_music_schedule.sql",
    "backend/migrations/20261228260000_media_creator_and_schedule_maturity.sql",
]:
    source = read(migration)
    check(f"sql_transaction_shape:{migration}", source.strip().lower().startswith("--") and "begin;" in source.lower() and source.rstrip().lower().endswith("commit;"))
    check(f"sql_dollar_quote_pairs:{migration}", source.count("$$") % 2 == 0)

try:
    ET.parse(ROOT / "app/src/main/AndroidManifest.xml")
    check("android_manifest_xml_parse", True)
except ET.ParseError as exc:
    check("android_manifest_xml_parse", False, str(exc))

passed = sum(1 for item in checks if item["passed"])
result = {
    "version": "4.59.0",
    "version_code": 90,
    "checked_at_utc": datetime.now(timezone.utc).isoformat(),
    "passed": passed,
    "failed": len(checks) - passed,
    "total": len(checks),
    "scope": "static source consistency only; not Android compilation, PostgreSQL execution, Deno runtime, or device acceptance",
    "checks": checks,
}
out = ROOT / "STATIC_VALIDATION_4.59.0.json"
out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(json.dumps({k: result[k] for k in ("version", "passed", "failed", "total", "scope")}, ensure_ascii=False))
for item in checks:
    if not item["passed"]:
        print("FAIL:", item["name"], item["detail"])
raise SystemExit(0 if result["failed"] == 0 else 1)
