# Acceptance: offline pins and per-user chat settings (4.32.0)

Run against a staging Supabase project and two Android devices signed into the same test account. Use a second account to verify isolation.

## Setup
- Apply the existing migrations, including `20261226_chat_user_settings.sql`.
- Confirm `chat_user_settings` has the expected unique key `(user_id, chat_id)` and RLS permits only the owning member to read/write their settings.
- Confirm the existing pin policies/RPCs are deployed for both direct and group chats.
- Install the same 4.32.0 build on both devices.

## Chat settings
1. On device A, open a chat and change archive/favorite/folder/pinned settings while online; verify the row is persisted.
2. Disable network on A. Change settings multiple times, ending with a distinct final snapshot.
3. Confirm UI reflects the last local choice and a `chat_settings` operation is stored in the encrypted account-scoped outbox.
4. Re-enable network. Confirm WorkManager applies the last snapshot and removes the operation.
5. Confirm device B receives the resulting settings after refresh/realtime reload.
6. Confirm account B cannot read or modify account A's `chat_user_settings` row.
7. Force a permission/RLS error and confirm it is surfaced rather than silently treated as a successful write.

## Message pins
1. Pin and unpin a message online in a direct chat and a group chat; verify the appropriate REST/RPC path.
2. Disable network, pin then unpin the same message; verify only the final `pinned=false` intent remains queued.
3. Repeat with unpin then pin; verify only `pinned=true` remains queued.
4. Restore network and verify the server state matches the last intent, including when the first request had succeeded but its response was lost.
5. Delete the target message before retry; verify the worker does not create an orphan pin and the failure is surfaced/cleared according to the agreed retry policy.
6. Verify unauthorized group members cannot pin/unpin where policy forbids it.

## Process and key lifecycle
- Force-stop and restart the app while operations are queued; verify encrypted queue survives.
- Sign out and sign into a different account; verify queued operations are not replayed for the other account.
- Verify clearing the account outbox on account deletion/sign-out policy does not leave orphan attachment files.
- Record app version, device/Android versions, migration revision, test account roles and server responses.

## Pass criteria
All final desired states are reflected on server and second device; no duplicate operations or cross-account leakage; permanent authorization errors are visible; transient network errors retry without reversing an already-applied state.
