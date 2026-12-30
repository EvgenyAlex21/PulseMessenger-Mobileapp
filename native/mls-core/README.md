# Pulse MLS core (experimental)

This crate is the first native OpenMLS build boundary for Pulse Messenger.

## What is actually included

- Exact direct dependency pins: `openmls 0.10.0`, `openmls_basic_credential 0.7.0`, `openmls_rust_crypto 0.7.0`.
- Rust toolchain pin at repository root: `1.94.0`.
- A small Rust core selecting the RFC 9420 mandatory-to-implement X25519/AES-128-GCM/SHA-256/Ed25519 ciphersuite.
- A host integration test that creates a two-member MLS group, processes Welcome, encrypts an application message and decrypts/authenticates it on the second member.
- A minimal C ABI diagnostic header (`include/pulse_mls_core.h`) exposing ABI version, ciphersuite ID and provider-initialization probe only. It is not a JNI bridge and contains no messaging API.
- CI workflow for host tests and Android ABI cross-compilation.

## Build locally

From the repository root:

```bash
cargo generate-lockfile --manifest-path native/mls-core/Cargo.toml
cargo fmt --manifest-path native/mls-core/Cargo.toml -- --check
cargo test --manifest-path native/mls-core/Cargo.toml --locked
```

Android ABI build (requires Android NDK r27.2.12479018 and `cargo-ndk 4.1.2`):

```bash
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android i686-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
CARGO_NDK_PLATFORM=24 cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -t x86 \
  -o ./build/jniLibs build --release \
  --manifest-path native/mls-core/Cargo.toml --locked
```

The first successful CI/local dependency resolution must produce `native/mls-core/Cargo.lock`; commit that generated lockfile before treating the dependency graph as release-frozen. Direct OpenMLS crate versions are pinned now, but this archive does not include a generated lockfile because Cargo is unavailable in the authoring environment.

## Security boundaries — do not bypass

- This library is **not wired into the Android app**, `SupabaseGateway`, outbox, attachment uploads, push, search or notifications.
- `OpenMlsRustCrypto` is used with its default in-memory store in the component test. It is not crash-safe or persistent and must not be used as production session storage.
- The integration test uses test-only basic identities. It does not authenticate Pulse users/devices and is not an identity verification mechanism.
- The C ABI exports diagnostics only. No Android JNI/UniFFI/Kotlin bridge, Keystore-wrapped persistent MLS store, state transaction/rollback layer, device linking/revocation, media encryption, push redaction, replay/epoch recovery or independent audit is included.
- Do not set `pulse_e2e_conversations.state='active'` for ordinary users. The existing server guard will deliberately reject plaintext messages in such chats, while the app still has no production MLS client.

The Android app contains `MlsEncryptedRecordVault` as a separate Kotlin persistence substrate (see `ANDROID_STORAGE_VAULT.md`). Format v2 adds per-account AES-GCM keys in Android Keystore, HMAC account/group/type indexes, authenticated record enumeration and account-scoped key invalidation. It still does **not** implement OpenMLS `StorageProvider`, has no JNI callback and does not provide per-epoch/per-secret forward-secrecy deletion. It is not wired into this crate and must not be used to claim persistent OpenMLS group state or production E2E.

Android target builds upstream are classified by OpenMLS as **built on CI but unsupported/not tested**. Cross-compilation in this project's workflow is therefore a build gate only, not Android runtime certification.
