# Core Crypto

## Overview

The Core Crypto module provides the encryption foundation for OpenFrame services. It combines Spring configuration, AES-256-GCM authenticated encryption, and Cloud KMS integration points to protect tenant secrets and other sensitive values.

The module publishes the Maven artifact `com.openframe.oss:openframe-core-crypto` at version `7.3.41`. Its primary responsibilities are:

- Constructing the application `EncryptionService` from Spring properties.
- Supporting per-tenant envelope encryption through a Cloud KMS key template.
- Preserving a legacy password-and-salt mode for compatibility and controlled migration.
- Providing AES-256-GCM primitives with random nonces and authenticated associated data.
- Supplying deterministic, in-memory KMS behavior for local tests and key-rotation tests.

The supplied Core Crypto component set contains three implementation areas:

- `EncryptionConfiguration` in the configuration package.
- `AesGcm` in the internal package.
- `FakeVersionedKms` in the KMS package.

`EncryptionService`, `DekWrapper`, `GcpDekWrapper`, and the non-versioned fake KMS client are referenced by the supplied configuration and test implementation, but their source definitions were not part of the supplied component set. This document therefore describes those types only at the integration boundary visible from the provided code.

## Architecture Overview

Core Crypto separates policy selection, cryptographic primitives, and key-management behavior. Spring configuration selects the operating mode, the AES helper performs authenticated encryption, and a KMS implementation wraps or unwraps data-encryption keys when envelope encryption is enabled.

```mermaid
flowchart TD
    Application["OpenFrame Service"] --> Configuration["EncryptionConfiguration"]
    Configuration --> Mode{"KMS key template configured?"}
    Mode -->|"No"| Legacy["Legacy EncryptionService"]
    Mode -->|"Yes"| Envelope["KMS-backed EncryptionService"]
    Configuration --> KmsSelection{"Fake KMS enabled?"}
    KmsSelection -->|"Yes"| Fake["In-memory KMS"]
    KmsSelection -->|"No"| Gcp["Google Cloud KMS client"]
    Envelope --> KmsSelection
    Envelope --> Aes["AesGcm"]
    Fake --> Aes
    Versioned["FakeVersionedKms"] --> Aes
```

The module does not expose controllers or persistence. It is a library consumed by application modules that need a consistent encryption policy and key-management abstraction.

## Component Responsibilities

### Encryption Configuration

`com.openframe.core.crypto.config.EncryptionConfiguration` is a Spring `@Configuration` class that creates the module's encryption beans.

Its `encryptionService` bean evaluates the following properties:

| Property | Default | Purpose |
|---|---:|---|
| `security.encryption.kms-key-template` | Empty | Selects the Cloud KMS envelope-encryption mode when populated. |
| `security.encryption.fake-kms.enabled` | `false` | Replaces Cloud KMS with an in-memory implementation for local and test runs. |
| `security.encryption.required` | `false` | Requires a KMS key template and rejects fake KMS. |
| `security.encryption.tink-write.enabled` | `false` | Enables envelope-encryption writes when a KMS template is configured. |
| `security.encryption.legacy-read.enabled` | `true` | Allows reads using the legacy password and salt while migration is in progress. |
| `security.encryption.password` | Empty | Legacy encryption password, used only when legacy reads remain enabled. |
| `security.encryption.salt` | Empty | Legacy encryption salt, used only when legacy reads remain enabled. |

The configuration has two main paths:

1. **Legacy mode.** When the KMS key template is blank, the bean creates an `EncryptionService` with the legacy password and salt. It logs a warning because no Cloud KMS key template is configured.
2. **KMS-backed mode.** When the template is present, the bean chooses either the in-memory fake KMS or a `KmsClient` supplied by Spring. If no client is available, it constructs a GCP KMS client using default credentials. It then creates an `EncryptionService` through its KMS-aware factory.

The configuration also creates a lazy `DekWrapper` bean. It uses an in-memory fake wrapper when fake KMS is enabled and otherwise obtains a GCP-backed wrapper through default credentials.

### AES-GCM Primitive

`com.openframe.core.crypto.internal.AesGcm` is a final utility class that implements the module's low-level authenticated encryption format.

Its fixed cryptographic parameters are:

- AES-256 keys, exactly 32 bytes.
- AES/GCM/NoPadding transformation.
- Random 96-bit nonces.
- 128-bit authentication tags.
- Optional associated data authenticated by GCM but not included in the ciphertext body.

The serialized ciphertext format is:

```text
[12-byte random nonce][AES-GCM ciphertext and 16-byte authentication tag]
```

