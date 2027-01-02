# Repository Access

The Repository Access module provides MongoDB repository support for role-aware access data in the OpenFrame data layer. It contains three focused building blocks:

- **EffectiveRoleStage** defines reusable aggregation stages for resolving a document's effective role and grouping role-holder counts.
- **RoleHolderCount** models one grouped result row as a role identifier and its holder count.
- **RoleIndexes** creates the unique indexes required by the `roles` collection, including tenant-aware collation and partial-index behavior.

The module is located under `openframe-data-mongo-sync` at `com.openframe.data.repository.access`. It is a persistence-support module rather than an HTTP or authorization decision layer: it prepares MongoDB queries and result types that higher-level repositories and services can consume.

## Module Scope

Repository Access addresses two related persistence concerns:

1. **Effective role compatibility**: newer documents can store `access.roleId`, while older documents may only contain legacy `roles`. The aggregation stages normalize both representations into `effectiveRoleId`.
2. **Role definition integrity**: role names and override records must remain unique within a tenant. `RoleIndexes` makes those constraints explicit even when Spring Data MongoDB automatic index creation is disabled.

The module does not define the business rule that assigns roles to API members. Its aggregation expression mirrors the role interpretation used by the API service, so changes to that interpretation must be coordinated with the corresponding API assignment and resolver logic.

## Architecture Overview

```mermaid
flowchart TD
    RepositoryAccess["Repository Access"] --> EffectiveRoleStage["Effective Role Stage"]
    RepositoryAccess --> RoleHolderCount["Role Holder Count"]
    RepositoryAccess --> RoleIndexes["Role Indexes"]
    EffectiveRoleStage --> MongoAggregation["MongoDB Aggregation"]
    MongoAggregation --> RoleHolderCount
    RoleIndexes --> RolesCollection["Roles Collection"]
    RolesCollection --> TenantNameIndex["Tenant and Name Unique Index"]
    RolesCollection --> TenantOverridesIndex["Tenant and Overrides Partial Unique Index"]
```

### Component Responsibilities

| Component | Responsibility | Primary integration point |
| --- | --- | --- |
| `EffectiveRoleStage` | Supplies aggregation snippets that calculate, filter, and group effective roles. | Custom MongoDB repository aggregation pipelines |
| `RoleHolderCount` | Represents the grouped count returned for one role. | Spring Data mapping of aggregation results |
| `RoleIndexes` | Ensures tenant-scoped uniqueness indexes exist on the `roles` collection. | MongoDB startup or infrastructure initialization |

## Effective Role Resolution

`EffectiveRoleStage.ADD_EFFECTIVE_ROLE` adds an `effectiveRoleId` field to each aggregation document. Resolution follows this precedence:

1. Use `access.roleId` when it contains non-blank text after trimming.
2. Otherwise, use `OWNER` when the legacy `roles` array contains `OWNER`.
3. Otherwise, use `ADMIN` when the legacy `roles` array contains `ADMIN`.
4. Otherwise, use `null`.

The legacy array is normalized with MongoDB `$ifNull`, so a missing `roles` field behaves like an empty array. The stored role value itself is returned after the presence test; the expression tests trimmed content to distinguish a blank value from a meaningful role identifier.

```mermaid
flowchart TD
    Start["Read Person Document"] --> StoredRole{{"Non-blank access.roleId?"}}
    StoredRole -->|"Yes"| UseStored["Use access.roleId"]
    StoredRole -->|"No"| LegacyOwner{{"Legacy roles contain OWNER?"}}
    LegacyOwner -->|"Yes"| UseOwner["Use OWNER"]
    LegacyOwner -->|"No"| LegacyAdmin{{"Legacy roles contain ADMIN?"}}
    LegacyAdmin -->|"Yes"| UseAdmin["Use ADMIN"]
    LegacyAdmin -->|"No"| UseNull["Use null"]
    UseStored --> EffectiveRole["effectiveRoleId"]
    UseOwner --> EffectiveRole
    UseAdmin --> EffectiveRole
    UseNull --> EffectiveRole
```

This compatibility rule is important for mixed data sets. It allows a repository query to treat migrated and legacy records consistently without requiring an immediate rewrite of every document.

## Role Holder Counting

The three aggregation constants are intended to be composed into a larger pipeline:

1. `ADD_EFFECTIVE_ROLE` calculates the normalized role.
2. `MATCH_ASKED_ROLES` retains only roles supplied by the repository method's role parameter. Its second positional placeholder, `?1`, is bound by the surrounding repository query mechanism.
3. `GROUP_BY_ROLE` groups the remaining documents by `effectiveRoleId` and sums one count per document.

