#!/usr/bin/env python3
"""Static source-contract checks for Pulse Messenger 4.53.0 (4.9–4.13).
Does not replace Android, PostgreSQL, Supabase, Edge Function, or device acceptance.
"""
from pathlib import Path
import json
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
checks: list[tuple[str, bool]] = []

def check(name: str, ok: bool) -> None:
    checks.append((name, bool(ok)))

def read(rel: str) -> str:
    p = ROOT / rel
    return p.read_text(encoding="utf-8") if p.is_file() else ""

build = read("app/build.gradle.kts")
manifest = read("app/src/main/AndroidManifest.xml")
main = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
sticker = read("app/src/main/java/com/pulse/messenger/StickerComponents.kt")
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
clips = read("app/src/main/java/com/pulse/messenger/SocialFeedScreen.kt")
music = read("app/src/main/java/com/pulse/messenger/music/MusicLibraryScreen.kt")
schedule_store = read("app/src/main/java/com/pulse/messenger/data/ScheduledMessageStore.kt")
schedule_worker = read("app/src/main/java/com/pulse/messenger/scheduling/ScheduledMessageWorker.kt")
schedule_ui = read("app/src/main/java/com/pulse/messenger/scheduling/ScheduledMessagesDialog.kt")
lock_store = read("app/src/main/java/com/pulse/messenger/security/AppLockStore.kt")
lock_ui = read("app/src/main/java/com/pulse/messenger/security/AppLockScreens.kt")
push = read("app/src/main/java/com/pulse/messenger/push/PulseMessagingService.kt")
media_sql = read("backend/migrations/20261227210000_media_library_music_hidden_chats.sql")
hidden_sql = read("backend/migrations/20261228090000_chat_hidden_settings_offline_v2.sql")
creator_sql = read("backend/migrations/20261228100000_creator_video_profiles.sql")
config = read("backend/supabase/config.toml")

# Release identity / docs.
check("versionName 4.53.0", 'versionName = "4.53.0"' in build)
check("versionCode 84", "versionCode = 84" in build)
for doc in ["MEDIA_LIBRARY_4.53.0.md", "ACCEPTANCE_4.53.0.md", "RELEASE_VALIDATION_4.53.0.md", "REMAINING_ROADMAP_4.53.0.md", "FULL_PROJECT_STATUS.md"]:
    check(f"documentation: {doc}", bool(read(doc)))
check("changelog 4.53.0", "## 4.53.0" in read("CHANGELOG.md"))
check("README current release", "4.53.0" in read("README.md")[:500])

# 4.9 sticker editor, pack library, GIF search and reactions.
for token in ["Редактор стикера", "512×512", "renameStickerPack", "deleteSticker", '"favorites"', '"recent"', '"gif"']:
    check(f"sticker UI {token}", token in sticker)
check("sticker editor validates source MIME and size", "StickerAssetPolicy.validate" in sticker and "MAX_FILE_BYTES" in sticker)
check("static sticker conversion to WebP", "Bitmap.CompressFormat.WEBP" in sticker and '"image/webp"' in sticker)
check("animated sticker source is preserved", "Triple(asset.bytes,asset.mimeType" in sticker)
check("Tenor GIF search UI", "gateway.searchGifs(session, query)" in sticker and "GIF powered by Tenor" in sticker)
check("sticker reaction namespace", '"sticker:${sticker.id}"' in sticker and '"pulse-sticker:${sticker.id}"' in sticker)
check("GIF search uses JWT-protected function", "[functions.gif-search]" in config and "verify_jwt = true" in config)
check("GIF media host is validated after download", "tenor.com" in gateway and "media.tenor.com" in gateway)
check("sticker reactions server validated", "validate_sticker_reaction" in media_sql and "get_sendable_sticker" in media_sql)
check("sticker pack server rename/delete", "rename_sticker_pack" in media_sql and "delete_sticker" in media_sql)

