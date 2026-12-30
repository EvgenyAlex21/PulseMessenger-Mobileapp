# Chat user settings — staging acceptance (4.29.0)

Run against a disposable Supabase staging project after applying `20261226_chat_user_settings.sql`.

## Accounts and fixtures

- Create accounts A and B.
- Create a personal chat and a group chat containing A and B.
- Create a third chat containing B but not A.

## Functional checks

1. Sign in as A, pin the personal chat. It must move above unpinned chats.
2. Add the group chat to Favorites. It must appear in Favorites and remain in All.
3. Move the personal chat to a folder named `Work`. The `Work` filter must appear and contain that chat.
4. Archive the personal chat. It must disappear from All and its folder filter, and appear in Archive.
5. Restore it from Archive. It must return to All and its folder.
6. Clear the folder name. The persisted `folder_name` must become SQL NULL, not remain unchanged.
7. Force-stop/restart the app and sign in again. All settings must remain.
8. Sign in as B. B must not inherit A's archive/favorite/folder/pinned state for the same shared chat.
9. Repeat on a second device for account A. Settings must be identical after loading chats.

## RLS checks

- As A, selecting `chat_user_settings` must return only rows with `user_id = auth.uid()`.
- An insert with `user_id` set to B must fail.
- An insert/update for the chat containing B but not A must fail for A.
- Anonymous requests must not read or write this table.
- Removing a user's membership must make their settings row invisible to that user while preserving other members' independent settings.

## Expected behavior when migration is absent

The inbox remains usable with default settings. A save attempt returns a visible Supabase error; the client must not pretend the setting was saved.
