# Channel broadcast 4.41.0 — backend acceptance

Run against an isolated Supabase staging project after applying the ordered channel migrations and `20261226164000_channel_broadcast_v2.sql`.

1. Inspect grants: authenticated may call member channel RPCs; anon may call only `public_channel_web_page`; service_role alone may call `publish_due_channel_posts`.
2. Verify new tables have RLS enabled and no direct grants to anon/authenticated.
3. Verify `pulse-channel-media` is a private bucket: reads require channel membership; upload requires the authenticated user, own UID/channel path and owner/admin/editor role.
4. Verify list_channel_messages hides `published_at IS NULL` and future content.
5. Verify create/send/schedule/media functions reject member role, invalid body, invalid MIME, bad path, >10 files, schedule outside 1 minute–90 days.
6. Verify reactions toggle idempotently per reaction, comments require channel membership and matching post, polls enforce 2–10 options and one vote per account.
7. Verify editor cannot list admin actions, change roles, remove members, pin/delete posts or close polls; owner can assign admin/editor/member.
8. Verify stats are inaccessible to members and private-channel/non-member IDs cannot be read.
9. Verify views and forwards are unique per authenticated account/post; daily follower snapshot updates on member insert/delete.
10. Verify public_channel_web_page returns null for private/nonexistent IDs and no private metadata.
11. Verify service-role publish_due_channel_posts only advances due scheduled posts and returns count; authenticated invocation fails.
12. Verify scheduled worker rejects wrong cron secret and publishes records only after correct authenticated invocation.
13. Inspect orphaned objects after simulated RPC failure and confirm cleanup procedure is available; uploading several large files may leave objects if the final RPC fails.

Do not enable in production until RLS, Storage, role checks and scheduled-worker secret isolation have been independently reviewed.