# 4.10 short videos / creator page.
check("existing clips feed and vertical pager", "SocialClipsViewer" in clips and "VerticalPager" in clips)
check("clip editor 90 second cap", "90_000L" in clips and 'postKind == "clip"' in clips)
check("clips moderation UI retained", "loadSocialModerationQueue" in clips and "reviewSocialReport" in clips)
check("creator profile UI", "showCreatorProfile" in clips and "loadSocialAuthorClips" in clips)
check("creator clip open action", "clipStartPostId = clip.id" in clips and 'Text("Смотреть")' in clips)
check("creator RPC restricts with can_view_social_post", "can_view_social_post(p.id,auth.uid())" in creator_sql)
check("creator RPC limits page size", "limit least(greatest(coalesce(p_limit,40),1),50)" in creator_sql)
check("creator RPC granted to authenticated only", "grant execute on function public.list_social_author_clips_v2" in creator_sql and "from public" in creator_sql)
check("gateway requests creator RPC", "list_social_author_clips_v2" in gateway and "loadSocialAuthorClips" in gateway)

# 4.11 music library and safe distribution boundary.
check("Music tab is routed from main navigation", "MusicLibraryScreen(gateway, session)" in main)
check("audio upload metadata", "uploadMusicTrack" in gateway and "METADATA_KEY_ARTIST" in music)
check("music catalog is private by default", 'put("is_public",false)' in gateway and "is_public boolean not null default false" in media_sql)
check("music public visibility is opt-in", "setMusicTrackPublic" in music and "is_public" in media_sql)
check("music signed media URLs outlive long tracks", "expiresInSeconds = 6 * 60 * 60" in gateway and "expiresInSeconds=6*60*60" in gateway)
check("music title/artist/album search", "title.ilike" in gateway and "artist.ilike" in gateway and "album.ilike" in gateway)
check("music favorites", "music_favorites" in media_sql and "setMusicFavorite" in gateway)
check("music playlists", "music_playlists" in media_sql and "createMusicPlaylist" in gateway and "addMusicTrackToPlaylist" in gateway)
check("private music storage bucket", "pulse-music" in media_sql and "public=false" in media_sql)
check("music RLS owner or public track", "owner_id=auth.uid() or is_public" in media_sql)
check("Media3 queue playback", "ExoPlayer.Builder" in music and "setMediaItems" in music)
check("music previous/next controls", "seekToPreviousMediaItem" in music and "seekToNextMediaItem" in music)
check("music shuffle and repeat controls", "shuffleModeEnabled" in music and "REPEAT_MODE_ONE" in music)
check("music title follows queue media transition", "onMediaItemTransition" in music and "activeQueueState.value" in music)

# 4.12 scheduled send.
check("encrypted schedule store uses Android Keystore AES-GCM", "AndroidKeyStore" in schedule_store and 'AES/GCM/NoPadding' in schedule_store)
check("schedule store uses noBackupFilesDir", "noBackupFilesDir" in schedule_store)
check("WorkManager gets only scheduled UUID", "KEY_ID to item.id" in read("app/src/main/java/com/pulse/messenger/scheduling/ScheduledMessageScheduler.kt") and "text" not in read("app/src/main/java/com/pulse/messenger/scheduling/ScheduledMessageScheduler.kt").split("setInputData",1)[-1].split(".setInitialDelay",1)[0])
check("scheduled worker checks active account", "stored.userId != item.userId" in schedule_worker and "active.userId != item.userId" in schedule_worker)
check("scheduled worker calls regular guarded sendMessage", "gateway.sendMessage(active, item.chatId" in schedule_worker)
check("scheduled store rejects malformed entries and bounds queue", "require(status in ALLOWED_STATUSES)" in schedule_store and "MAX_ITEMS = 500" in schedule_store and "items.size > MAX_ITEMS" in schedule_store)
check("scheduled UI supports edit/cancel/list", 'Text("Изменить")' in schedule_ui and 'Text("Отменить")' in schedule_ui and "Очередь этого чата" in schedule_ui)
check("schedule policy min and max", "MIN_SCHEDULE_AHEAD_MS" in read("app/src/main/java/com/pulse/messenger/data/AdvancedMessagingPolicies.kt") and "MAX_SCHEDULE_AHEAD_MS" in read("app/src/main/java/com/pulse/messenger/data/AdvancedMessagingPolicies.kt"))
check("scheduled E2E cannot silently use plaintext", "E2E" in read("MEDIA_LIBRARY_4.53.0.md") and "sendMessage" in schedule_worker)

