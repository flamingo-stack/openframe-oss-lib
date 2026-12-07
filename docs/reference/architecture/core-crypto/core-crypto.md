# Core Crypto

## Purpose

The Core Crypto module provides application-level encryption for tenant secrets and other sensitive values. It combines a Spring configuration layer with an internal AES-256-GCM implementation and optional Google Cloud KMS envelope encryption.

The module is published as the Maven artifact `com.openframe.oss:openframe-core-crypto` at version `7.3.41`. Its design supports three operating modes:

- **Legacy mode** for existing deployments that use a configured password and salt.
- **KMS-backed mode** for new envelope-encryption writes, with a tenant KMS key selected through a configured key template.
- **Local and test mode** using an in-memory fake KMS client.

The module does not expose controllers or persistence. It creates an `EncryptionService` bean that other Spring services can inject and use.

## Architecture Overview

```mermaid
flowchart LR
    App["Spring application"] --> Config["EncryptionConfiguration"]
    Config --> Decision{{"KMS template configured?"}}
    Decision -->|"No"| Legacy["Legacy EncryptionService"]
    Decision -->|"Yes"| KmsChoice{{"Fake KMS enabled?"}}
    KmsChoice -->|"Yes"| Fake["In-memory FakeKmsClient"]
    KmsChoice -->|"No"| Gcp["Google Cloud KMS client"]
    Fake --> Service["EncryptionService"]
    Gcp --> Service
    Legacy --> Service
    Service --> Aes["AesGcm"]
    Aes --> Cipher["AES-256-GCM"]
```

`EncryptionConfiguration` owns startup-time policy validation and dependency selection. The resulting `EncryptionService` owns the higher-level encryption workflow, including KMS integration. `AesGcm` is the low-level authenticated-encryption primitive used for local data encryption.

## Components

### Encryption Configuration

`EncryptionConfiguration` is a Spring `@Configuration` class that exposes the module's `EncryptionService` bean. Its implementation is available in [EncryptionConfiguration.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-core-crypto/src/main/java/com/openframe/core/crypto/config/EncryptionConfiguration.java).

The configuration reads these properties:

| Property | Default | Purpose |
| --- | --- | --- |
| `security.encryption.kms-key-template` | Empty | Enables per-tenant KMS-backed encryption when present. |
| `security.encryption.fake-kms.enabled` | `false` | Uses an in-memory KMS implementation for local runs and tests. |
| `security.encryption.required` | `false` | Requires a KMS key template and rejects fake KMS. |
| `security.encryption.tink-write.enabled` | `false` | Enables envelope-encryption writes through the KMS path. |
| `security.encryption.legacy-read.enabled` | `true` | Allows reading values protected by the legacy password and salt. |
| `security.encryption.password` | Empty | Legacy encryption password. |
| `security.encryption.salt` | Empty | Legacy encryption salt. |

The configuration converts blank legacy password and salt values to `null` when legacy reads are disabled. This prevents inactive legacy settings from being passed into the KMS-backed service.

### AES-GCM Primitive

`AesGcm` is a final, non-instantiable utility class for authenticated encryption. Its implementation is available in [AesGcm.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-core-crypto/src/main/java/com/openframe/core/crypto/internal/AesGcm.java).

Its cryptographic parameters are fixed:

- 256-bit AES keys, represented by exactly 32 raw bytes.
- `AES/GCM/NoPadding` as the JCA transformation.
- A randomly generated 96-bit nonce for every encryption operation.
- A 128-bit authentication tag.
- Optional associated data authenticated with the ciphertext but not encrypted.

The serialized ciphertext format is:

```text
[12-byte random nonce][AES-GCM ciphertext and 16-byte authentication tag]
```

The nonce is stored at the beginning of the output so the decrypt operation can recover it without external metadata. The nonce is not secret, but it must not be reused with the same key; `AesGcm` generates it with a JVM `SecureRandom` instance for every call.

## Encryption Modes

### Legacy Mode

Legacy mode is selected when `security.encryption.kms-key-template` is absent and neither strict KMS nor Tink writes are enabled. The configuration logs a warning and constructs `EncryptionService` with the configured legacy password and salt.

This mode exists for compatibility with existing deployments. It should not be selected accidentally in environments that require KMS protection, because the module only rejects it when `security.encryption.required=true` or when Tink writes are explicitly enabled.

### KMS-Backed Mode

When a key template is configured, the module selects a KMS client and calls `EncryptionService.withKms(...)`. By default, the client is obtained from an available Spring `KmsClient`; if none is available, the configuration creates a `GcpKmsClient` using default Google Cloud credentials.

The `tink-write.enabled` and `legacy-read.enabled` flags allow staged migration:

- Keep legacy reads enabled while introducing KMS-backed writes.
- Disable legacy reads only after all stored values have been migrated.
- Do not disable legacy reads without enabling Tink writes; the configuration rejects that combination.

The key template is intended to support per-tenant key selection. The higher-level `EncryptionService` uses that template and the tenant context to perform envelope-encryption operations.

### Fake KMS Mode

When `security.encryption.fake-kms.enabled=true`, the configuration supplies an in-memory `FakeKmsClient`. This mode is intended for local development and tests. It is rejected when `security.encryption.required=true`, preventing a deployment that claims to require KMS from silently using an in-memory substitute.

## Configuration Validation

Validation occurs while the Spring bean is created, so invalid security settings fail application startup rather than surfacing later during an encryption request.

