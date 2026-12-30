# Pulse Messenger 4.35.0 — staging acceptance checklist

Run only against a disposable Supabase staging project, test accounts, a staging Storage bucket set and a staging LiveKit project. Do not use production chats, real user media or the production LiveKit secret.

## A. SQL and RLS

- [ ] Apply migrations in the documented dependency order and confirm each appears once in `supabase_migrations.schema_migrations`.
- [ ] Confirm `group_call_quality_samples` exists only after `group_call_rooms`; authenticated non-members cannot insert or read another chat's samples.
- [ ] Confirm a room member can insert a sample, but repeated samples for the same room/user within 10 seconds are rejected/ignored by the trigger.
- [ ] Confirm old samples are trimmed after 30 days and per room/user history is bounded to 1,500 rows.
- [ ] Confirm anon cannot read/insert quality tables or invoke service-role claim/purge RPCs.
- [ ] Confirm scheduled worker claims are atomic with `FOR UPDATE SKIP LOCKED`; stale `processing` leases are reclaimed, and exhausted attempts are terminal.

## B. Trusted maintenance worker

- [ ] Set `PULSE_MAINTENANCE_SECRET` in Supabase secrets; deploy `message-maintenance` with `--no-verify-jwt`.
- [ ] Invoke without secret and with wrong secret: both return 401. Confirm secret is absent from APK, SQL, client config and logs.
- [ ] Invoke with a trusted scheduler POST header; confirm 200 and maintenance counters.
- [ ] Simulate a due MLS row with a staging-only opaque test envelope and active sender device/conversation epoch; verify idempotent insert stores ciphertext and `body` stays null.
- [ ] Change conversation epoch, revoke sender device, remove sender membership and corrupt ciphertext metadata in separate cases; each must fail closed without inserting a plaintext message.
- [ ] Invoke twice for the same client message id; confirm exactly one message row.
- [ ] Force a transient Storage deletion failure; confirm retry, stale-lease recovery and bounded attempts. Invalid/unsafe Storage paths must be removed from the poison queue without touching Storage.
- [ ] Configure the trusted scheduler at one-minute cadence; verify repeated calls do not duplicate deliveries.

**Limitation:** a synthetic envelope validates only server-side routing/idempotency. It does not prove MLS cryptography or a valid Android encrypted message.

## C. Expiring messages and media

- [ ] For each TTL (off, 1 hour, 1 day, 7 days, 30 days), verify only new messages get expiration values.
- [ ] Verify `after_send` starts from message creation and `after_read` starts when the read receipt is committed.
- [ ] Verify an unread `after_read` message is not prematurely deleted.
- [ ] Once expired, run the trusted maintenance function; confirm message deletion and asynchronous removal of linked `pulse-media` objects.
- [ ] Retry a media deletion and confirm it is safe/idempotent if the object is already missing.

## D. Location and stickers

- [ ] On Android, deny location permission; no coordinates or message row should be sent.
- [ ] Grant coarse location only; confirm one current point is sent after the explicit user action and no background tracking begins.
- [ ] Confirm malformed/out-of-range coordinates are rejected and a failed location-row insert attempts message rollback.
- [ ] Activate E2E state in an isolated test chat; location and emoji sticker writes must fail closed until the MLS application payload implementation exists.
- [ ] Verify built-in emoji sticker rendering. Custom uploaded sticker packs and animated sticker media are not part of this acceptance scope yet.

## E. Backup v2 integrity and current restore boundary

- [ ] Export a small account with attachments, social media, story media, avatar and a sticker asset; verify each is included from the allowed buckets.
- [ ] Export with at least two chunks and with a file larger than one 256 KiB chunk; verify all ZIP entries match the media index.
- [ ] Confirm 12-character minimum password validation and a useful error when any Storage object is missing or inaccessible.
- [ ] Decrypt a valid archive; verify account snapshot, `media/index.json`, object count, byte counts and full read of every entry.
- [ ] Wrong password, one-bit ciphertext modification, missing terminal record, truncated chunk, appended bytes, path traversal, duplicate source path and index size mismatch must all fail.
- [ ] Verify legacy `PULSEBACKUP1` import still works with a known test fixture.
- [ ] Verify the existing restore only applies the settings allowlist to the same `user_id`; it must reject a backup from another user.
- [ ] Do not claim new-account restore: v2 currently verifies archived media but does not upload/re-link media or import full conversation/social data into a new account.

## F. Calls and network conditions

- [ ] Join a staging group room; confirm subscriber stats are sampled at approximately 15-second intervals and the UI displays connection state/quality.
- [ ] Confirm quality samples contain only RTT/jitter/loss/state; no media content, SDP or IP data.
- [ ] Confirm LiveKit room reconnects after a short network interruption and stats resume after reconnection.
- [ ] Validate adaptive stream/dynacast with several camera publishers and different subscriber video tile sizes.
- [ ] For 1:1 calls, test all configured TURN UDP/TCP/TLS URLs on Wi-Fi, mobile data and a restrictive NAT; confirm the selected candidate is relayed when direct P2P is impossible.
- [ ] Force all TURN endpoints unavailable and record call failure UX. Do not infer TURN failover from a successful STUN-only connection.
- [ ] Cross-SFU, cross-region and P2P-to-LiveKit automatic failover are not implemented; record them as release blockers, not passing tests.

## G. Android build and multi-device

- [ ] Run `./gradlew testDebugUnitTest assembleDebug` with Gradle 8.9 and Android SDK available. Save build logs.
- [ ] Test two separate Android devices on flaky Wi-Fi/mobile transitions: send queue, read/delivered queue, retries, duplicate prevention and chat history reconciliation.
- [ ] Verify composer draft persists locally after app kill/restart; confirm it is not falsely described as cloud-synced.
- [ ] Verify simultaneous edits on two devices preserve both encrypted snapshots and show a conflict resolution UI. Current client conflict policy is a pure policy foundation; cloud sync and the UI still need to be integrated.
- [ ] Test all permission denial, process death, low storage, large archive, background restrictions and re-login scenarios.

## H. E2E security gate — BLOCKED until native MLS client exists

- [ ] Build a reviewed OpenMLS/MLS native Android library for every supported ABI using pinned toolchain/dependencies.
- [ ] Implement device identity, KeyPackage publication, Welcome/Commit/Proposal processing, epoch persistence, sender ratchets and recovery rules.
- [ ] Complete two-device and multi-device group interoperability tests, out-of-order events, replay/reconnect, revoked device, membership removal and group rekey.
- [ ] Encrypt message bodies, attachment bytes, thumbnails, file names and metadata before upload; verify server/Storage never see plaintext.
- [ ] Ensure push payloads, logs, analytics, search indexes, notifications and scheduled delivery never leak plaintext.
- [ ] Implement safety number / QR verification, key-change warnings, secure key backup/recovery and independent cryptographic review.
- [ ] Only after every item passes may any conversation be switched to `state='active'`.

The last section is a hard release gate. The 4.35.0 deliverable does not pass it.
