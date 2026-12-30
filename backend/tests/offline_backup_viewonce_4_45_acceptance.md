# Backend acceptance — offline mutations, archive restore and disappearing messages (4.45.0)

Run against a disposable staging Supabase project, not production.

## Idempotent operation journal

- Apply `20261227130000_offline_backup_viewonce_v2.sql` after all migrations through 4.44.
- Replay the same `(user_id, operation_id, chat_id, kind, payload)` twice. Confirm the second result is byte-equivalent to the stored receipt and the mutation is applied once.
- Reuse an operation ID with a different payload/chat/kind. Confirm rejection.
- Submit a stale `p_base_revision`. Confirm `status=conflict`, current revision is returned and no mutation is applied.
- Submit a fresh revision and verify role, removal, rename, permissions, invite revoke, retention and chat settings endpoints enforce their existing role rules.
- Verify triggers advance chat revision after membership, group permissions/restrictions and retention settings change.

## Draft compare-and-set

- Save encrypted draft at revision 1, then attempt a write with stale base 0. Confirm conflict.
- Read encrypted payload via service role and confirm it is opaque ciphertext, not user draft text.
- Confirm direct authenticated reads are subject to existing chat membership/RLS.

## View-once media

- Insert a view-once message and attachment. Recipient A claims once; second claim by A fails.
- Recipient B can claim once independently; both claims expire after 90 seconds.
- Try signing the Storage path without a claim and after expiry; RLS denies recipient access. Sender access follows explicit sender policy.
- Confirm view-once media is skipped by export and auto-download.
- Wait for seven-day deadline or set a short test fixture deadline in staging; run the maintenance function; confirm message deletion and media cleanup queue processing.

## TTL

- Test each supported TTL (0, 3600, 86400, 604800, 2592000) for global and per-category settings.
- Test `after_send` and `after_read`; confirm excluded sender IDs are respected and expired rows enqueue media cleanup.
- Test disabled TTL, pinned exception and category override precedence.

## Portable restore

- Export a staging account with at least two chats, attachments, replies, reactions and pinned messages; include data from supported media buckets.
- Restore into a different staging account. Confirm IDs and storage paths remap, binaries are owned by the destination, read-only archive flags are set and old participants are display-name snapshots.
- Confirm active MLS chats and view-once messages are excluded with warnings/skip counts.
- Interrupt after a partial upload; retry with the same restore ID. Confirm partial rows and orphan Storage assets are removed and no duplicate archive chats remain.
- Confirm a second user cannot read staging objects or restore-job records.

## Operational acceptance

- Deploy `account-management` and `message-maintenance` with service-role configuration only on the server.
- Set a strong `PULSE_MAINTENANCE_SECRET` and a trusted Cron call. Confirm 401 without secret, 503 when configuration is absent and successful cleanup with valid secret.
- Monitor `expired_media_cleanup` for repeated errors and ensure the scheduler is active.
