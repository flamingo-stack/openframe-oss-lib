# Idp Configuration

The Idp Configuration module provisions and reconciles the gateway's OAuth client in MongoDB. It runs as a conditional Spring component during application startup, ensuring that the client has the grants, authentication method, redirect URI, scopes, proof-key policy, token lifetimes, and secret required by the OpenFrame gateway.

The module is intentionally small: `IdpConfigurationScheduler` is the only module component. Its value comes from making identity-provider configuration repeatable and safe across first-time installations, existing deployments, and client-secret rotation.

## Module Responsibilities

Idp Configuration has four primary responsibilities:

- Create the default gateway OAuth client when no client with the configured client ID exists.
- Add custom grants to clients created by older deployments.
- Enforce confidential-client authentication with `client_secret_basic`.
- Replace the stored client-secret hash when the configured gateway secret changes.

The scheduler does not implement the OAuth protocol itself. It prepares the persisted `MongoRegisteredClient` consumed by the authorization and token-processing layers elsewhere in the platform.

## Position in the Platform

The module is published as the Maven artifact `com.openframe.oss:openframe-idp-configuration` at version `7.3.41`. It uses the Mongo-backed OAuth client repository and Spring Security's `PasswordEncoder` to establish the client state required by the gateway.

```mermaid
flowchart LR
    Config["Application Configuration"] --> Scheduler["Idp Configuration Scheduler"]
    Scheduler --> Repository["Registered Client Mongo Repository"]
    Repository --> Mongo["MongoDB OAuth Client Document"]
    Mongo --> Authorization["Authorization and Token Processing"]
    Gateway["OpenFrame Gateway"] -->|"client ID, secret, redirect URI"| Config
    Scheduler --> Encoder["Spring Security Password Encoder"]
    Encoder -->|"hashed client secret"| Repository
```

## Core Component

### Idp Configuration Scheduler

`com.openframe.management.scheduler.IdpConfigurationScheduler` is a Spring `@Component` with constructor-injected collaborators and configuration values injected with `@Value`.

The component is enabled only when the following property is explicitly set to `true`:

```yaml
openframe:
  management:
    idp:
      init:
        enabled: true
```

This opt-in condition prevents the initializer from changing OAuth client state in applications that do not intend to manage the default identity-provider client.

The scheduler method is configured as follows:

- `@Scheduled(fixedDelay = Long.MAX_VALUE, initialDelay = 5000)`: starts five seconds after application startup and is effectively a one-shot task.
- `@SchedulerLock`: coordinates initialization across application instances using the lock name `IdpConfigurationScheduler_initializeDefaultIdp`.
- `lockAtMostFor = "10m"`: bounds the duration of a distributed lock.
- `lockAtLeastFor = "1m"`: keeps the lock held for at least one minute to reduce immediate duplicate attempts.

## Initialization Flow

At startup, `initializeDefaultIdp()` looks up the configured gateway client ID. The result determines whether the module creates a new client or reconciles an existing client.

```mermaid
flowchart TD
    Start["Application Startup"] --> Enabled{"Initializer Enabled?"}
    Enabled -->|"No"| Skip["Do Not Initialize OAuth Client"]
    Enabled -->|"Yes"| Delay["Wait Five Seconds"]
    Delay --> Lock["Acquire ShedLock"]
    Lock --> Lookup["Find Client by Configured Client ID"]
    Lookup --> Exists{"Client Found?"}
    Exists -->|"No"| Create["Create Registered Client"]
    Exists -->|"Yes"| Reconcile["Reconcile Existing Client"]
    Create --> Save["Save Client to MongoDB"]
    Reconcile --> Changes{"State Changed?"}
    Changes -->|"No"| Complete["Log Already Configured"]
    Changes -->|"Yes"| Save
    Save --> Complete
```

### Creation Path

When the repository does not contain the configured client ID, `create()` builds a `MongoRegisteredClient` with the following state:

| Field | Configured or enforced value |
| --- | --- |
| Client ID | `openframe.gateway.oauth.client-id` |
| Client secret | Password-encoded `openframe.gateway.oauth.client-secret` |
| Authentication methods | `client_secret_basic` |
| Grant types | `authorization_code`, `refresh_token`, the Apple native grant, and the signup-ticket grant |
| Redirect URIs | The configured gateway redirect URI |
| Scopes | `openid`, `profile`, `email`, and `offline_access` |
| Proof key | Required |
| Authorization consent | Not required |
| Access-token lifetime | `security.oauth2.token.access.expiration-seconds` |
| Refresh-token lifetime | `security.oauth2.token.refresh.expiration-seconds` |
| Refresh-token reuse | Disabled |

