//! Experimental Pulse MLS core.
//!
//! This crate deliberately exposes no Android-facing message API yet. The
//! production bridge must be designed only after durable OpenMLS storage,
//! Android Keystore key wrapping, authenticated device credentials and the
//! crash-safe state transaction boundary are implemented and tested.

use openmls::prelude::Ciphersuite;
use openmls_rust_crypto::OpenMlsRustCrypto;

/// The RFC 9420 mandatory-to-implement ciphersuite selected for the first
/// interoperability milestone. This is a protocol choice, not a claim that
/// a Pulse account/device identity has been authenticated.
pub const fn pulse_default_ciphersuite() -> Ciphersuite {
    Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
}

/// Construct the upstream RustCrypto provider used by the native test core.
///
/// Important: `OpenMlsRustCrypto` uses in-memory storage. It is suitable for
/// smoke/integration tests here, but must not be used as the production
/// persistence layer for a messaging client.
pub fn create_ephemeral_provider() -> OpenMlsRustCrypto {
    OpenMlsRustCrypto::default()
}

/// Numeric MLS ciphersuite identifier from RFC 9420.
pub const fn pulse_default_ciphersuite_id() -> u16 {
    0x0001
}

/// Stable C ABI version for the diagnostic/native boundary. This is not a
/// JNI interface and exposes no message, key, credential or group-state API.
#[no_mangle]
pub extern "C" fn pulse_mls_core_abi_version() -> u32 {
    1
}

/// Numeric RFC 9420 ciphersuite identifier for native build diagnostics.
#[no_mangle]
pub extern "C" fn pulse_mls_core_ciphersuite_id() -> u16 {
    pulse_default_ciphersuite_id()
}

/// Confirms that the configured upstream provider can be constructed.
/// This does not prove that storage is persistent or that cryptographic
/// operations have been integrated into the Android application.
#[no_mangle]
pub extern "C" fn pulse_mls_core_provider_initialization_probe() -> u8 {
    let _provider = OpenMlsRustCrypto::default();
    1
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_ciphersuite_is_rfc9420_mti_suite() {
        assert_eq!(pulse_default_ciphersuite_id(), 0x0001);
        assert!(matches!(
            pulse_default_ciphersuite(),
            Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
        ));
    }

    #[test]
    fn rust_crypto_provider_can_be_constructed() {
        let provider = create_ephemeral_provider();
        // Force construction and keep it alive for this assertion scope.
        let _provider_ref = &provider;
    }

    #[test]
    fn c_abi_diagnostics_are_stable() {
        assert_eq!(pulse_mls_core_abi_version(), 1);
        assert_eq!(pulse_mls_core_ciphersuite_id(), 0x0001);
        assert_eq!(pulse_mls_core_provider_initialization_probe(), 1);
    }
}
