#ifndef PULSE_MLS_CORE_H
#define PULSE_MLS_CORE_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Diagnostics only. These functions do not encrypt or decrypt messages. */
uint32_t pulse_mls_core_abi_version(void);
uint16_t pulse_mls_core_ciphersuite_id(void);
uint8_t pulse_mls_core_provider_initialization_probe(void);

#ifdef __cplusplus
}
#endif

#endif /* PULSE_MLS_CORE_H */
