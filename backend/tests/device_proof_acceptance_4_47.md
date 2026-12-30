# Device proof and MLS activation acceptance (4.47.0)

Run only on an isolated Supabase staging project with two test accounts and two Android installations.

1. Install 4.47.0, sign in, and verify an `active` `pulse_device_proofs` row is created with a 64-character SHA-256 fingerprint.
2. Inspect the database: only the public key, fingerprint and public device metadata may be present. No private key or session secret may be stored server-side.
3. Replay the same `challenge_id` and signature. The Edge Function must reject it.
4. Change one byte in the signature, nonce, installation ID, account ID or public key. Verification must fail.
5. Request six challenges for one installation in five minutes. The sixth must be rate-limited. Repeat with six concurrent requests and verify no more than five challenges are inserted/returned; the per-installation advisory transaction lock must serialize the count-and-insert operation.
6. Attempt to register a different public key under an already registered installation ID. The Edge Function must reject the change; the client must generate a new installation ID after losing its old Keystore key.
7. Sign in on device B, revoke device A from B, and verify A's proof row is permanently `revoked` and cannot be reactivated by a new challenge.
8. Confirm direct REST INSERT/UPDATE on `pulse_devices`, `pulse_mls_key_packages` and `pulse_mls_events` is denied for authenticated clients.
9. Confirm an ordinary authenticated user can read only their own `pulse_device_proofs`; challenge rows and release attestations are never readable to authenticated/anon roles. Verify the challenge-issue RPC is executable only by `service_role`.
10. Attempt to set `pulse_e2e_conversations.state='active'` without an approved `activation_attestation_id`; expect a database exception.
11. Create a test attestation with any acceptance boolean false; activation must still fail. Only a service-role attestation with all required flags true and a matching cipher suite may pass the release gate. After approval, UPDATE and DELETE of that attestation must fail.
12. Verify the app labels this ECDSA key as a device-enrollment proof and does not claim that it encrypts messages.

The test does not prove MLS cryptography. Separate protocol interoperability, storage-erasure, media, replay/fork and independent-review acceptance is required before production E2E.
