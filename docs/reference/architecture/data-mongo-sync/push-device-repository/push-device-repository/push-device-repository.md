# Push Device Repository Components

This sub-module documents the three repository components that implement push-token persistence for the Push Device Repository module.

## Custom Push Device Repository

`CustomPushDeviceRepository` declares `registerToken(String userId, String token, PushPlatform platform, String appVersion)`. The operation exists because Spring Data method derivation cannot express the required insert-or-rebind behavior. Its contract treats a successful insertion as `true`; a re-association of an existing token is `false`.

The operation is designed around the `{tenantId, token}` unique index. A token registration therefore updates ownership and registration metadata rather than creating an unbounded second row for the same token.

## Push Device Repository

`PushDeviceRepository` is a bare Spring Data `Repository<PushDevice, String>` combined with `CustomPushDeviceRepository`. It is annotated with `@TenantAwareRepository` and exposes only the operations needed by callers:

- `findByUserId(String userId)` lists a user's push-device rows.
- `deleteByUserIdAndToken(String userId, String token)` removes a token only when both the user and token match, returning the number of deleted rows.
- `deleteByTokenIn(Collection<String> tokens)` removes rows for a token collection.
- `registerToken(...)` delegates to the custom implementation.

The interface intentionally does not extend `MongoRepository`. That avoids exposing inherited bulk methods whose default behavior would not necessarily be tenant-scoped.

## Custom Push Device Repository Implementation

`CustomPushDeviceRepositoryImpl` extends `TenantAwareRepositorySupport` and uses `TenantAwareMongoTemplate`. Spring creates the implementation only when `openframe.tenant-isolation.enabled` is `true`.

### Registration Algorithm

1. Remove the token from rows belonging to another tenant. The explicit `tenantId` criterion is intentional and prevents the tenant-aware template from adding the current tenant filter to this cleanup.
2. Build a token query and capture the current time.
3. Execute an upsert that sets `userId`, `platform`, `appVersion`, and `updatedAt`, while setting `createdAt` only on insert.
4. Return whether the MongoDB result contains an upserted identifier.
5. If a concurrent insert wins and MongoDB raises `DuplicateKeyException`, update the row now present. If that update matches nothing, perform a final upsert.

The duplicate-key path acknowledges that an upsert is not fully atomic against a unique-index race. The fallback update settles the row without blindly retrying the same insert race.

### Update Semantics

The implementation sets `appVersion` verbatim on every registration, including `null`. This ensures that the row describes the application version from the latest registration rather than retaining capabilities from an older installation. `updatedAt` changes on every registration, while `createdAt` is preserved after insertion.

## Interaction Diagram

```mermaid
flowchart TD
    Contract["Custom registration contract"] --> Implementation["MongoDB implementation"]
    Repository["Tenant-aware repository"] --> Contract
    Implementation --> Scope["Tenant-aware Mongo template"]
    Scope --> Cleanup["Cross-tenant token cleanup"]
    Scope --> Upsert["Insert or rebind current row"]
    Upsert --> Outcome["Creation status"]
```

## Source Files

- [`CustomPushDeviceRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/push/CustomPushDeviceRepository.java)
- [`PushDeviceRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/push/PushDeviceRepository.java)
- [`CustomPushDeviceRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/push/impl/CustomPushDeviceRepositoryImpl.java)
