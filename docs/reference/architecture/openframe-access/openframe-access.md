# Openframe Access

Openframe Access is the Spring Boot access-resolution module for tenant-aware authorization. It converts users, API keys, roles, and customer scopes stored in MongoDB into the security model used by OpenFrame services. It also provides the runtime hooks needed to enforce that model across servlet requests, customer-scoped MongoDB access, scheduled work, and Kafka consumers.

The module is published as `com.openframe.oss:openframe-access:7.3.41`.

## Purpose and Responsibilities

Openframe Access has four primary responsibilities:

- Resolve staff, Mingo, and API-key principals into `Access.WithRole` values.
- Translate persisted assignments, built-in roles, custom roles, and scope records into access levels and customer scopes.
- Cache access decisions briefly while supporting immediate local and cross-pod invalidation.
- Integrate access enforcement with Spring Boot auto-configuration and system-entry-point handling.

The module is deliberately separate from the lower-level security model. Types such as `Access`, `AccessLevels`, `Area`, `Level`, `CustomerScope`, `BuiltInRole`, and `PrincipalType` come from the security-core layer. Mongo repositories and persisted documents come from the data-mongo modules. Openframe Access assembles those contracts into a usable service-level policy.

## Architecture Overview

```mermaid
flowchart LR
    Config["Spring Boot Auto-Configuration"] --> Resolver["Access Resolver"]
    Request["Authenticated Request"] --> Token["Token Access"]
    Token --> Resolver
    Mingo["Mingo Access"] --> Token
    Resolver --> Users["User Repository"]
    Resolver --> Keys["API Key Repository"]
    Resolver --> Roles["Role Repository"]
    Users --> Mapper["Access Mapper"]
    Keys --> Mapper
    Roles --> Mapper
    Mapper --> Decision["Access With Role"]
    Decision --> Security["Security-Core Enforcement"]
    Resolver --> Cache["Per-Pod Caffeine Cache"]
    Cache --> Redis["Optional Redis Invalidation"]
    Redis --> Peers["Other Service Pods"]
    Jobs["Scheduled or Kafka Entry Point"] --> System["System Job Context"]
    System --> Scope["Customer Scope Backstop"]
    Decision --> Scope
```

### Runtime Participants

| Participant | Responsibility |
|---|---|
| `AccessAutoConfiguration` | Registers access resolution, token access, customer-scope enforcement, system-entry-point aspects, and cache invalidation when the access mode is enabled. |
| `AccessResolver` | Loads users, API keys, and roles from repositories and caches resolved decisions. |
| `AccessMapper` | Performs the pure conversion from stored documents to the security model. |
| `RoleLookup` | Abstracts custom-role and built-in-role-override lookup for the mapper. |
| `SystemEntryPoints` | Marks scheduled, explicitly system-run, and Kafka listener work as system jobs. |
| `MingoAccessAutoConfiguration` | Selects token-role behavior when access mode is off and store-backed behavior when it is shadow or enforce. |

## Access Modes

The module is controlled by `openframe.access.mode`.

| Mode | Behavior |
|---|---|
| Off, blank, or missing | No store-backed resolver is required for Mingo access. Mingo uses roles already present on the authentication token. The access auto-configuration does not create the resolver, cache, Redis subscription, or customer-scope backstop. |
| `shadow` | Store-backed access is resolved for the configured access integration, but customer filtering remains non-enforcing. This allows deployments to observe the store-derived decision while retaining the existing behavior. |
| `enforce` | Store-backed access is authoritative. Customer-scoped access is applied, missing callers fail closed by default, and system entry points are explicitly allowed through the system-job context. |

`AccessAutoConfiguration` is conditional on the access mode being on, the relevant repository classes being present, and `UserRepository`, `ApiKeyRepository`, and `RoleRepository` being available as beans. This prevents a reactive gateway or another service without the synchronous repository stack from accidentally parsing or activating the configuration.

## Principal Resolution

### Users

`AccessResolver.resolveUser` accepts a principal type, tenant identifier, and user identifier. It verifies that the user belongs to the requested tenant, then delegates to `AccessMapper.forUser`.

`AccessMapper.forUser` rejects users whose status is not `ACTIVE`. For an assigned user, it resolves the assigned role and scope. For a legacy user without an access assignment, it maps the stored `OWNER` or `ADMIN` role. A legacy user with neither role remains authenticated but receives no access rather than being granted an implicit role.

This distinction is important operationally: a missing or removed custom role produces a usable authentication with no effective permissions, normally resulting in authorization failure rather than an authentication loop.

### API Keys

`AccessResolver.resolveApiKeyWithOwner` loads the API key and its owner from the same tenant, then delegates to `AccessMapper.forApiKey`.

API-key resolution enforces the following invariants:

- Disabled or expired keys are refused.
- The owner is loaded from the repository; the caller cannot supply an owner identity independently.
- A key never receives the `OWNER` role. An explicit owner assignment is reduced to `ADMIN`.
- A key's effective levels and customer scope must be within the owner's current levels and scope.
- A key inherits the owner's access only when the key has no separate assignment.

