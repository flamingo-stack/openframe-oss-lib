# Data Redis

The Data Redis module provides the Spring Boot integration used by OpenFrame services that need Redis-backed caching, string templates, reactive Redis access, and Redis repositories. It packages the connection-facing beans and the application-wide key-building convention so consuming services can enable Redis without recreating serialization or tenant-prefix behavior.

The module is published as `com.openframe.oss:openframe-data-redis` at version `7.3.41`. The OpenFrame OSS Tenant repository consumes this artifact at version `7.0.11`, according to the repository ecosystem metadata.

## Responsibilities

Data Redis has four closely related responsibilities:

- Configure Spring Cache with Redis, including JSON value serialization, key serialization, expiration, and tenant-aware prefixes.
- Configure synchronous and reactive string Redis templates for application code that needs direct Redis operations.
- Enable Spring Data Redis repositories in the OpenFrame Redis repository package.
- Disable Lettuce maintenance-notification negotiation so connections remain compatible with Valkey deployments and do not generate avoidable command-error alerts.

The module is infrastructure rather than a domain repository. It does not define application entities or business operations; it supplies the beans and conventions that those services use.

## Architecture Overview

Redis integration is assembled from Spring Boot's Redis connection factories and the module's conditional configuration classes. The connection factories remain the source of connectivity details, while Data Redis supplies templates, cache management, repository scanning, and key construction.

```mermaid
flowchart TD
    Application["OpenFrame Service"] --> Boot["Spring Boot Redis Auto-Configuration"]
    Boot --> SyncFactory["RedisConnectionFactory"]
    Boot --> ReactiveFactory["ReactiveRedisConnectionFactory"]
    SyncFactory --> RedisConfig["RedisConfig"]
    ReactiveFactory --> RedisConfig
    RedisConfig --> SyncTemplate["RedisTemplate<String, String>"]
    RedisConfig --> ReactiveTemplate["Reactive Redis Templates"]
    RedisConfig --> RepositoryScan["Redis Repository Scanning"]
    SyncFactory --> CacheConfig["CacheConfig"]
    KeyConfig["OpenframeRedisKeyConfiguration"] --> KeyBuilder["OpenframeRedisKeyBuilder"]
    KeyBuilder --> CacheConfig
    CacheConfig --> CacheManager["RedisCacheManager"]
    LettuceConfig["LettuceClientConfig"] --> Boot
    CacheManager --> Redis[("Redis or Valkey")]
    SyncTemplate --> Redis
    ReactiveTemplate --> Redis
    RepositoryScan --> Redis
```

## Configuration Activation

`RedisConfig` and `CacheConfig` are enabled only when the `spring.redis.enabled` property is set to `true`. This prevents the module from creating Redis data-access beans in services that include the library but do not use Redis.

`LettuceClientConfig` is intentionally not gated by that property. Its customizer is applied when Spring Boot constructs a Lettuce client for a configured Redis host, even if Spring Cache and Redis repositories are not enabled.

A consuming service should therefore distinguish between:

- Redis connectivity being configured by Spring Boot, which causes the Lettuce customization to be available.
- Redis data features being enabled with `spring.redis.enabled=true`, which activates the templates, cache manager, and repository scanning supplied by this module.

## Cache Configuration

`CacheConfig` enables Spring's caching annotations and contributes a `CacheManager` only when another `CacheManager` has not already been defined. Its default `RedisCacheConfiguration` has the following behavior:

- Cache entries expire after six hours.
- Null values are not cached by default.
- Keys use `StringRedisSerializer`.
- Values use `GenericJacksonJsonRedisSerializer` with type metadata and Spring Cache null-value support enabled.
- Deserialization does not fail when a primitive field is absent or represented as null in an older cached value.
- Cache key prefixes are produced through `OpenframeRedisKeyBuilder`, making keys tenant-aware by default.

The resulting prefix convention is documented in the implementation as `<prefix>:<cacheName>::<key>`. The key builder is supplied by `OpenframeRedisKeyConfiguration`, and the cache manager calls it with the cache name while leaving the tenant argument unset so the builder can apply the default tenant-aware prefix policy.

Two Fleet-specific caches receive a shorter one-hour TTL:

- `fleetPolicyCache`
- `fleetQueryCache`

The shorter expiration reflects the fact that Fleet policies and queries can be renamed or deleted. Other cache names use the six-hour default unless a consuming service supplies its own cache configuration.

```mermaid
flowchart LR
    CacheAnnotation["Spring Cache Operation"] --> CacheManager["RedisCacheManager"]
    CacheManager --> KeyBuilder["OpenframeRedisKeyBuilder"]
    KeyBuilder --> TenantPrefix["Tenant-Aware Key Prefix"]
    CacheManager --> Serializer["Jackson JSON Value Serializer"]
    TenantPrefix --> Redis[("Redis Cache")]
    Serializer --> Redis
    DefaultTTL["Default TTL: 6 hours"] --> CacheManager
    FleetTTL["Fleet Cache TTL: 1 hour"] --> CacheManager
```

## Redis Templates And Repositories

When Redis is enabled, `RedisConfig` contributes the following beans when no equivalent bean already exists:

### Synchronous Template

`RedisTemplate<String, String>` uses `StringRedisSerializer` for keys, values, hash keys, and hash values. This gives direct, predictable string-based access for imperative application code.

### Reactive Templates

The module provides both `ReactiveStringRedisTemplate` and a `ReactiveRedisTemplate<String, String>`. The latter explicitly applies string serialization to keys, values, hash keys, and hash values through a `RedisSerializationContext`.

The two reactive beans support the same string-oriented data model while allowing consuming services to use the Spring Data Redis API that best fits their code.

