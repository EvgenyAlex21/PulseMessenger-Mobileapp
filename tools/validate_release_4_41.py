#!/usr/bin/env python3
"""Static source-contract checks for Pulse Messenger 4.41.0 channel broadcast.

This validator does not replace Kotlin/Gradle compilation, PostgreSQL migration
execution, Supabase RLS acceptance, Edge Function deployment, or device testing.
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

# Release identity and deliverables.
gradle = read("app/build.gradle.kts")
record("android_version_name", 'versionName = "4.41.0"' in gradle)
record("android_version_code", "versionCode = 72" in gradle)
record("channel_migration_present", (ROOT / "backend/migrations/20261226164000_channel_broadcast_v2.sql").is_file())
record("public_channel_edge_function_present", (ROOT / "backend/supabase/functions/public-channel/index.ts").is_file())
record("scheduled_publisher_edge_function_present", (ROOT / "backend/supabase/functions/publish-scheduled-channel-posts/index.ts").is_file())

# Database migration: broadcast, engagement, polls, analytics, roles, public data.
sql = read("backend/migrations/20261226164000_channel_broadcast_v2.sql")
for token, name in [
    ("add column if not exists media_items jsonb", "media_metadata_column"),
    ("create table if not exists public.pulse_channel_post_reactions", "reactions_table"),
    ("create table if not exists public.pulse_channel_post_comments", "comments_table"),
    ("create table if not exists public.pulse_channel_polls", "polls_table"),
    ("create table if not exists public.pulse_channel_poll_votes", "poll_votes_table"),
    ("create table if not exists public.pulse_channel_post_views", "post_views_table"),
    ("create table if not exists public.pulse_channel_post_forwards", "post_forwards_table"),
    ("create table if not exists public.pulse_channel_member_daily", "follower_daily_snapshots"),
    ("role in ('owner','admin','editor','member')", "editor_role_constraint"),
    ("public.schedule_channel_message", "scheduled_post_rpc"),
    ("public.publish_due_channel_posts", "server_publish_due_rpc"),
    ("public.get_channel_statistics", "channel_analytics_rpc"),
    ("public.set_channel_member_role", "role_workflow_rpc"),
    ("public.list_channel_admin_actions", "admin_audit_rpc"),
    ("public.public_channel_web_page", "public_page_data_rpc"),
    ("grant execute on function public.publish_due_channel_posts() to service_role", "publisher_service_role_only_grant"),
    ("grant execute on function public.public_channel_web_page(uuid) to anon,authenticated", "public_page_rpc_grant"),
]:
    record(name, token in sql)
record("media_bucket_is_private", "values ('pulse-channel-media','pulse-channel-media',false" in sql and "public=false" in sql)
record("media_member_read_rls", "pulse_channel_media_member_read" in sql and "for select to authenticated using" in sql and "cm.user_id=auth.uid()" in sql)
record("media_writer_role_rls", "pulse_channel_media_member_upload" in sql and "cm.role in ('owner','admin','editor')" in sql)
record("no_public_channel_media_read_policy", "create policy pulse_channel_media_public_read" not in sql)
record("private_page_is_filtered_to_public", "where c.id=p_channel_id and c.visibility='public'" in sql)
record("unpublished_posts_hidden_from_feed", "m.published_at is not null and m.published_at<=now()" in sql)

# Android model, gateway and user flows.
gateway = read("app/src/main/java/com/pulse/messenger/cloud/SupabaseGateway.kt")
ui = read("app/src/main/java/com/pulse/messenger/MainActivity.kt")
for token, name in [
    ("sendChannelMessageWithMedia", "media_post_gateway"),
    ("createSignedChannelMediaUrls", "private_media_signed_url_gateway"),
    ("toggleChannelPostReaction", "post_reaction_gateway"),
    ("loadChannelPostComments", "post_comments_gateway"),
    ("createChannelPoll", "channel_poll_create_gateway"),
    ("voteChannelPoll", "channel_poll_vote_gateway"),
    ("scheduleChannelMessage", "scheduled_post_gateway"),
    ("loadScheduledChannelMessages", "scheduled_queue_gateway"),
    ("loadChannelStatistics", "analytics_gateway"),
    ("setChannelMemberRole", "editor_role_gateway"),
    ("recordChannelPostViews", "view_tracking_gateway"),
]:
    record(name, token in gateway)
for token, name in [
    ("channelImagePicker", "image_album_picker"),
    ("channelVideoPicker", "video_picker"),
    ("Статистика", "analytics_ui"),
    ("Отложенные", "scheduled_queue_ui"),
    ("Новый опрос", "poll_editor_ui"),
    ("Комментарий", "comment_ui"),
    ("Редактор", "editor_role_ui"),
    ("Поделиться каналом", "public_channel_share_ui"),
    ("LaunchedEffect(selected?.id, message.id)", "visible_item_view_tracking"),
]:
    record(name, token in ui)
record("invite_controls_restricted_to_owner_admin", 'selected?.isPrivate == true && (currentChannelRole == "owner" || currentChannelRole == "admin")' in ui)
record("video_and_photo_not_mixed_in_ui", 'channelMediaDrafts.any { it.mimeType.startsWith("video/") }' in ui)
record("scheduling_text_only_in_ui", "channelMediaDrafts.isEmpty() && !scheduleBusy" in ui)
record("upload_failure_cleanup", "deleteChannelMediaObjects(session, uploadedPaths)" in gateway)

# Supabase Storage API signed URL response contract and Edge Function boundaries.
record("android_uses_batch_sign_endpoint", 'storage/v1/object/sign/pulse-channel-media' in gateway and '"paths", requestPaths' in gateway)
public_fn = read("backend/supabase/functions/public-channel/index.ts")
for token, name in [
    ("public_channel_web_page", "public_page_rpc_call"),
    ("SUPABASE_SERVICE_ROLE_KEY", "server_side_signing_key"),
    ("storage/v1/object/sign/pulse-channel-media", "edge_signed_media_urls"),
    ("function escapeHtml", "html_output_escaping"),
    ("c.visibility", "visibility_checked_in_rpc"),
    ("status: 404", "private_missing_page_rejected"),
]:
    record(name, token in public_fn or (name == "visibility_checked_in_rpc" and "public_channel_web_page" in sql))
record("publish_worker_cron_secret", "CHANNEL_PUBLISH_CRON_SECRET" in read("backend/supabase/functions/publish-scheduled-channel-posts/index.ts"))
record("publish_worker_service_role", "SUPABASE_SERVICE_ROLE_KEY" in read("backend/supabase/functions/publish-scheduled-channel-posts/index.ts"))
config = read("backend/supabase/config.toml")
record("public_channel_jwt_mode_configured", "[functions.public-channel]\nverify_jwt = false" in config)
record("scheduled_worker_jwt_mode_configured", "[functions.publish-scheduled-channel-posts]\nverify_jwt = false" in config)

# Documentation and deployment boundaries.
for rel, token, name in [
    ("README.md", "4.41.0", "readme_release"),
    ("CHANGELOG.md", "4.41.0", "changelog_release"),
    ("FULL_PROJECT_STATUS.md", "4.41.0", "full_status_release"),
    ("CHANNEL_BROADCAST_4.41.0.md", "private Storage bucket", "private_bucket_setup_doc"),
    ("CHANNEL_BROADCAST_4.41.0.md", "Cron", "cron_setup_doc"),
    ("ACCEPTANCE_4.41.0.md", "owner, admin, editor and member", "manual_role_acceptance"),
    ("backend/tests/channel_broadcast_acceptance.md", "private bucket", "backend_storage_acceptance"),
    ("REMAINING_ROADMAP_4.41.0.md", "orphaned", "remaining_limits_documented"),
]:
    record(name, token in read(rel))

fails = [item for item in checks if item["status"] != "PASS"]
result = {"release": "4.41.0", "scope": "static source contract only", "passed": len(checks) - len(fails), "failed": len(fails), "checks": checks}
output = json.dumps(result, ensure_ascii=False, indent=2)
print(output)
(ROOT / "STATIC_VALIDATION_4.41.0.json").write_text(output + "\n", encoding="utf-8")
if fails:
    sys.exit(1)