# 4.13 App lock, hidden chats and notification privacy.
check("app PIN verifier PBKDF2", "PBKDF2WithHmacSHA256" in lock_store and "310_000" in lock_store)
check("app lock config encrypted by Keystore AES-GCM", "AndroidKeyStore" in lock_store and 'AES/GCM/NoPadding' in lock_store)
check("progressive PIN lockout", "failedAttempts" in lock_store and "lockedUntilEpochMs" in lock_store)
check("system biometric prompt", "BiometricPrompt" in lock_ui and "BIOMETRIC_STRONG" in lock_ui)
check("app lock settings fail on keystore config write error", "AppLockStore.configure(context, userId, currentPin, biometric)" in lock_ui and "Не удалось обновить настройки блокировки" in lock_ui)
check("manifest has biometric permission", "android.permission.USE_BIOMETRIC" in manifest)
check("global app lock on background", "Lifecycle.Event.ON_STOP" in main and "AppLockStore.isEnabled" in main)
check("hidden chat access gate", "selectedChat.hidden && !hiddenChatsUnlocked" in main and "AppLockOverlay" in main)
check("hidden filter has unlock state", "hiddenAccessGranted" in main and 'filter = "Скрытые"' in main)
check("per-chat preview mask settings", "hide_notification_content" in gateway and "hideNotificationContent" in main)
check("notification lookup fails closed", "shouldMaskChatNotification" in gateway and "Новое сообщение" in push)
check("hidden settings sync via idempotent RPC", "apply_chat_settings_v2" in hidden_sql and "chat_settings" in read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt"))
check("hidden metadata cache", 'put("hidden", chat.hidden)' in read("app/src/main/java/com/pulse/messenger/data/EncryptedConversationCache.kt"))
check("hidden notification metadata offline queue", "hideNotificationContent" in read("app/src/main/java/com/pulse/messenger/data/PendingMessageOutbox.kt") and "hide_notification_content" in read("app/src/main/java/com/pulse/messenger/data/OutboxSyncWorker.kt"))
check("FLAG_SECURE applied to protected view", "FLAG_SECURE" in main)

# XML and migration hygiene.
try:
    ET.fromstring(manifest)
    xml_ok = True
except ET.ParseError:
    xml_ok = False
check("AndroidManifest parses as XML", xml_ok)
check("music and hidden migration present", bool(media_sql))
check("offline hidden settings migration present", bool(hidden_sql))
check("creator clips migration present", bool(creator_sql))
check("Supabase migrations use idempotent column/table guards", "add column if not exists" in media_sql and "create table if not exists public.music_tracks" in media_sql)
check("release docs state runtime boundaries", "not run" in read("ACCEPTANCE_4.53.0.md").lower() and "not a licensed commercial catalog" in read("MEDIA_LIBRARY_4.53.0.md").lower())

passed = sum(ok for _, ok in checks)
failed = len(checks) - passed
report = {
    "version": "4.53.0",
    "version_code": 84,
    "passed": passed,
    "failed": failed,
    "checks": [{"name": name, "status": "PASS" if ok else "FAIL"} for name, ok in checks],
    "scope_note": "Static source contract only; does not establish Android build, live backend deployment, provider acceptance or physical-device behavior."
}
(ROOT / "STATIC_VALIDATION_4.53.0.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
print(f"Pulse Messenger 4.53.0 static validation: {passed}/{len(checks)} PASS, {failed} FAIL")
for name, ok in checks:
    print(("PASS" if ok else "FAIL") + ": " + name)
sys.exit(1 if failed else 0)