### Repository Scanning

`RedisConfig` enables Spring Data Redis repositories under `com.openframe.data.repository.redis`. Repository implementations in that package are discovered only when the Redis feature property is enabled. The module itself does not list domain repositories in the supplied component set; it establishes the scanning boundary for repositories supplied by the broader application.

## Key Configuration

`OpenframeRedisKeyConfiguration` enables `OpenframeRedisProperties` and creates an `OpenframeRedisKeyBuilder` when no application-provided builder exists. This makes the key convention replaceable without forcing a consuming service to fork the module's configuration.

The key builder is used by `CacheConfig` to compute cache prefixes. Because cache keys can otherwise collide across tenants, this integration point is important for multi-tenant services. Applications that provide a custom builder should preserve tenant isolation and should document any change to the generated key format.

## Lettuce And Valkey Compatibility

`LettuceClientConfig` contributes a `LettuceClientOptionsBuilderCustomizer` that disables Lettuce maintenance notifications. Lettuce 7 sends `CLIENT MAINT_NOTIFICATIONS ON` on new connections by default, while Valkey does not support that subcommand. Although Lettuce can ignore the resulting error, some managed Valkey environments count it as a command error and may raise alerts during rollout.

Disabling the negotiation avoids that incompatibility at the client configuration boundary. It applies to the Lettuce client whenever Spring Boot creates a connection for a configured Redis host.

## Request And Data Flow

The typical startup and access flow is:

```mermaid
sequenceDiagram
    participant Service as "OpenFrame Service"
    participant Boot as "Spring Boot"
    participant Config as "Data Redis Configuration"
    participant Redis as "Redis or Valkey"

    Service->>Boot: Configure Redis host and feature properties
    Boot->>Config: Create Redis connection factories
    Config->>Boot: Register Lettuce maintenance customizer
    Boot->>Config: Evaluate spring.redis.enabled
    Config->>Config: Build templates, cache manager, and repository scanning
    Config->>Redis: Establish client connections on first use
    Service->>Config: Read or write a cache or Redis value
    Config->>Redis: Serialize key and value
    Redis-->>Config: Return stored value
    Config-->>Service: Deserialize and return result
```

## Component Responsibilities

| Component | Responsibility | Activation Orchestration |
|---|---|---|
| `CacheConfig` | Enables Spring Cache and creates the Redis cache manager with TTL and serializer policies | Requires `spring.redis.enabled=true`; backs off when a `CacheManager` already exists |
| `LettuceClientConfig` | Disables Lettuce maintenance notifications for Redis and Valkey compatibility | Loaded as configuration when the application creates a Lettuce client |
| `RedisConfig` | Creates synchronous and reactive string templates and enables Redis repository scanning | Requires `spring.redis.enabled=true`; each bean backs off when an equivalent bean exists |
| `OpenframeRedisKeyConfiguration` | Enables Redis properties and creates the default key builder | Creates the builder only when an application-specific builder is absent |
| `OpenframeRedisKeyBuilder` | Supplies the cache key prefix convention used by the cache manager | Injected into `CacheConfig` |
| `OpenframeRedisProperties` | Supplies configurable inputs to the key builder | Enabled by `OpenframeRedisKeyConfiguration` |

## Serialization And Compatibility Considerations

The module intentionally uses different serializers for its two primary access patterns:

- Direct Redis templates use strings for all keys and values.
- Spring Cache uses string keys and Jackson JSON values with type metadata.

Consequently, values written through a direct string template should not be assumed to be readable as Spring Cache entries, and cache entries should not be treated as plain strings. Consumers should keep cache names and direct Redis key spaces distinct unless they explicitly control both serialization formats.

The cache serializer also enables Spring Cache null-value support while the cache configuration disables caching null values. This preserves serializer compatibility with Spring Cache's value model without changing the cache policy that null results should not be stored.

## Operational Guidance

- Set `spring.redis.enabled=true` only in services that should expose Redis templates, cache management, or Redis repositories.
- Configure the standard Spring Boot Redis connection properties for the target Redis-compatible service.
- Treat the six-hour default and one-hour Fleet TTLs as expiration policies, not data durability guarantees.
- Preserve tenant-aware prefixes when overriding `OpenframeRedisKeyBuilder`.
- Avoid sharing keys between string templates and Spring Cache unless the serialization and naming conventions are intentionally aligned.
- Verify Valkey or managed Redis command-error monitoring after upgrades to Lettuce or Spring Boot; the module's maintenance-notification customizer exists specifically to prevent the known negotiation error.

## Source Files

The implementation is contained in the following verified source files:

- [`CacheConfig.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-redis/src/main/java/com/openframe/data/config/CacheConfig.java)
- [`LettuceClientConfig.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-redis/src/main/java/com/openframe/data/config/LettuceClientConfig.java)
- [`RedisConfig.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-redis/src/main/java/com/openframe/data/config/RedisConfig.java)
- [`OpenframeRedisKeyConfiguration.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-redis/src/main/java/com/openframe/data/redis/OpenframeRedisKeyConfiguration.java)
- [`OpenframeRedisKeyBuilder.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-redis/src/main/java/com/openframe/data/redis/OpenframeRedisKeyBuilder.java)
- [`OpenframeRedisProperties.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-redis/src/main/java/com/openframe/data/redis/OpenframeRedisProperties.java)

## Integration Boundary

Data Redis is consumed as the Maven artifact `com.openframe.oss:openframe-data-redis`. The repository ecosystem identifies OpenFrame OSS Tenant as a downstream consumer. Other OpenFrame modules may use the same Redis infrastructure when included in a service, but this document does not infer undocumented runtime dependencies between sibling modules.