The resulting aggregation shape is mapped to `RoleHolderCount`:

- `roleId` is mapped from MongoDB's group `_id` through Spring Data's identifier mapping.
- `count` contains the number of documents carrying that effective role.

```mermaid
flowchart LR
    SourceDocuments["People, Invitations, or Keys"] --> AddRole["ADD_EFFECTIVE_ROLE"]
    AddRole --> MatchRoles["MATCH_ASKED_ROLES"]
    MatchRoles --> GroupRoles["GROUP_BY_ROLE"]
    GroupRoles --> CountRows["RoleHolderCount Rows"]
    CountRows --> Consumers["Repository or Service Consumer"]
```

Because the source documents can represent users, invitations, or access keys, callers should interpret the count in the context of the collection and repository operation that supplied the aggregation pipeline. The module itself does not combine counts across collections.

## Role Indexes

`RoleIndexes.ensure(MongoTemplate)` obtains index operations for the `Role` document type and creates two indexes. MongoDB index creation is idempotent when the requested definitions already exist, which makes the method safe to invoke during initialization.

### Tenant and Name Index

The first index is unique over:

- `tenantId` ascending
- `name` ascending

It applies the collation described by `Role.NAME_COLLATION` and uses the index name defined by `Role.TENANT_NAME_INDEX`. The collation is part of the uniqueness behavior, so role-name comparisons follow the domain's configured name-comparison rules rather than simple binary comparison.

### Tenant and Overrides Index

The second index is unique over:

- `tenantId` ascending
- `overrides` ascending

It is a partial index using the filter described by `Role.OVERRIDES_SET`, and uses the index name defined by `Role.TENANT_OVERRIDES_INDEX`. The partial filter limits uniqueness enforcement to documents that participate in the overrides constraint; documents outside that filter are not considered by this index.

```mermaid
flowchart TD
    Initialization["Application Initialization"] --> EnsureIndexes["RoleIndexes.ensure"]
    EnsureIndexes --> RoleOperations["MongoTemplate indexOps(Role.class)"]
    RoleOperations --> NameIndex["Create tenant and name unique index"]
    RoleOperations --> OverridesIndex["Create tenant and overrides partial unique index"]
    NameIndex --> RolesCollection["roles Collection"]
    OverridesIndex --> RolesCollection
```

## Data and Consistency Considerations

- **Legacy compatibility**: a blank or missing `access.roleId` does not override a legacy `OWNER` or `ADMIN` role.
- **Precedence is deliberate**: a non-blank stored role takes precedence over legacy roles, including when the legacy array also contains `OWNER` or `ADMIN`.
- **Tenant isolation**: both role indexes include `tenantId`, preventing one tenant's role definitions from colliding with another tenant's definitions.
- **Index availability**: explicit creation protects the uniqueness guarantees when automatic index creation is disabled.
- **Pipeline alignment**: callers should use the same role semantics as the API member-assignment and resolver logic. Changing only the aggregation expression can produce inconsistent authorization views.
- **Null results**: documents with neither a stored role nor a recognized legacy role resolve to `null`; callers that need only recognized roles should apply `MATCH_ASKED_ROLES` or an equivalent filter.

## Integration Flow

```mermaid
sequenceDiagram
    participant Caller as "Repository or Service"
    participant Stage as "EffectiveRoleStage"
    participant Mongo as "MongoDB"
    participant Result as "RoleHolderCount"

    Caller->>Stage: Compose aggregation stages
    Stage-->>Caller: Role normalization, filtering, grouping
    Caller->>Mongo: Execute aggregation
    Mongo-->>Caller: Grouped documents
    Caller->>Result: Map _id and count
    Result-->>Caller: Role holder counts
```

## Source Components

- [`EffectiveRoleStage.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/access/EffectiveRoleStage.java)
- [`RoleHolderCount.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/access/RoleHolderCount.java)
- [`RoleIndexes.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/access/RoleIndexes.java)

## Operational Guidance

When changing this module:

1. Preserve the effective-role precedence unless the API's role-assignment behavior is changed at the same time.
2. Verify aggregation parameter binding when changing `MATCH_ASKED_ROLES`; the `?1` placeholder is part of the surrounding repository contract.
3. Treat index names, collation, uniqueness, and partial-filter definitions as compatibility-sensitive database infrastructure.
4. Validate both migrated documents with `access.roleId` and legacy documents with `roles`.
5. Test tenant boundaries explicitly so a role name or override definition in one tenant cannot conflict with another tenant's data.