The returned `ApiKeyAccess` contains the key identifier, the resolved owner identifier, and the effective `Access.WithRole`. Consumers can therefore audit both the credential used and the person responsible for it.

### Mingo

`MingoAccessAutoConfiguration` supplies the access source used by services that run Mingo tools. With access mode off, `MingoAccess.onTokenRoles()` preserves the token's existing role behavior. With `shadow` or `enforce`, the configuration requires `TokenAccess` from `AccessAutoConfiguration` and creates store-backed Mingo access.

If access mode is enabled but the resolver cannot be created, the conditional configuration does not silently fall back to token roles. The service fails during startup or bean resolution, making an incomplete enforcement deployment visible.

## Role and Scope Mapping

### Role Lookup

`RoleLookup` is the small repository abstraction consumed by `AccessMapper`:

- `byId(tenantId, roleId)` finds a tenant custom role.
- `overrideOf(tenantId, builtInRoleId)` finds a tenant-specific edit of a mutable built-in role.

`AccessResolver` implements this interface using `RoleRepository`. Keeping the mapper dependent on the interface makes document-to-security conversion deterministic and reusable by other resolver implementations, including reactive integrations.

### Built-In Roles

Locked built-in roles use their built-in level templates without tenant overrides. Mutable built-in roles use the tenant's stored override when present, with the built-in template as the base.

Custom roles start with no levels and apply only known stored area-level pairs. Unknown areas and levels are skipped. If a persisted level exceeds what an area supports, the mapper reduces it to the highest supported level. A level that cannot be represented for an area is ignored. This makes older or forward-incompatible stored role data fail safely instead of producing an invalid access object.

### Customer Scope

`AccessMapper.scopeOf` converts a `ScopeAssignment` into either all customers or a set of organization identifiers. Missing scope metadata and `ScopeType.ALL` both mean all customers.

Mutable assigned roles are restricted to their stored scope. Locked built-in roles receive all-customer scope. The mapper then applies the monitoring rule through `withinScope`: a limited customer scope removes `MONITORING` access because Fleet monitoring data and policies are tenant-wide rather than customer-partitioned.

```mermaid
flowchart TD
    Principal["Principal Document"] --> Assigned{"Has Access Assignment?"}
    Assigned -->|"No"| Legacy["Map Legacy Owner or Admin"]
    Assigned -->|"Yes"| Role["Resolve Role or Override"]
    Role --> Levels["Parse Known Area Levels"]
    Levels --> Scope["Build Customer Scope"]
    Scope --> Limited{"Limited Customer Scope?"}
    Limited -->|"Yes"| Remove["Remove Monitoring Level"]
    Limited -->|"No"| Effective["Effective Access"]
    Remove --> Effective
    Legacy --> Effective
```

## Caching and Invalidation

`AccessResolver` uses a bounded Caffeine cache with a maximum of 50,000 entries. Normal entries are reused for 60 seconds. API-key entries expire at the earlier of the normal cache TTL and the key's own `expiresAt`; already expired keys are not retained.

Cache keys contain the principal type, tenant identifier, and principal identifier. User and API-key decisions are therefore isolated by tenant and credential type.

The resolver also maintains eviction sequence stamps. An access load records the sequence at which it began. If an eviction overlaps that load, the resolver prevents the stale result from becoming authoritative after the eviction. This protects updates such as role changes, user deactivation, API-key changes, and tenant-wide changes from being hidden by an in-flight repository read.

`AccessCacheInvalidation` always evicts locally. When Redis is enabled, the nested Redis configuration publishes invalidation events and subscribes each pod to the shared channel so other pods evict their own entries. Redis is optional; without it, the local cache still remains bounded and TTL-based.

```mermaid
sequenceDiagram
    participant Request as "Service Request"
    participant Resolver as "Access Resolver"
    participant Cache as "Caffeine Cache"
    participant Mongo as "Mongo Repositories"
    participant Redis as "Redis Channel"
    participant Peer as "Peer Pod"

    Request->>Resolver: Resolve principal
    Resolver->>Cache: Read tenant-scoped key
    alt Cache hit and not evicted
        Cache-->>Resolver: Cached access
    else Cache miss or stale entry
        Resolver->>Mongo: Load user, key, and roles
        Mongo-->>Resolver: Persisted documents
        Resolver->>Cache: Store access for up to 60 seconds
    end
    Resolver-->>Request: Effective access
    Redis-->>Resolver: Invalidation event
    Redis-->>Peer: Invalidation event
    Peer->>Peer: Evict affected tenant or principal entries
```

## Spring Integration

### Customer Scope Enforcement

In enforce mode, `AccessAutoConfiguration` registers a `CustomerScopeProvider`. It derives the caller's customer scope from the security context for customer-scoped MongoDB collections. A thread without a caller fails by default, unless it is a declared system job. The `openframe.access.customer-scope.missing-caller` property can change the missing-caller behavior to logging, but the default is `fail`.

This integration is the enforcement backstop around repository operations. It complements method-level authorization: a request may pass a permission check but still cannot read customer-scoped data outside its effective customer scope.

### System Entry Points

