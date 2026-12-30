# Staging acceptance — Pulse Messenger 4.53.0 (4.9–4.13)

This test plan is intentionally environment-driven. Run with two independent Supabase users and at least two Android devices. Passing the static release validator is not an acceptance result for these cases.

## Sticker and GIF

- Upload static PNG, JPEG and WebP files at the 2048px / 5MiB boundaries. Confirm oversized, malformed and unsupported MIME uploads are rejected both client- and server-side.
- Upload animated GIF and MP4/WebM video stickers; confirm original media remains animated on the receiving device.
- Rename and delete pack/sticker as owner; verify another user cannot rename or delete it.
- Install a public pack from a second account; verify installed state, recent/favorite state and updates synchronize after reinstall/login.
- Search GIF through the JWT-protected Edge Function. Verify Tenor attribution, query truncation, result limit and rejected non-Tenor final redirect hosts.
- Send sticker message and sticker reaction. Verify invalid IDs, private/non-sendable stickers and arbitrary reaction strings are rejected by trigger/RPC.

## Short video creator profile

- Publish public, friends-only, excluded-user and private clips. From a second user, call `list_social_author_clips_v2` and verify only clips allowed by `can_view_social_post` are returned.
- Verify only video clip posts are returned and limit cannot exceed 50.
- Open profile from the vertical player, play a selected clip and ensure signed media URL is valid until expiry.
- Report a clip, process it through moderation queue, verify removed/limited posts disappear for other users as policy requires.

## Music

- Upload an authorized test audio file in each supported MIME family. Confirm duration/title/artist extraction and manual metadata editing.
- Verify own tracks are private by default. From another account, confirm no row and no signed Storage URL is available before opt-in public publication.
- Publish/unpublish and verify RLS response immediately. Verify direct Storage object fetch is denied when private.
- Create playlist, add/remove tracks, favorite/unfavorite and search across title/artist/album.
- Listen to a long track longer than 15 minutes; confirm signed URL remains valid. Test previous/next, shuffle, repeat, seek and interrupted network.
- Verify upload larger than 100MiB, unsupported MIME and empty payload are rejected.

## Scheduled messages

- Schedule for 1 minute or more in the future; inspect persisted WorkManager input and ensure it contains only UUID, not body/chat id/access token.
- Close/reopen app and reboot device; confirm work survives and executes when network/OS constraints allow.
- Edit a queued message and confirm old worker is cancelled only after replacement storage/enqueue succeeds.
- Cancel pending and failed jobs; verify sent/cancelled jobs cannot be re-sent.
- Switch account before due time; worker must mark old item failed and not send under the new account.
- Force E2E chat marker; worker must fail closed through existing `sendMessage()` guard, with no plaintext fallback.
- Simulate invalidated Keystore key/corrupt encrypted queue; confirm fail-closed UI, no overwrite and no accidental send.

## App lock and hidden chats

- Set 6-digit PIN, relaunch, move app to background and foreground; confirm app lock appears.
- Test strong biometric and device credential fallback, five wrong PIN attempts, delay growth and successful recovery.
- Corrupt Keystore config intentionally in test build; confirm app requires sign-out recovery and does not disable lock silently.
- Hide a chat after enabling app lock, relaunch and verify only authenticated user can reveal/open it; other account must not inherit hidden state.
- Toggle notification preview masking; inspect push notification on lock screen and tray. Simulate settings lookup failure and confirm generic content is shown.
- Verify local cache, offline operation payload and `apply_chat_settings_v2` converge after reconnect without leaking per-user hidden setting to other members.
- Verify FLAG_SECURE on protected screens; separately document that external-camera capture is outside this control.