`newKey` creates a cryptographically random 32-byte key. `key` validates raw key length and creates an AES `SecretKey`. `encrypt` generates a fresh nonce for every operation, authenticates the associated data, and prefixes the nonce to the sealed output. `decrypt` extracts the nonce, validates the minimum ciphertext length, authenticates the associated data, and returns the plaintext.

Invalid key lengths fail with `IllegalArgumentException`. JCA failures during encryption become `EncryptionException` values with `ENCRYPTION_FAILED`; failures during decryption, including authentication failures, become `EncryptionException` values with `DECRYPTION_FAILED`.

### Versioned Fake KMS

`com.openframe.core.crypto.kms.FakeVersionedKms` implements both Tink's `KmsClient` and the module's `DekWrapper` abstraction. It is intended for tests of rewrapping and key rotation rather than production use.

The implementation maintains:

- A primary key version, initially version `1`.
- A set of disabled key versions.
- Counters for wrap and unwrap calls.
- A failure switch that simulates an unavailable KMS service.

Every wrapped value starts with one byte containing the key version. The remaining bytes are an AES-GCM ciphertext. A version-specific AES key is derived deterministically from the key URI and version using HMAC-SHA-256 over a fixed test seed. This makes the fake repeatable while keeping each key URI and version logically separate.

`rotate` increments the primary version. New wraps use the new primary version, while existing values can still be opened until their version is disabled. `disable` prevents further use of a selected version. `failing(true)` simulates a service outage and causes KMS operations to report an unavailable condition.

The fake exposes `wrapCalls` and `unwrapCalls` so tests can assert that a rewrap workflow actually contacted KMS and did not silently bypass key management.

## Configuration State Machine

The configuration intentionally rejects unsafe or contradictory combinations instead of silently selecting a fallback.

```mermaid
flowchart TD
    Start["Read encryption properties"] --> Template{"KMS key template has text?"}
    Template -->|"No"| Required{"Encryption required?"}
    Required -->|"Yes"| FailRequired["Fail startup: template is required"]
    Required -->|"No"| TinkWithoutTemplate{"Tink writes enabled?"}
    TinkWithoutTemplate -->|"Yes"| FailTink["Fail startup: Tink writes need a template"]
    TinkWithoutTemplate -->|"No"| Legacy["Create legacy EncryptionService"]
    Template -->|"Yes"| FakeAndRequired{"Fake KMS and required?"}
    FakeAndRequired -->|"Yes"| FailFake["Fail startup: fake KMS is not allowed"]
    FakeAndRequired -->|"No"| LegacyRead{"Legacy reads disabled and Tink writes disabled?"}
    LegacyRead -->|"Yes"| FailMigration["Fail startup: migration settings are incomplete"]
    LegacyRead -->|"No"| Client["Select fake or GCP KMS client"]
    Client --> Service["Create KMS-backed EncryptionService"]
```

### Invalid Combinations

The following conditions cause startup failure:

- `security.encryption.required=true` without `security.encryption.kms-key-template`.
- `security.encryption.tink-write.enabled=true` without a KMS key template.
- `security.encryption.fake-kms.enabled=true` together with `security.encryption.required=true`.
- `security.encryption.legacy-read.enabled=false` while `security.encryption.tink-write.enabled=false`.
- Invalid KMS-aware encryption settings rejected by the `EncryptionService` factory.
- Failure to construct the GCP KMS client using default credentials.

Blank legacy password and salt values are normalized to `null` when legacy reads are disabled. This prevents disabled legacy-read mode from retaining unused legacy credentials in the constructed service.

## Envelope Encryption Flow

The visible configuration and fake KMS implementation imply a conventional envelope-encryption flow. The application-level encryption service owns the data-encryption key, while KMS protects that key under the configured tenant key URI.

```mermaid
sequenceDiagram
    participant Service as "Encryption Service"
    participant Aes as "AesGcm"
    participant Kms as "KMS Client"
    participant Store as "Protected Value Store"

    Service->>Aes: Generate data-encryption key
    Service->>Aes: Encrypt plaintext with associated data
    Aes-->>Service: Nonce, ciphertext, and tag
    Service->>Kms: Wrap data-encryption key
    Kms-->>Service: Wrapped key
    Service->>Store: Persist wrapped key and encrypted value
    Store-->>Service: Load wrapped key and encrypted value
    Service->>Kms: Unwrap data-encryption key
    Kms-->>Service: Data-encryption key
    Service->>Aes: Decrypt and authenticate value
    Aes-->>Service: Plaintext
```

