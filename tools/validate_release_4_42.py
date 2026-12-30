#!/usr/bin/env python3
"""Static source-contract checks for Pulse Messenger 4.42.0 Social Feed v2.
This intentionally does not claim to compile Android or execute PostgreSQL.
"""
from __future__ import annotations
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
checks: list[tuple[str, bool, str]] = []

def check(name: str, condition: bool, detail: str = "") -> None:
    checks.append((name, bool(condition), detail))

def read(rel: str) -> str:
    p = ROOT / rel
    return p.read_text(encoding="utf-8") if p.exists() else ""

gradle = read("app/build.gradle.kts")
screen = read("app/src/main/java/com/pulse/messenger/SocialFeedScreen.kt")
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
media = read("app/src/main/java/com/pulse/messenger/media/MediaPreparation.kt")
policy = read("app/src/main/java/com/pulse/messenger/data/SocialFeedPolicies.kt")
tests = read("app/src/test/java/com/pulse/messenger/data/SocialFeedPoliciesTest.kt")
sql = read("backend/migrations/20261226230000_social_feed_v2.sql")
setup = read("backend/SETUP.md")
readme = read("README.md")
changelog = read("CHANGELOG.md")
feature_doc = read("SOCIAL_FEED_4.42.0.md")
acceptance = read("ACCEPTANCE_4.42.0.md")
roadmap = read("REMAINING_ROADMAP_4.42.0.md")

# Release identity and project composition.
check("Android versionName 4.42.0", 'versionName = "4.42.0"' in gradle)
check("Android versionCode 73", "versionCode = 73" in gradle)
check("Main social screen exists", bool(screen))
check("Media processing module exists", bool(media))
check("Social policy module exists", bool(policy))
check("Social SQL migration exists", bool(sql))
check("Release docs exist", all(x for x in [readme, changelog, setup, feature_doc, acceptance, roadmap]))
check("Legacy social UI removed", "SocialFeedScreenLegacy" not in read("app/src/main/java/com/pulse/messenger/MainActivity.kt"))
check("Legacy Android social-feed methods removed", not any(x in screen + gateway for x in ["loadSocialFeed(session", "createSocialPost(session", "createSocialPostWithImage("]))

# Video and local editing.
for name, token in [
    ("Video picker", 'GetContent()) { uri: Uri?'),
    ("Video trim editor", "videoTrimStart"),
    ("Normal video duration cap", "15 * 60 * 1000L"),
    ("Short clip duration cap", "90_000L"),
    ("Server video duration validation", "not between 1000 and 900000"),
    ("MP4-only short clips", 'mimeType.equals("video/mp4", ignoreCase = true)'),
    ("H.264 output", "MimeTypes.VIDEO_H264"),
    ("AAC output", "MimeTypes.AUDIO_AAC"),
    ("Media3 Transformer", "Transformer.Builder(context)"),
    ("Real 9:16 crop export", "Presentation.createForAspectRatio(9f / 16f, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)"),
    ("Vertical clip player layout", "RESIZE_MODE_ZOOM"),
    ("Full-screen vertical pager", "VerticalPager("),
    ("Pager with stable clip keys", "key = { index -> posts[index].id }"),
    ("Autoplay active clip", "if (active)"),
    ("Pause inactive clip", "player.pause()"),
    ("No original-file overwrite", "Original picker files are never modified"),
]:
    check(name, token in (screen + media + policy + sql))

# Photo editor.
for name, token in [
    ("Photo rotation", "rotationDegrees"),
    ("Square crop", '"square"'),
    ("4:5 crop", '"portrait"'),
    ("Brightness processing", "safeBrightness"),
    ("Contrast processing", "safeContrast"),
    ("Image scaling cap", "maxDimension = 2048"),
    ("JPEG compression", "Bitmap.CompressFormat.JPEG"),
    ("Multiple photo selection", "OpenMultipleDocuments()"),
]:
    check(name, token in (screen + media + policy + sql))

# Publication, tags, recommendation and sharing.
for name, token in [
    ("Hashtag extraction trigger", "refresh_social_post_hashtags"),
    ("Hashtag trending RPC", "list_social_trending_hashtags"),
    ("Hashtag selection filter", "selectedHashtag"),
    ("Recommended feed mode", '"recommended"'),
    ("Freshness-weighted ranking", "recommendationScore"),
    ("Repost reference column", "repost_of uuid references"),
    ("Repost flow", "repostTarget"),
    ("Quote flow", "onQuote"),
    ("External Android Sharesheet", "Intent.createChooser"),
    ("Share event RPC", "record_social_post_share"),
    ("Media-only post support", "v_body='' and v_count=0 and p_repost_of is null"),
    ("Pure repost support in client", "clean.isBlank() && media.isEmpty() && repostOfId == null"),
]:
    check(name, token in (screen + gateway + sql + policy))

