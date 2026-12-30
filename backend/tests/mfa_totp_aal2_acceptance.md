# Supabase MFA / AAL2 staging acceptance — Pulse 4.51.0

Run against an isolated Supabase staging project, never first against production.

## 1. Migration and configuration

1. Apply `backend/migrations/20261227190000_mfa_totp_aal2_enforcement.sql`.
2. Confirm `public.pulse_mfa_aal2_allowed()` exists and is executable by `authenticated` and `authenticator`, but not `anon`/`public`.
3. Confirm each table in `public` has the restrictive `pulse_mfa_aal2_required` policy and `pulse_mfa_aal2_write_guard` trigger. Include tables created by optional modules.
4. Confirm `storage.objects` has the restrictive policy and the project's existing bucket-specific policies remain present.
5. Confirm `authenticator` has `pgrst.db_pre_request = public.pulse_mfa_pre_request`, or explicitly merge `perform public.pulse_mfa_pre_request();` into the pre-existing hook. Do not discard any existing pre-request behavior. Send `NOTIFY pgrst, 'reload config';` after changing the hook.
6. Confirm the target deployment does not override the database hook with a conflicting PostgREST environment setting.
7. In Supabase Auth settings, keep TOTP challenge and verify enabled. Configure an SMS provider only if phone factors are to be used.

## 2. Baseline user without MFA

1. Sign in with an account that has no `verified` row in `auth.mfa_factors`.
2. Confirm the app enters the messenger at AAL1.
3. Confirm its normal membership/ownership RLS policies still decide which rows are visible and writable.

## 3. TOTP enrolment and sign-in

1. In Profile → Security, create a TOTP factor with a descriptive device name.
2. Scan the QR using a standards-compliant authenticator, or enter the secret manually.
3. Submit an incorrect code. Supabase must reject it and the factor must remain `unverified`.
4. Submit the current six-digit code. Verify that Supabase marks the factor `verified` and returns a JWT with `aal=aal2`.
5. Force-stop/reopen the app. It should read the verified factor list and accept the AAL2 session without asking for another code until Supabase requires a new step-up.
6. Sign out and sign in again using each configured primary method (password, phone OTP, Google, Apple, Passkey if enabled). Each new AAL1 session must display the MFA challenge before chat data is opened.
7. Submit a wrong or expired challenge/code. The app must remain outside `MessengerApp` and allow a fresh challenge.
8. Confirm no TOTP secret is written to app logs, database tables, backups, analytics or crash reports.

## 4. Server enforcement at AAL1 and AAL2

For an account with a verified factor:

1. Use a valid AAL1 access token to call Data API `SELECT`, `INSERT`, `UPDATE` and `DELETE` against a private app table. Access must fail with `mfa_aal2_required`/authorization denial.
2. Call representative `SECURITY DEFINER` read RPCs through PostgREST. The pre-request guard must reject them at AAL1.
3. Call representative `SECURITY DEFINER` write RPCs. The pre-request guard and row trigger must reject them at AAL1.
4. Subscribe to protected Realtime tables using an AAL1 token. RLS must prevent private rows from being delivered.
5. Access private Storage buckets with an AAL1 token. Object RLS must reject reads and writes.
6. Repeat the same operations with the AAL2 token. Existing membership/ownership/role policies must still apply; AAL2 must not grant access to another user's rows.
7. Test a public bucket separately and document that unauthenticated public URLs remain public; do not store confidential private media in public buckets.

## 5. Factor lifecycle and recovery

1. Add a second TOTP factor on a separately stored authenticator device and verify it.
2. Verify login using either factor.
3. Attempt to delete a verified factor with AAL1. Supabase/client must reject it.
4. Delete one factor with AAL2. The other factor must continue to be required at the next sign-in.
5. Delete the final factor with AAL2 only after confirming the warning and a tested primary login route. The next JWT should no longer need AAL2 after refresh/re-authentication.
6. Delete an abandoned unverified factor and confirm it never enabled the AAL2 gate.
7. Test lost/rotated phone, lost authenticator and account recovery with the organization's actual support process. Do not assume the TOTP secret can be recovered by the app.

## 6. Passkey / WebAuthn staging acceptance

Supabase Passkey API remains an experimental dependency in the current project. Use a real HTTPS RP domain and the exact Android release signing certificate fingerprint in the provider configuration / Digital Asset Links association. Then test:

- registration and successful assertion on a clean device;
- repeat sign-in after force-stop and app reinstall (where the credential remains available);
- two different credentials for one account;
- user cancellation, no credential available, invalid/expired challenge and replayed challenge;
- wrong RP ID, wrong origin and wrong signing certificate association must fail;
- rename/delete and deletion of the last passkey with a working fallback method;
- OAuth callback and password/SMS fallback still work;
- confirm the Supabase-issued JWT assurance claim after passkey sign-in rather than assuming passkey automatically equals AAL2.

This authoring environment has no access to the user's Supabase project, RP domain, release certificate, staging account or Android device; no live WebAuthn test is claimed by this release.
