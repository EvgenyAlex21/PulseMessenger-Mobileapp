//! Component-level OpenMLS integration test. This uses ephemeral in-memory
//! providers and test-only basic credentials; it is not the production
//! identity/authentication or storage design.

use openmls::prelude::{tls_codec::*, *};
use openmls_basic_credential::{BasicCredential, SignatureKeyPair};
use openmls_rust_crypto::OpenMlsRustCrypto;

fn make_credential(
    identity: &[u8],
    provider: &OpenMlsRustCrypto,
    ciphersuite: Ciphersuite,
) -> (CredentialWithKey, SignatureKeyPair) {
    let credential = BasicCredential::new(identity.to_vec());
    let signature_keys = SignatureKeyPair::new(ciphersuite.signature_algorithm())
        .expect("generate test signing keys");
    signature_keys
        .store(provider.storage())
        .expect("store test signing keys");

    (
        CredentialWithKey {
            credential: credential.into(),
            signature_key: signature_keys.to_public_vec().into(),
        },
        signature_keys,
    )
}

#[test]
fn two_members_join_and_exchange_encrypted_application_message() {
    let alice_provider = OpenMlsRustCrypto::default();
    let bob_provider = OpenMlsRustCrypto::default();
    let ciphersuite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;

    let (alice_credential, alice_signer) =
        make_credential(b"pulse-test-alice", &alice_provider, ciphersuite);
    let (bob_credential, bob_signer) =
        make_credential(b"pulse-test-bob", &bob_provider, ciphersuite);

    let bob_key_package = KeyPackage::builder()
        .build(ciphersuite, &bob_provider, &bob_signer, bob_credential)
        .expect("build Bob key package");

    let group_config = MlsGroupCreateConfig::builder()
        .ciphersuite(ciphersuite)
        .build();
    let mut alice_group = MlsGroup::new(
        &alice_provider,
        &alice_signer,
        &group_config,
        alice_credential,
    )
    .expect("create Alice group");

    let (_commit, welcome_out, _group_info) = alice_group
        .add_members(
            &alice_provider,
            &alice_signer,
            core::slice::from_ref(bob_key_package.key_package()),
        )
        .expect("add Bob to group");
    alice_group
        .merge_pending_commit(&alice_provider)
        .expect("merge Alice pending commit");

    let welcome = welcome_out.expect("expected Welcome for Bob");

    let staged_join = StagedWelcome::new_from_welcome(
        &bob_provider,
        &MlsGroupJoinConfig::default(),
        welcome,
        Some(alice_group.export_ratchet_tree().into()),
    )
    .expect("stage Bob join");
    let mut bob_group = staged_join
        .into_group(&bob_provider)
        .expect("finish Bob join");

    assert_eq!(alice_group.members().count(), 2);
    assert_eq!(bob_group.members().count(), 2);
    assert_eq!(alice_group.epoch_authenticator(), bob_group.epoch_authenticator());

    let plaintext = b"Pulse MLS integration test payload";
    let encrypted_out = alice_group
        .create_message(&alice_provider, &alice_signer, plaintext)
        .expect("encrypt application message");
    let encrypted_bytes = encrypted_out
        .tls_serialize_detached()
        .expect("serialize encrypted message");

    let incoming = MlsMessageIn::tls_deserialize_exact(encrypted_bytes)
        .expect("deserialize encrypted message");
    let protocol_message = incoming
        .try_into_protocol_message()
        .expect("convert to protocol message");
    let processed = bob_group
        .process_message(&bob_provider, protocol_message)
        .expect("authenticate and decrypt application message");

    match processed.into_content() {
        ProcessedMessageContent::ApplicationMessage(message) => {
            assert_eq!(message.into_bytes(), plaintext);
        }
        other => panic!("expected application message, received {other:?}"),
    }
}