The raw client secret is never persisted. The scheduler passes it through `PasswordEncoder.encode()` before saving the document.

### Reconciliation Path

When a client already exists, `reconcile()` performs three targeted checks:

1. `addMissingCustomGrants()` adds any missing custom grant types while retaining existing grants.
2. `syncAuthenticationMethods()` replaces the client's authentication-method set with `client_secret_basic` when it differs.
3. `syncClientSecret()` compares the configured secret with the stored hash and replaces the hash only when the value no longer matches.

The reconciliation path does not rebuild the complete client document. In particular, it does not overwrite redirect URIs, scopes, token lifetimes, proof-key requirements, consent settings, or refresh-token reuse settings for an existing client. This makes its migration behavior deliberately narrow: it repairs compatibility-sensitive grants and authentication credentials without broadly rewriting existing client configuration.

## OAuth Policy

The scheduler defines four grant types:

- `authorization_code`: the standard browser-based authorization-code flow.
- `refresh_token`: renewal of an existing authorization.
- `urn:openframe:params:oauth:grant-type:apple-native`: exchange for the native Sign in with Apple flow.
- `urn:openframe:params:oauth:grant-type:signup-ticket`: redemption of a bound mobile signup ticket.

The two OpenFrame-specific values are grouped as custom grants for migration. Existing clients receive these grants if they are absent, because otherwise the token endpoint can reject the corresponding exchange with `unauthorized_client`.

Only `client_secret_basic` is allowed for client authentication. The `none` method is intentionally excluded: allowing it would permit an authorization-code redemption using only PKCE, rather than requiring the gateway's confidential-client secret.

Proof keys are required for newly created clients through `requireProofKey(true)`. Authorization consent is disabled because the gateway is a managed first-party client rather than an end-user-selected third-party application.

```mermaid
flowchart TD
    Gateway["Gateway OAuth Request"] --> AuthMethod{"Client Authentication"}
    AuthMethod -->|"client_secret_basic"| GrantCheck["Validate Requested Grant"]
    AuthMethod -->|"none or unsupported"| RejectClient["Reject Client Authentication"]
    GrantCheck --> Standard["Authorization Code or Refresh Token"]
    GrantCheck --> Apple["Apple Native Grant"]
    GrantCheck --> Signup["Signup Ticket Grant"]
    Standard --> Proof["Apply Proof-Key and Client Policy"]
    Apple --> Proof
    Signup --> Proof
    Proof --> Token["Issue or Refresh Token"]
```

## Secret Handling and Rotation

The configured gateway secret and the persisted client secret have different representations:

- The gateway reads the configured secret at its own startup.
- Idp Configuration reads the same configured value in the management application.
- MongoDB stores only the password-encoded hash.
- `PasswordEncoder.matches()` determines whether the current configuration matches the persisted hash.

If the comparison fails, the scheduler encodes the new secret and saves the updated client. This supports secret rotation without storing plaintext credentials.

Rotation requires coordinated restarts. Management must run the initializer with the new secret, and all gateways must load that same new secret. During a mismatch, token exchange, refresh, and revoke operations can be rejected as `invalid_client` until both sides use the same value.

## Data And Dependency Relationships

The direct runtime dependencies of the component are:

| Dependency | Role |
| --- | --- |
| `RegisteredClientMongoRepository` | Looks up and persists the gateway's registered OAuth client. |
| `MongoRegisteredClient` | Mongo-backed representation of the OAuth client configuration. |
| `PasswordEncoder` | Hashes new secrets and verifies configured secrets against stored hashes. |
| Spring `@Scheduled` | Triggers the initialization attempt after startup. |
| ShedLock `@SchedulerLock` | Prevents competing instances from initializing the same client concurrently. |
| Spring `@ConditionalOnProperty` | Enables the component only when Idp Configuration initialization is explicitly enabled. |

The repository and document belong to the Mongo OAuth persistence layer. They provide the storage boundary; the scheduler owns the policy values and reconciliation decisions.