`SystemEntryPoints` wraps methods annotated with `@Scheduled` or `@RunsAsSystem` in `SystemJob`. In services with Spring Kafka on the classpath, the nested `SystemEntryPoints.Kafka` aspect applies the same treatment to methods annotated with `@KafkaListener` or `@KafkaHandler`.

Only these explicit entry-point annotations establish system work. `@Async` and ordinary event listeners do not change the caller context because they continue work initiated by another caller. This prevents asynchronous work from unintentionally bypassing customer-scope enforcement.

### Auto-Configuration Ordering

`AccessAutoConfiguration` runs after `MongoSyncConfig` and `TenantAwareSyncConfig`, ensuring that the repositories and tenant-aware infrastructure exist before access beans are created. Redis invalidation is separately conditional on `StringRedisTemplate`, `RedisConnectionFactory`, and `spring.redis.enabled=true`.

## Configuration Surface

| Property | Meaning | Default |
|---|---|---|
| `openframe.access.mode` | Selects off, shadow, or enforce behavior. | Blank or off |
| `openframe.access.customer-scope.missing-caller` | Controls the response when enforce-mode customer scope is requested without a caller. | `fail` |
| `openframe.security.jwt.super-tenant-id` | Identifies the super-tenant used by token access handling. | Blank |
| `spring.redis.enabled` | Enables cross-pod access-cache invalidation when Redis infrastructure is available. | Framework-dependent; invalidation is off unless `true` |

The module does not itself define the complete authentication chain. JWT parsing, authorization rules, principal construction, and permission semantics are supplied by the security-core and service modules that consume Openframe Access.

## Failure and Safety Semantics

- A user from another tenant is treated as unknown and cannot be resolved through a tenant-scoped lookup.
- An inactive user is refused.
- A disabled, expired, missing, or over-privileged API key is refused.
- A missing custom role produces no levels rather than inherited or elevated access.
- Unknown persisted areas and levels are ignored.
- Limited customer scope removes monitoring access.
- Cache invalidation wins over overlapping stale loads.
- Missing callers fail closed in enforce mode unless explicitly configured otherwise.
- Services lacking the synchronous repository stack do not activate this auto-configuration.

## Relationship to Other OpenFrame Libraries

Openframe Access is an integration layer across several published libraries:

- `openframe-security-core` supplies the access model, roles, levels, principal types, conditions, and security-context behavior.
- `openframe-data-mongo-common` supplies persisted user, API-key, role, access-assignment, and scope documents.
- `openframe-data-mongo-sync` supplies the synchronous repositories and tenant-aware MongoDB infrastructure required by the auto-configuration.
- `openframe-data-redis` supplies the Redis configuration used by deployments that enable cross-pod invalidation.
- `openframe-core` supplies `SystemJob` and `@RunsAsSystem` for background entry points.
- Service libraries such as the API, gateway, management, and stream services consume the resulting access decisions in their own request, data, and event flows.

The published Maven artifact is consumed by OpenFrame OSS Tenant at its pinned `7.0.11` dependency level in the generated ecosystem graph. The library is part of the broader OpenFrame OSS Library release line at `7.3.41`; consumers should follow their service's dependency-management policy when selecting a compatible version.

## Operational Guidance

1. Enable `shadow` before `enforce` to compare store-derived decisions with existing token-role behavior.
2. Ensure all enforce-mode services provide the synchronous user, API-key, and role repositories.
3. Enable Redis invalidation when multiple pods must observe role, user, or API-key changes promptly.
4. Treat role deletion and user deactivation as access changes and trigger the module's invalidation path.
5. Use `@RunsAsSystem` for intentional system work and do not rely on `@Async` to establish system privileges.
6. Keep customer scope assignments explicit for mutable roles and API keys.
7. Monitor refused-access and access-lookup failures separately: the former is a policy decision, while the latter indicates a repository or infrastructure problem.

## Component Inventory

| Component | Role |
|---|---|
| `AccessAutoConfiguration` | Main conditional bean registration and integration wiring. |
| `AccessAutoConfiguration.KafkaSystemEntryPoints` | Kafka-specific system-job aspect registration. |
| `AccessMapper` | Pure mapping and policy normalization for users and API keys. |
| `AccessResolver` | Repository-backed, cached access resolution. |
| `AccessResolver.ApiKeyAccess` | Resolved API-key access plus authoritative owner identifier. |
| `AccessResolver.CacheKey` | Tenant- and principal-aware cache identity. |
| `AccessResolver.Entry` | Cached access, owner, key expiry, and load stamp. |
| `MingoAccessAutoConfiguration` | Mode-dependent Mingo access selection. |
| `MingoAccessAutoConfiguration.ModeOff` | Condition for absent, blank, or off access mode. |
| `MingoAccessAutoConfiguration.Store` | Store-backed Mingo configuration for shadow or enforce mode. |
| `MingoAccessAutoConfiguration.TokenRoles` | Token-role Mingo configuration when the mode is off. |
| `RoleLookup` | Role lookup contract used by the mapper. |
| `SystemEntryPoints` | Scheduled and explicit system-work aspect. |
| `SystemEntryPoints.Kafka` | Kafka consumer system-work aspect. |
