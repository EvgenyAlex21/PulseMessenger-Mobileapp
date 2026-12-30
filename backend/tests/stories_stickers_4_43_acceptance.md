# Stories / Stickers 4.43.0 — Supabase staging acceptance

Use an isolated project and three authenticated users: `owner`, `allowed_viewer`, `denied_viewer`. Create an accepted friendship between owner and allowed_viewer; do not friend denied_viewer.

## Story audience and Storage

1. Owner uploads a JPEG to `pulse-stories/<owner-uuid>/...` and invokes `create_story_v2(..., 'friends', ...)`.
2. `allowed_viewer` sees the row from `list_active_stories`, can call `mark_story_viewed`, can obtain a signed URL, can call `reply_to_story` and `toggle_story_reaction`.
3. `denied_viewer` cannot see the row, call `mark_story_viewed`, reply/react, or obtain a signed URL.
4. Set an exclusion for allowed_viewer and repeat: all viewer operations must fail.
5. Create public story and verify allowed/denied users can access unless either side has blocked the other.
6. Create selected story and verify only selected IDs have access. Verify empty selected audience is rejected.
7. Create Close Friends story; only owner-managed rows in `social_story_close_friends` grant access. `set_story_close_friend` rejects non-friends.
8. Archive the story and verify all non-owner read paths are denied. Owner can still read archive media through signed link.
9. Expire a story and verify owner archive/re-publish path; after republish `expires_at` advances 24 hours.
10. Verify the old public bucket setting is now `public=false`, with allowed MIME types and explicit private Storage read policy.

## Sticker pack and Storage

1. Create a public and a private pack. Verify the public pack appears in `list_sticker_catalog`; private pack appears only for its creator.
2. Upload one of each allowed asset type using a path `<pack-uuid>/<asset-name>`; invalid path, MIME, dimensions and >5 MiB must fail.
3. Verify pack cap is 120 stickers and account cap is 30 packs.
4. Install/uninstall pack, favorite/unfavorite sticker, and record sticker use. Verify all state is per-user and is available after signing in on another device.
5. Verify public approved sticker media is readable by authenticated clients; private media only by pack creator/installed user.
6. Verify `get_sendable_sticker` is true only for approved public packs; private pack sticker IDs cannot be written as `message_type='sticker'` through the client gateway.
7. Confirm no anonymous URL can fetch private `pulse-stickers` objects.

## Notifications and boundaries

- Reply and reaction insert/update events create author notifications; self-replies/self-reactions do not notify.
- View counts exclude author's own story open and count unique viewer IDs.
- Rich asset sticker messages in E2E-active chats remain blocked until MLS media encryption is integrated.