```mermaid
flowchart TD
    Start["Create EncryptionService bean"] --> Template{{"Key template has text?"}}
    Template -->|"No"| Required{{"KMS required?"}}
    Required -->|"Yes"| FailRequired["Fail startup"]
    Required -->|"No"| TinkWithoutTemplate{{"Tink writes enabled?"}}
    TinkWithoutTemplate -->|"Yes"| FailTink["Fail startup"]
    TinkWithoutTemplate -->|"No"| LegacyMode["Use legacy mode"]
    Template -->|"Yes"| FakeRequired{{"Fake KMS and required?"}}
    FakeRequired -->|"Yes"| FailFake["Fail startup"]
    FakeRequired -->|"No"| LegacyPolicy{{"Legacy reads disabled and Tink writes disabled?"}}
    LegacyPolicy -->|"Yes"| FailMigration["Fail startup"]
    LegacyPolicy -->|"No"| SelectClient["Select fake or Google KMS client"]
    SelectClient --> KmsMode["Use KMS-backed mode"]
```

The following combinations are explicitly rejected:

1. No key template with `security.encryption.required=true`.
2. No key template with `security.encryption.tink-write.enabled=true`.
3. A key template with both `security.encryption.fake-kms.enabled=true` and `security.encryption.required=true`.
4. A key template with `security.encryption.legacy-read.enabled=false` while `security.encryption.tink-write.enabled=false`.
5. Invalid settings rejected by `EncryptionService.withKms(...)`, which are wrapped as an `IllegalStateException`.

## AES-GCM Data Flow

```mermaid
sequenceDiagram
    participant Caller as "Encryption caller"
    participant Aes as "AesGcm"
    participant Random as "SecureRandom"
    participant Cipher as "JCA Cipher"

    Caller->>Aes: encrypt(key, plaintext, associated data)
    Aes->>Random: Generate 12-byte nonce
    Random-->>Aes: Nonce
    Aes->>Cipher: Initialize AES-GCM with key, nonce, and AAD
    Aes->>Cipher: Encrypt plaintext
    Cipher-->>Aes: Ciphertext and authentication tag
    Aes-->>Caller: Nonce followed by sealed bytes
    Caller->>Aes: decrypt(key, serialized ciphertext, associated data)
    Aes->>Aes: Validate minimum nonce and tag length
    Aes->>Cipher: Initialize AES-GCM with recovered nonce and AAD
    Aes->>Cipher: Authenticate and decrypt
    Cipher-->>Caller: Plaintext or authentication failure
```

`decrypt` requires at least 12 nonce bytes plus 16 tag bytes. Short inputs produce an `EncryptionException` with `DECRYPTION_FAILED`. JCA failures during encryption or decryption are also translated into unchecked `EncryptionException` values with the corresponding error code.

## Error Handling

The low-level primitive distinguishes failures by operation:

- Encryption failures use `ErrorCode.ENCRYPTION_FAILED` and the message `AES-GCM encryption failed`.
- Decryption failures use `ErrorCode.DECRYPTION_FAILED` and the message `AES-GCM decryption failed`.
- Ciphertexts that are too short use `ErrorCode.DECRYPTION_FAILED` with `Ciphertext too short`.
- Invalid raw AES key lengths throw `IllegalArgumentException`; only 32-byte keys are accepted.

The configuration layer uses `IllegalStateException` for deployment errors such as missing required properties, incompatible migration flags, unavailable default credentials, or invalid KMS settings.

## Security Considerations

- Use KMS-backed mode for production deployments that require tenant-scoped key management.
- Keep the KMS key template and legacy password or salt out of source control.
- Treat `security.encryption.fake-kms.enabled=true` as a local or test-only setting.
- Set `security.encryption.required=true` in environments where falling back to legacy mode is unacceptable.
- Use associated data to bind encrypted values to relevant context when the caller's encryption contract supports it. Authentication failures then detect changes to both ciphertext and associated data.
- Do not reuse AES-GCM nonces with the same key. `AesGcm` generates a fresh nonce per encryption call; callers should not replace or replay that generation strategy.
- Do not modify the serialized nonce-plus-sealed-bytes format without coordinating a migration strategy with the higher-level `EncryptionService`.

## Runtime Dependencies

The module integrates with the following runtime abstractions visible in its configuration and implementation:

- Spring Framework for bean creation, property injection, and optional `KmsClient` lookup.
- Google Tink's `KmsClient` abstraction and GCP KMS integration.
- Google Cloud default credentials for the default `GcpKmsClient` path.
- Java Cryptography Architecture for AES-GCM and secure random generation.
- OpenFrame's exception model through `EncryptionException` and `ErrorCode`.

The module consumes the `async_nats` Rust dependency indirectly through the repository's broader ecosystem, but that dependency is unrelated to the Core Crypto implementation itself.

## Extension and Maintenance Guidance

When changing this module:

1. Preserve the startup validation invariants, particularly the constraints around required KMS, fake KMS, Tink writes, and legacy reads.
2. Treat `AesGcm.KEY_BYTES`, nonce size, tag size, and output layout as compatibility-sensitive values.
3. Add migration handling before changing how existing ciphertext is interpreted.
4. Keep cryptographic failures mapped to the existing unchecked exception and error-code model.
5. Verify both Spring bean creation paths: an explicitly provided KMS client and the default GCP client fallback.
6. Keep fake KMS behavior isolated to local and test profiles.

## Source Files

- [EncryptionConfiguration.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-core-crypto/src/main/java/com/openframe/core/crypto/config/EncryptionConfiguration.java)
- [AesGcm.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-core-crypto/src/main/java/com/openframe/core/crypto/internal/AesGcm.java)
