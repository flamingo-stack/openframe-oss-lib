# Idp Configuration

The Idp Configuration module provisions and reconciles the gateway's OAuth client in MongoDB. It runs once after application startup when explicitly enabled, creates the client when it is missing, and repairs selected settings on existing deployments. This keeps the management service and gateway aligned for authorization-code, refresh-token, Apple-native, and signup-ticket flows.

The module is published as `com.openframe.oss:openframe-idp-configuration` at version `7.3.41`.

## Responsibilities

Idp Configuration has one runtime component:

- `IdpConfigurationScheduler` — a Spring component that initializes the default gateway `RegisteredClient` and reconciles custom grants, authentication methods, and the configured client secret.

The implementation is available in [`IdpConfigurationScheduler.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-idp-configuration/src/main/java/com/openframe/management/scheduler/IdpConfigurationScheduler.java).

The module deliberately does not expose HTTP endpoints. Its behavior is a startup provisioning operation guarded by a feature property and a distributed scheduler lock.

## Architectural Position

The scheduler sits between management-service configuration and the OAuth client repository supplied by the Mongo data layer. The gateway consumes the resulting client registration when it authenticates against the authorization server.

```mermaid
flowchart LR
    Config["Management Configuration"] --> Scheduler["IdpConfigurationScheduler"]
    Scheduler --> Repository["RegisteredClientMongoRepository"]
    Repository --> Mongo["MongoDB Registered Client"]
    Mongo --> Authorization["Authorization Server"]
    Gateway["Gateway"] --> Authorization
    Gateway -->|"client ID and secret"| Authorization
    Scheduler -->|"distributed startup lock"| ShedLock["ShedLock"]
```

### Module Dependencies

The implementation assembles existing platform capabilities rather than implementing persistence or password hashing itself:

| Capability | Supplied By | Role |
| --- | --- | --- |
| Registered-client document | Mongo data common layer | Represents the persisted OAuth client, including grants, scopes, redirect URIs, token lifetimes, and security flags. |
| Registered-client repository | Mongo repository layer | Looks up the client by client ID and saves newly created or reconciled registrations. |
| Password encoding | Spring Security configuration | Hashes the configured secret and verifies whether a stored hash matches it. |
| Scheduling | Spring scheduling | Triggers initialization after startup with a five-second initial delay. |
| Distributed locking | ShedLock | Prevents multiple management instances from provisioning the same client concurrently. |

## Runtime Lifecycle

`IdpConfigurationScheduler` is conditional on the following property:

```yaml
openframe:
  management:
    idp:
      init:
        enabled: true
```

When enabled, Spring creates the component and invokes `initializeDefaultIdp()` once. The scheduled method uses a fixed delay of `Long.MAX_VALUE`, so the scheduler behaves as a startup task rather than a recurring reconciliation loop. Its initial delay is five seconds.

The method is protected by the lock named `IdpConfigurationScheduler_initializeDefaultIdp`. The lock may be held for at most ten minutes and at least one minute. If initialization fails, the exception is logged and rethrown so the hosting application can observe the startup failure.

```mermaid
sequenceDiagram
    participant Spring as "Spring Scheduler"
    participant Lock as "ShedLock"
    participant Scheduler as "IdpConfigurationScheduler"
    participant Repository as "RegisteredClientMongoRepository"
    participant Mongo as "MongoDB"
    Spring->>Lock: Acquire startup lock
    Lock-->>Spring: Lock granted
    Spring->>Scheduler: initializeDefaultIdp()
    Scheduler->>Repository: findByClientId(gatewayClientId)
    Repository->>Mongo: Read registered client
    Mongo-->>Repository: Existing client or empty result
    alt Client is absent
        Scheduler->>Scheduler: Build and encode client secret
        Scheduler->>Repository: save(new MongoRegisteredClient)
        Repository->>Mongo: Insert registered client
    else Client exists
        Scheduler->>Scheduler: Reconcile grants, auth methods, and secret
        Scheduler->>Repository: save(client) when changed
        Repository->>Mongo: Update registered client when changed
    end
    Scheduler-->>Spring: Initialization completes
    Spring->>Lock: Release startup lock
```

## Client Creation

When no client has the configured client ID, `create()` builds a `MongoRegisteredClient` with the following policy:

| Setting | Value | Purpose |
| --- | --- | --- |
| Client ID | `openframe.gateway.oauth.client-id` | Identifies the gateway OAuth client. |
| Client secret | Encoded `openframe.gateway.oauth.client-secret` | Authenticates the confidential gateway client without storing the raw secret. |
| Authentication method | `client_secret_basic` | Requires the gateway to authenticate with HTTP Basic credentials. |
| Grant types | `authorization_code`, `refresh_token`, Apple-native grant, signup-ticket grant | Enables standard browser/mobile flows and OpenFrame-specific exchanges. |
| Redirect URI | `openframe.gateway.oauth.redirect-uri` | Receives the authorization response from the authorization server. |
| Scopes | `openid`, `profile`, `email`, `offline_access` | Enables identity claims and refresh-token-based sessions. |
| Proof key | Required | Enforces PKCE for authorization-code exchanges. |
| Authorization consent | Not required | Avoids an additional consent screen for this managed client. |
| Access-token lifetime | `security.oauth2.token.access.expiration-seconds` | Controls the access-token time to live. |
| Refresh-token lifetime | `security.oauth2.token.refresh.expiration-seconds` | Controls the refresh-token time to live. |
| Refresh-token reuse | Disabled | Requires a new refresh token for each refresh operation. |

The two custom grant identifiers are:

- `urn:openframe:params:oauth:grant-type:apple-native` for the native Sign in with Apple exchange.
- `urn:openframe:params:oauth:grant-type:signup-ticket` for redeeming a bound mobile signup ticket.

## Reconciliation Behavior

If a client already exists, the scheduler intentionally performs a narrow reconciliation rather than replacing the complete document. It updates only settings that are required to keep current deployments compatible:

1. **Custom grants** — Adds both OpenFrame-specific grants if they are missing. A null grant collection is treated as empty. Existing standard grants and other values are preserved.
2. **Authentication methods** — Replaces the stored set with `client_secret_basic`. The `none` method is intentionally removed because PKCE alone must not allow an attacker to redeem an authorization code for this confidential client.
3. **Client secret** — Uses `PasswordEncoder.matches()` to test the configured secret against the stored hash. If the hash is missing or does not match, the scheduler stores a newly encoded secret.

Redirect URIs, scopes, token lifetimes, PKCE configuration, consent behavior, and refresh-token reuse are set during creation but are not reconciled for an existing client. Changes to those values therefore require an explicit data migration or a separate provisioning mechanism.

```mermaid
flowchart TD
    Start["Startup initialization"] --> Lookup["Find client by configured ID"]
    Lookup --> Exists{{"Client exists?"}}
    Exists -->|"No"| Create["Create complete client registration"]
    Create --> Encode["Encode configured secret"]
    Encode --> SaveNew["Save new registration"]
    Exists -->|"Yes"| Grants["Add missing custom grants"]
    Grants --> Methods["Synchronize authentication methods"]
    Methods --> Secret["Compare and rotate secret hash"]
    Secret --> Changed{{"Any setting changed?"}}
    Changed -->|"No"| Noop["Log that registration is current"]
    Changed -->|"Yes"| SaveExisting["Save reconciled registration"]
    SaveNew --> Complete["Initialization complete"]
    Noop --> Complete
    SaveExisting --> Complete
```

## Configuration Inputs

The scheduler reads all of its operational inputs from Spring properties:

| Property | Required When Enabled | Used By | Notes |
| --- | --- | --- | --- |
| `openframe.gateway.oauth.client-id` | Yes | Lookup, create, logging | Must identify the gateway registration consistently across management and gateway services. |
| `openframe.gateway.oauth.client-secret` | Yes | Create and reconciliation | The raw value is encoded before persistence and is compared against the stored hash during rotation. |
| `openframe.gateway.oauth.redirect-uri` | Yes for first creation | Client creation | Stored as the registration's only redirect URI during creation. |
| `security.oauth2.token.access.expiration-seconds` | Yes for first creation | Client creation | Sets the access-token TTL in seconds. |
| `security.oauth2.token.refresh.expiration-seconds` | Yes for first creation | Client creation | Sets the refresh-token TTL in seconds. |
| `openframe.management.idp.init.enabled` | Yes to activate module | Conditional bean creation | Must be `true`; other values prevent the component from being created. |

A minimal configuration shape is:

```yaml
openframe:
  management:
    idp:
      init:
        enabled: true
  gateway:
    oauth:
      client-id: gateway-client
      client-secret: change-me
      redirect-uri: https://gateway.example.com/oauth/callback

security:
  oauth2:
    token:
      access:
        expiration-seconds: 900
      refresh:
        expiration-seconds: 2592000
```

The example values are illustrative. Deployments must supply environment-specific values, protect the secret, and use a redirect URI that is registered for the actual gateway.

## Security Considerations

- The gateway is treated as a confidential OAuth client. Only `client_secret_basic` is accepted after reconciliation.
- PKCE is required for newly created registrations, providing protection for authorization-code exchanges in addition to client authentication.
- The raw client secret is never written to MongoDB; only the password-encoder output is persisted.
- Secret rotation is coordinated across management and gateway services. Management updates the stored hash at startup, while gateways read their configured secret at their own startup. Restart both sides together to avoid temporary `invalid_client` failures.
- Missing custom grants can cause the token endpoint to reject Apple-native or signup-ticket exchanges with `unauthorized_client`; reconciliation repairs this migration case.
- Initialization logs include the client ID and redirect URI, but not the raw secret.

## Failure And Recovery Behavior

If the repository lookup, document save, password encoding, or another operation throws a `RuntimeException`, the scheduler logs a failure containing the configured client ID and rethrows the exception. Because the job is startup-oriented and uses a distributed lock, operators should inspect MongoDB connectivity, property resolution, lock-provider health, and password-encoder configuration before retrying the management service.

Common operational outcomes are:

| Symptom | Likely Cause | Recovery |
| --- | --- | --- |
| No client is created | `openframe.management.idp.init.enabled` is not `true`, or the component did not start | Enable the property and restart the management service. |
| `unauthorized_client` for a custom flow | A legacy client lacks one or both custom grants | Restart with initialization enabled and verify the client document was updated. |
| `invalid_client` after secret rotation | Gateway and management services use different secret values | Update both configurations and restart management and all gateways together. |
| Existing client is not fully updated | Reconciliation is intentionally limited to grants, authentication methods, and secret | Apply an explicit migration for redirect URIs, scopes, token TTLs, or other creation-only settings. |
| Concurrent initialization attempts | Multiple management instances started together | Verify the ShedLock provider and lock collection; the named lock should serialize initialization. |

## Observability And Maintenance

The scheduler emits informational logs for creation, no-op reconciliation, and updates. Update logs report whether custom grants, authentication methods, or the secret changed. Error logs include the client ID and exception details.

For maintainers, the key invariants are:

- Keep the custom grant constants synchronized with the grant authentication-token implementations in the authorization service.
- Preserve password hashing and `matches()`-based comparison; never compare or persist plaintext secrets.
- Treat changes to the `GRANTS`, `AUTHENTICATION_METHODS`, and `SCOPES` sets as compatibility changes for every deployment that consumes the published module.
- Preserve the distributed lock when changing startup timing or deployment topology.
- If reconciliation expands to additional fields, document whether existing tenant data is migrated in place or remains creation-only.

## Integration Summary

At runtime, Idp Configuration is a small management-service bootstrap module with a high security impact. It converts deployment properties into a durable OAuth client registration, repairs migration-sensitive authorization settings, and coordinates secret rotation. The authorization server and gateway depend on the resulting MongoDB record, while the module itself depends on the Mongo data repository, Spring scheduling, Spring Security password encoding, and ShedLock infrastructure.