The exact persisted envelope format and tenant-associated data are owned by `EncryptionService`, which was not included in the supplied source. Callers should therefore use that service abstraction rather than construct the envelope format themselves.

## Security Properties

### Confidentiality and Integrity

AES-GCM provides confidentiality and integrity for the plaintext. The authentication tag covers both the ciphertext and the associated data. A caller that supplies different associated data during decryption will receive an authentication failure rather than plaintext.

### Nonce Handling

`AesGcm` generates a fresh 12-byte nonce with `SecureRandom` for every encryption call and stores it at the beginning of the ciphertext. Decryption does not regenerate or guess the nonce; it reads the prefixed value.

### Key Validation

Only 32-byte raw keys are accepted. This prevents accidental use of AES-128 or AES-192 material through this helper and makes the intended AES-256 profile explicit.

### Failure Semantics

The module uses unchecked `EncryptionException` failures so callers do not need to propagate checked JCA exceptions through application boundaries. The error code distinguishes encryption failure, decryption or authentication failure, and unavailable encryption-key material.

The fake versioned KMS maps an unavailable service to `ENCRYPTION_KEY_UNAVAILABLE`. A ciphertext authenticated with the wrong key URI is reported as a decryption failure, while disabled or unavailable key versions surface as KMS availability or general-security failures translated by the wrapper.

## Key Rotation and Rewrapping

The versioned fake models a rotation lifecycle:

1. Version `1` is primary and receives new wraps.
2. `rotate` creates the next primary version.
3. New values use the new version.
4. Existing values remain readable through their embedded version.
5. A rewrap job can unwrap an old value and wrap the same key with the current primary version.
6. `disable` prevents use of a retired version after migration is complete.

```mermaid
flowchart LR
    Old["Ciphertext tagged with version 1"] --> Unwrap["Unwrap with version 1"]
    Rotate["Rotate primary to version 2"] --> Wrap["Wrap with version 2"]
    Unwrap --> Wrap
    Wrap --> New["Ciphertext tagged with version 2"]
    New --> Disable["Disable version 1 after migration"]
```

The `wrapCalls` and `unwrapCalls` counters make this lifecycle observable in tests. They can verify that a rewrap operation performs one or more expected KMS interactions and that failures are handled without falsely marking a value as migrated.

## Operational Guidance

### Production Configuration

Use a real KMS key template and real GCP credentials in production. Set `security.encryption.required=true` to prevent accidental fallback to legacy mode. Enable Tink or envelope writes according to the migration plan, and disable legacy reads only after all legacy values have been migrated and verified.

Do not enable `security.encryption.fake-kms.enabled` in a required production configuration. The configuration rejects that combination deliberately.

### Local Development and Tests

For local runs and tests, the fake KMS option avoids a dependency on Google Cloud credentials. The configuration logs a warning when the fake is selected. `FakeVersionedKms` is especially useful for tests that need explicit key rotation, version disabling, simulated outages, and KMS call assertions.

### Migration Strategy

A safe migration normally keeps legacy reads enabled while new envelope writes are introduced:

1. Configure a KMS key template.
2. Keep `security.encryption.legacy-read.enabled=true`.
3. Enable `security.encryption.tink-write.enabled=true`.
4. Rewrap or rewrite existing legacy values through the owning service workflow.
5. Verify that no legacy values remain.
6. Set `security.encryption.legacy-read.enabled=false`.

The configuration prevents the final step unless envelope writes are enabled, avoiding a deployment that can neither read legacy data nor produce replacement ciphertext.

## Testing Considerations

Tests around this module should cover:

- Random nonce generation and successful round trips.
- Rejection of raw keys that are not 32 bytes.
- Rejection of truncated ciphertext.
- Authentication failure when ciphertext or associated data changes.
- Legacy-mode startup when no KMS template is configured.
- Startup failure for each invalid property combination.
- Selection of fake versus GCP-backed KMS behavior.
- Rotation from one fake KMS version to another.
- Disabled-version behavior.
- Simulated KMS unavailability.
- Verification of wrap and unwrap call counts.

The fake implementations should remain confined to local and test environments. They provide deterministic behavior for assertions but do not represent the security boundary or availability characteristics of Cloud KMS.

## Module Boundaries

Core Crypto is a lower-level library. It supplies encryption configuration and primitives, while application modules decide which domain values require protection and how encrypted values are persisted. The supplied tree identifies `openframe-core-crypto` as a standalone module; no child sub-modules were provided for this documentation run.

For deployment and service-specific usage, refer to the consuming service's configuration documentation and the `EncryptionService` contract available in the dependency set used by that service.
