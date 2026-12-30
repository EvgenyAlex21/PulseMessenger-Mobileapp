# Backend acceptance — calls and push 4.44.0

## Migration checks

1. Apply `20261227110000_call_push_hardening.sql` after call reconnect and notification preference/quiet-hours migrations.
2. As authenticated user A, call `get_my_notifications_enabled()` and verify the default is `true`.
3. Call `set_my_notifications_enabled(false)` as A; verify return `true`, and `get_my_notifications_enabled()` now returns `false`.
4. As user B, confirm A's row cannot be selected or modified directly; anonymous role must not execute either RPC.
5. Insert an accepted call signaling event `relay_restart_request` with null SDP from one participant to the other; verify authorized target can read it. Verify non-participant cannot insert or read.
6. Verify `offer`/`answer` require non-null SDP and oversized SDP is rejected; restart events with non-null SDP are rejected.

## TURN function checks

1. Authenticated POST with valid coturn secrets returns up to eight valid TURN URIs, a user-bound expiry username, a non-empty credential, TTL within 300..86400 and `relay_available=true`.
2. Unauthenticated request returns 401; missing coturn secrets/URIs returns 503 `turn_not_configured`.
3. Test accepted forms such as `turn:turn.example.net:3478?transport=udp`, `turn:turn.example.net:3478?transport=tcp`, `turns:turn.example.net:5349?transport=tcp`, and bracketed IPv6.
4. Test rejected forms: missing port, port 0/65536, malformed host, username in URI, whitespace, unsupported query, HTTP URL and string >512 characters.
5. Verify the TURN shared secret never appears in response/logs and coturn accepts the generated REST username/password until expiry.

## LiveKit token checks

1. Missing required secrets returns 503 with missing setting names only.
2. `LIVEKIT_URL` with `wss://` succeeds shape validation; `http://` or malformed host is rejected.
3. Unauthenticated, non-member and banned users are rejected; valid room member receives a short-lived participant token.
4. Confirm token works against the deployed SFU and that media traffic—not only token issuance—flows.

## Push function checks

1. Valid signed webhook for new `call_sessions` INSERT with `ringing` dispatches high-priority data-only FCM to the callee only.
2. Old/non-ringing rows, missing IDs, self-calls and duplicate webhook retries must not create invalid call alerts.
3. Global notification disabled suppresses all event categories; category disabled suppresses only that category; quiet-hours exceptions for calls/high-priority are respected.
4. Invalid/unregistered FCM tokens are removed; transient send errors are observable and retried by the webhook platform/monitoring plan.
5. Confirm FCM HTTP acceptance separately from device display; test on physical Android devices and capture delivery latency.
