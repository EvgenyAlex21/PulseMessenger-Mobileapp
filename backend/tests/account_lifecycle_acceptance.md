# Account lifecycle acceptance — Pulse Messenger 4.30.0

Run this checklist only against a disposable Supabase staging project. Create at least two test users (A and B), one group chat, one personal chat, one channel, one social post, one story and representative attachments. Do not test irreversible deletion against a production account.

## Deployment prerequisites

- [ ] Apply all existing migrations in release order, including `20261226_chat_user_settings.sql`, then apply `20261226_account_lifecycle.sql` last.
- [ ] Confirm the migration is idempotent by applying it a second time.
- [ ] Deploy `supabase functions deploy account-management`.
- [ ] Confirm Edge Function JWT verification is enabled and `SUPABASE_SERVICE_ROLE_KEY` exists only in Edge Function secrets.
- [ ] Confirm service-role credentials are absent from Android resources, BuildConfig, APK, and source-controlled properties.

## Export

- [ ] Sign in as A and request JSON export. Verify it contains A's profile, memberships, accessible chat history, message/attachment metadata, own settings, personal social records, channel/group data and call history without SDP/ICE payloads.
- [ ] Confirm media bytes are not embedded and the media manifest has bucket/path metadata.
- [ ] Verify records belonging only to unrelated chats/accounts are not present.
- [ ] Verify pagination beyond 1,000 rows and the configured maximum-row overflow error.
- [ ] Verify an export over 4 MiB returns HTTP 413 / `export_too_large_for_single_response` and is not silently truncated.
- [ ] Verify export errors are shown to the user and a failed export does not leave a success toast.

## Encrypted archive / restore

- [ ] Create `.pulsebackup` with a password of at least 10 characters and verify the file does not contain readable JSON strings.
- [ ] Restore with the correct password into the same active account. Verify profile display name/bio and message privacy, presence visibility, chat organization, saved/recent searches, notification preferences, quiet hours and blocks restore.
- [ ] Verify another account cannot restore A's file (`backup_belongs_to_another_account`).
- [ ] Verify a wrong password, tampered byte, truncated file and unsupported KDF/version are rejected.
- [ ] Verify restoring twice is idempotent: no duplicate chats, messages, reactions or cloud files are created.
- [ ] Verify the UI explicitly states that restoration does not recreate a deleted account, deleted chat history or binary media.

## Account deletion

- [ ] Attempt deletion with stale `last_sign_in_at`; expect HTTP 403 / `reauthentication_required` and no data changes.
- [ ] Reauthenticate A, then delete within 30 minutes.
- [ ] If A owns a group chat with B, verify B is promoted to owner before A is removed.
- [ ] If A owns a channel with B, verify channel ownership and owner role are transferred to B.
- [ ] If the account is the last member of a chat/channel, verify the empty object and dependent rows are removed.
- [ ] Verify shared messages authored by A remain with `sender_id IS NULL`, and shared chat attachment objects remain present/readable.
- [ ] Verify A's avatar, social-post media and story media are removed from their Storage buckets.
- [ ] Verify media belonging to chats that become empty is removed, while attachments in surviving shared chats are retained.
- [ ] Verify A's profile/auth identity and cascade-owned personal records are removed.
- [ ] Verify the client clears the local session only after server confirms deletion.

## Security and regression

- [ ] Call export/restore/delete without JWT and with an expired/invalid JWT; all must be rejected.
- [ ] Confirm caller cannot pass another user ID to export, restore or delete; the function derives user ID only from verified JWT.
- [ ] Confirm restore applies a strict field allowlist and never imports roles, ownership, credentials, IDs or arbitrary rows.
- [ ] Check RLS on chat settings and ensure one user's preferences are invisible to another.
- [ ] Run Android unit tests, full Debug build, and the same scenarios on at least two physical devices.
- [ ] Review Supabase logs for partial Storage cleanup or Auth deletion failures before enabling this in production.

## Known scope limits

The JSON/`.pulsebackup` file includes the accessible account snapshot and media manifest, but not the media binary files. Restore currently restores only safe personal settings into the same existing Auth user; it is not a full disaster-recovery image and cannot recreate a deleted account or deleted conversations. Shared chat attachments are retained during account deletion so that surviving participants keep their history intact.