# Privacy and server-authoritative filtering.
for name, token in [
    ("Public audience", "'public'"),
    ("Friends-only audience", "'friends'"),
    ("Only-me audience", "'only_me'"),
    ("Explicit exclusion list", "excluded_user_ids"),
    ("Exclusions limited to accepted friends", "social_are_friends(auth.uid(),x)"),
    ("Bidirectional block check", "b.blocker_id=p.author_id"),
    ("Moderation visibility filter", "p.moderation_status='visible'"),
    ("Server-side visibility helper", "can_view_social_post"),
    ("Feed RPC checks visibility", "public.can_view_social_post(p.id,auth.uid())"),
    ("Comments RPC checks visibility", "public.can_view_social_post(p_post_id,auth.uid())"),
    ("Likes RPC checks visibility", "public.can_view_social_post(p_post_id,auth.uid())"),
    ("Search RPC checks visibility", "public.can_view_social_post(sp.id,auth.uid())"),
    ("Private new media bucket", "'pulse-social-media-v2','pulse-social-media-v2',false"),
    ("Legacy bucket is private", "update storage.buckets set public=false where id='pulse-social-media'"),
    ("Private media signed URL flow", "createSocialMediaSignedUrls"),
    ("Storage RLS uses boolean path helper", "public.can_view_social_media_path(name)"),
    ("Path helper is security definer", "create or replace function public.can_view_social_media_path"),
    ("Signed URL TTL 15 minutes", 'put("expiresIn", 900)'),
    ("Only own new media upload path", "(storage.foldername(name))[1]=auth.uid()::text"),
    ("Object metadata verified before insert", "so.bucket_id='pulse-social-media-v2'"),
    ("Legacy feed RPC disabled", "revoke all on function public.list_social_feed() from public,authenticated"),
    ("Legacy create RPC disabled", "revoke all on function public.create_social_post(text) from public,authenticated"),
]:
    check(name, token in (screen + gateway + sql))

# Reports, moderators, analytics.
for name, token in [
    ("Report reason validation", "sexual_content"),
    ("Report rate limit", ">=10 then"),
    ("Moderator registry", "public.social_moderators"),
    ("Moderation action audit", "social_moderation_actions"),
    ("Dismiss report", "dismiss_report"),
    ("Limit post", "limit_post"),
    ("Remove post", "remove_post"),
    ("Restore post", "restore_post"),
    ("Report UI", "Пожаловаться на публикацию"),
    ("Moderation queue UI", "Очередь модерации"),
    ("Impression recording when list item visible", "snapshotFlow"),
    ("Daily unique impression dedup", "primary key(post_id,viewer_id,view_date)"),
    ("Author analytics RPC", "get_my_social_analytics"),
    ("30-day analytics", "current_date-29"),
    ("Post analytics top posts", "'top_posts'"),
    ("Author analytics UI", "Аналитика автора"),
]:
    check(name, token in (screen + gateway + sql))

# Tests / operational documentation.
check("Policy unit test source added", bool(tests) and "class SocialFeedPoliciesTest" in tests)
check("Clip constraints tested", "clipsRequireOneMp4" in tests)
check("Hashtag normalization tested", "hashtagNormalizationIsStableAndBounded" in tests)
check("Privacy policy tested", "privacyRulesApplyExclusionsAndBlocksBeforeAudience" in tests)
check("Recommendation order tested", "recommendationsRewardFreshEngagement" in tests)
check("Migration order documented", "20261226230000_social_feed_v2.sql" in setup)
check("Legacy client rollout warning documented", "обновите **все** Android-клиенты до 4.42.0" in setup)
check("Moderator onboarding documented", "social_moderators" in setup)
check("Limitations documented", "анонимные" in feature_doc.lower() and "полноэкранный" in feature_doc.lower())
check("Staging acceptance includes negative privacy cases", "исключ" in acceptance.lower() and "блок" in acceptance.lower())
check("Roadmap lists remaining work", len(roadmap) > 500)

# Basic migration integrity checks (not a PostgreSQL parser).
check("Migration begins transaction", sql.lstrip().startswith("--") and "begin;" in sql.lower())
check("Migration commits transaction", sql.rstrip().lower().endswith("commit;"))
check("Dollar quote delimiters are paired", sql.count("$$") % 2 == 0)
check("No embedded service-role key in Android source", "SUPABASE_SERVICE_ROLE_KEY" not in (screen + gateway) and "sb_secret_" not in (screen + gateway))

failed = [x for x in checks if not x[1]]
report = {
    "versionName": "4.42.0",
    "versionCode": 73,
    "checkType": "static_source_contracts_only",
    "passed": len(checks) - len(failed),
    "failed": len(failed),
    "checks": [{"name": n, "status": "PASS" if ok else "FAIL", "detail": d} for n, ok, d in checks],
    "limitations": [
        "This validator does not compile the Android app.",
        "JUnit/instrumentation tests were not run.",
        "PostgreSQL migration and Storage RLS were not executed against staging.",
        "Media3 export and playback require real-device acceptance."
    ]
}
(ROOT / "STATIC_VALIDATION_4.42.0.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"Static source contracts: {report['passed']} PASS / {report['failed']} FAIL")
for n, ok, d in checks:
    print(("PASS" if ok else "FAIL") + "  " + n + (f" — {d}" if d else ""))
if failed:
    raise SystemExit(1)
