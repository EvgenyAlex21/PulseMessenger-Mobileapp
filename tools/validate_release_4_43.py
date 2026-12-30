#!/usr/bin/env python3
"""Static source contract checks for Pulse Messenger 4.43.0."""
from pathlib import Path
import json
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
checks = []

def check(name: str, ok: bool, detail: str = ""):
    checks.append({"name": name, "passed": bool(ok), "detail": detail})


def read(path: str) -> str:
    p = ROOT / path
    return p.read_text(encoding="utf-8") if p.exists() else ""

build = read("app/build.gradle.kts")
migration = read("backend/migrations/20261227090000_stories_stickers_v2.sql")
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
story_ui = read("app/src/main/java/com/pulse/messenger/StoriesComponents.kt")
sticker_ui = read("app/src/main/java/com/pulse/messenger/StickerComponents.kt")
policy = read("app/src/main/java/com/pulse/messenger/data/StoriesStickersPolicies.kt")
feed = read("app/src/main/java/com/pulse/messenger/SocialFeedScreen.kt")
main = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
models = read("app/src/main/java/com/pulse/messenger/data/MessengerModels.kt")

check("versionName 4.43.0", 'versionName = "4.43.0"' in build)
check("versionCode 74", re.search(r"versionCode\s*=\s*74\b", build) is not None)
check("Coil GIF decoder dependency", 'coil-gif:2.7.0' in build)

for token in [
    "create_story_v2", "can_view_social_story", "mark_story_viewed", "reply_to_story",
    "toggle_story_reaction", "list_story_replies", "list_story_viewers", "list_my_story_archive",
    "archive_my_story", "republish_archived_story", "set_story_close_friend", "list_story_close_friends",
    "social_story_close_friends", "social_story_replies", "social_story_reactions"
]:
    check(f"story backend contract: {token}", token in migration)
for token in ["public", "friends", "close_friends", "selected", "excluded_user_ids", "selected_user_ids"]:
    check(f"story audience support: {token}", token in migration)
for token in ["image/jpeg", "video/mp4", "video/webm", "audio/mp4", "audio/aac", "audio/mpeg", "audio/ogg", "audio/wav", "audio/3gpp"]:
    check(f"story media MIME: {token}", token in migration)
check("stories Storage private", re.search(r"values\('pulse-stories','pulse-stories',false", migration) is not None)
check("stories signed URL Storage policy", "social_stories_storage_read_v2" in migration and "social_story_storage_read_allowed(name)" in migration)
check("story block check", "public.user_blocks" in migration)
check("story expiry check", "expires_at>now()" in migration)
check("story author does not self-count", "author_id=auth.uid()) then return true" in migration)
check("story reaction replace/toggle semantics", "elsif found then" in migration and "set reaction=p_reaction" in migration)
check("story notification triggers", "trg_notify_social_story_reply" in migration and "trg_notify_social_story_reaction" in migration)

for token in [
    "create_sticker_pack", "register_sticker", "list_sticker_catalog", "list_stickers_for_pack",
    "set_sticker_pack_installed", "set_sticker_favorite", "record_sticker_used", "list_my_sticker_state",
    "get_sticker_media", "get_sendable_sticker", "sticker_pack_installs", "sticker_favorites", "sticker_recent"
]:
    check(f"sticker backend contract: {token}", token in migration)
for token in ["image/webp", "image/png", "image/jpeg", "image/gif", "image/webm", "video/webm", "video/mp4"]:
    check(f"sticker MIME: {token}", token in migration)
check("sticker Storage private", re.search(r"values\('pulse-stickers','pulse-stickers',false", migration) is not None)
check("sticker pack creator upload policy", "pulse_stickers_upload_creator" in migration)
check("sticker favorites sync table", "create table if not exists public.sticker_favorites" in migration)
check("sticker recent sync table", "create table if not exists public.sticker_recent" in migration)
check("sticker installs sync table", "create table if not exists public.sticker_pack_installs" in migration)
check("E2E asset send gating", 'get_sendable_sticker' in gateway and 'isE2EChatActive' in gateway)

for token in ["MediaRecorder", "RequestPermission", "video/", "audio/", "StoryComposerDialog", "StoryViewerDialog", "StoryArchiveDialog", "detectDragGestures"]:
    check(f"story UI: {token}", token in story_ui or token in feed)
check("story overlay payload is persisted", 'put("strokes"' in story_ui and 'put("text"' in story_ui and "overlay_data" in gateway)
check("story multiple text layers", "textLayers" in story_ui and "textLayers.size < 5" in story_ui)
check("story custom public-pack sticker overlays", "customStickerIds" in story_ui and "StoryCustomSticker(gateway,session,id)" in story_ui)
check("story multiple emoji overlays", "emojiLayers" in story_ui and "emojiLayers.size < 7" in story_ui)
for token in ["OpenDocument", "GifDecoder", "StickerVideo", "StickerMessageAsset", '"Каталог"', '"Недавние"', '"Избранное"']:
    check(f"sticker UI: {token}", token in sticker_ui)
check("sticker catalog endpoint wired", "list_sticker_catalog" in gateway)
check("story editor wired into feed", "StoryComposerDialog(" in feed)
check("story viewer wired into feed", "StoryViewerDialog(" in feed)
check("story archive wired into feed", "StoryArchiveDialog(" in feed)
check("sticker picker wired into chat", "StickerPickerDialog(" in main)
check("sticker identifier in message model", "stickerId: String? = null" in models)
check("story upload uses long-timeout media client", "mediaUploadClient.newCall(uploadRequest)" in gateway[gateway.find("suspend fun createStoryMedia"):gateway.find("suspend fun markStoryViewed")])
check("pure policy source", "object StoryMediaPolicy" in policy and "object StickerAssetPolicy" in policy)
check("unit tests added", (ROOT / "app/src/test/java/com/pulse/messenger/data/StoriesStickersPoliciesTest.kt").exists())

for path in [
    "STORIES_STICKERS_4.43.0.md", "ACCEPTANCE_4.43.0.md", "RELEASE_VALIDATION_4.43.0.md",
    "REMAINING_ROADMAP_4.43.0.md", "backend/tests/stories_stickers_4_43_acceptance.md"
]:
    check(f"documentation exists: {path}", (ROOT / path).exists())

passed = sum(1 for c in checks if c["passed"])
result = {
    "version": "4.43.0",
    "versionCode": 74,
    "passed": passed,
    "failed": len(checks) - passed,
    "total": len(checks),
    "checks": checks,
}
out = ROOT / "STATIC_VALIDATION_4.43.0.json"
out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"Static validation: {passed}/{len(checks)} PASS")
for c in checks:
    if not c["passed"]:
        print("FAIL:", c["name"], c["detail"])
sys.exit(0 if passed == len(checks) else 1)