```mermaid
classDiagram
    class IdpConfigurationScheduler {
        +initializeDefaultIdp()
        -create()
        -reconcile(client)
        -addMissingCustomGrants(client)
        -syncAuthenticationMethods(client)
        -syncClientSecret(client)
    }
    class RegisteredClientMongoRepository {
        +findByClientId(clientId)
        +save(client)
    }
    class MongoRegisteredClient {
        +clientId
        +clientSecret
        +authenticationMethods
        +grantTypes
        +redirectUris
        +scopes
        +tokenLifetimes
    }
    class PasswordEncoder {
        +encode(secret)
        +matches(rawSecret, encodedSecret)
    }
    IdpConfigurationScheduler --> RegisteredClientMongoRepository : uses
    IdpConfigurationScheduler --> PasswordEncoder : hashes and verifies
    RegisteredClientMongoRepository --> MongoRegisteredClient : persists
```

## Configuration Inputs

The module expects the following application properties:

| Property | Purpose | Used During |
| --- | --- | --- |
| `openframe.management.idp.init.enabled` | Enables the initializer when set to `true`. | Bean creation |
| `openframe.gateway.oauth.client-id` | Identifies the gateway's registered OAuth client. | Lookup and creation |
| `openframe.gateway.oauth.client-secret` | Shared confidential-client secret. | Creation and reconciliation |
| `openframe.gateway.oauth.redirect-uri` | Allowed gateway callback URI. | Creation |
| `security.oauth2.token.access.expiration-seconds` | Access-token time-to-live. | Creation |
| `security.oauth2.token.refresh.expiration-seconds` | Refresh-token time-to-live. | Creation |

The creation path consumes all six gateway and token properties. The reconciliation path consumes the client ID, client secret, and the repository; it repairs only grants, authentication methods, and the secret.

## Failure Behavior And Operational Signals

`initializeDefaultIdp()` wraps the lookup and mutation operation in a `try` block. Any `RuntimeException` is logged with the gateway client ID and rethrown. Re-throwing allows the surrounding scheduling and application infrastructure to observe initialization failure rather than silently treating an incomplete identity-provider setup as successful.

The component emits these useful log outcomes:

- `Created default RegisteredClient`: a new client was persisted.
- `Registered OAuth client already exists`: no reconciliation change was needed.
- `Updated RegisteredClient`: one or more grants, authentication methods, or the secret were changed.
- `Failed to initialize default IdP client`: repository or configuration processing failed.

Because initialization is effectively one-shot, a failed startup should be investigated and retried through the application's normal restart or scheduling recovery process. Operators should verify the following before retrying:

- Idp Configuration initialization is enabled.
- MongoDB is reachable and the OAuth repository is available.
- The gateway client ID is stable and correct.
- The configured redirect URI is the intended callback.
- Management and gateway instances use the same client secret.
- The ShedLock provider is available when multiple management instances run concurrently.

## Compatibility And Migration Notes

The reconciliation logic is designed for deployments created before the OpenFrame-specific grants and stricter authentication policy were introduced.

- A null grant collection is treated as empty before custom grants are added.
- Existing standard grants are retained when custom grants are merged.
- Existing authentication methods are replaced rather than augmented, removing legacy `none` authentication.
- A secret is updated only when `matches()` returns false, avoiding needless writes and hash churn.
- A client that is already compliant is not saved again.

This behavior makes repeated startup checks idempotent for compliant clients while still repairing the known migration states.

## Extension Guidelines

Changes to Idp Configuration should preserve the separation between provisioning and OAuth protocol execution:

- Add or change policy constants only when the authorization server and token exchange implementation support the corresponding values.
- Treat grant-type changes as compatibility migrations and update the reconciliation path for existing clients.
- Never log raw client secrets.
- Keep password comparison through `PasswordEncoder.matches()` rather than comparing encoded strings directly.
- Consider coordinated gateway and management rollout requirements whenever client authentication changes.
- Preserve the distributed lock when changing initialization timing or deployment topology.

## Summary

Idp Configuration is a startup-time provisioning and migration component for the OpenFrame gateway's OAuth client. It creates a secure, PKCE-enabled confidential client on first use and performs narrowly scoped reconciliation on later starts. MongoDB supplies persistence, Spring Security supplies secret hashing and verification, and ShedLock prevents competing management instances from applying the initialization concurrently.
