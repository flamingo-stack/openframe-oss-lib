# Api Service Access

The Api Service Access module provides the access-catalogue and role-change notification primitives used by the API service's authorization and role-management flows. It is a small, stateless service layer inside `openframe-api-service-core` with two responsibilities:

- Build a deterministic description of all access areas, supported levels, dependencies, and permission names for the role editor.
- Notify interested consumers after a role changes or is deleted, after cached access has been evicted.

The module does not persist roles, evaluate a caller's access, expose an HTTP or GraphQL controller, or maintain its own cache. Those concerns are supplied by adjacent access, security, DTO, and data components.

## Module Position

Api Service Access sits between the access model and API-facing representations. `AccessCatalogue` reads the canonical areas, levels, dependencies, and permission definitions from the security access model, then creates `AccessCatalogueView` data for API consumers. `RoleChangeListener` defines the callback boundary used by role-management code to invalidate or refresh related state.

```mermaid
flowchart LR
    security_model["Security Access Model"] --> catalogue["AccessCatalogue"]
    catalogue --> dto["AccessCatalogueView"]
    dto --> role_editor["Role Editor API Consumer"]
    role_service["Role Management Flow"] --> listener["RoleChangeListener"]
    listener --> access_cache["Cached Access Eviction Consumers"]
```

## Responsibilities

### Catalogue Construction

`AccessCatalogue` is a utility class whose public methods derive API-facing access metadata from canonical security definitions:

- `view()` groups every `Area` by its `Area.Group`, preserving enum declaration order.
- Each area entry includes its area identifier, ordinal, allowed levels, and whether it is hidden from the editor.
- `view()` converts every `LevelDependencies` entry into a DTO dependency record.
- `view()` includes the complete permission list returned by `permissions()`.
- `permissions()` emits settable area permissions in area order, with `VIEW` before `MANAGE` where each level is supported, followed by the ownership-transfer permission.
- `everyArea(AccessLevels)` returns one `AreaLevel` for every area, including areas whose effective level is `None`.

The implementation creates fresh collections and returns immutable list views. It therefore acts as a projection of the current security model rather than as a mutable registry.

### Role Change Notification

`RoleChangeListener` is a functional interface with one callback:

```java
void roleChanged(String tenantId, String roleId)
```

The callback identifies both the tenant and the role that changed. Its contract specifies that the callback occurs after cached access has been evicted, so listeners can safely reload or recompute access for the affected role.

## Architecture Overview

```mermaid
flowchart TD
    request["Role Editor Request"] --> catalogue_view["AccessCatalogue.view()"]
    catalogue_view --> areas["Area Values"]
    catalogue_view --> dependencies["Level Dependencies"]
    catalogue_view --> permissions["Permission Definitions"]
    areas --> response["AccessCatalogueView"]
    dependencies --> response
    permissions --> response
    response --> client["Role Editor Client"]

    role_change["Role Changed Or Deleted"] --> eviction["Evict Cached Access"]
    eviction --> callback["RoleChangeListener.roleChanged()"]
    callback --> refresh["Downstream Refresh Or Invalidation"]
```

## Access Catalogue Data Flow

The catalogue is generated in three stages:

1. **Initialize groups.** `view()` creates an `EnumMap` entry for every `Area.Group`, including groups that currently have no areas.
2. **Project areas.** It iterates over `Area.values()` and appends an `AccessCatalogueView.AreaEntry` to the matching group. The area ordinal and allowed levels are copied into the entry, and the hidden-editor flag is derived from `HIDDEN_IN_EDITOR`.
3. **Project dependencies and permissions.** It maps `LevelDependencies.ALL` to DTO dependency records and calls `permissions()` to produce the permission names, then assembles the final `AccessCatalogueView`.

```mermaid
sequenceDiagram
    participant Client as "Role Editor Client"
    participant Catalogue as "AccessCatalogue"
    participant Areas as "Area Model"
    participant Dependencies as "Level Dependencies"
    participant View as "AccessCatalogueView"

    Client->>Catalogue: Request catalogue
    Catalogue->>Areas: Read groups, areas, and allowed levels
    Areas-->>Catalogue: Ordered area metadata
    Catalogue->>Dependencies: Read dependency rules
    Dependencies-->>Catalogue: Dependency definitions
    Catalogue->>Catalogue: Build ordered permissions
    Catalogue->>View: Assemble immutable catalogue
    View-->>Client: Return catalogue data
```

## Component Reference

### AccessCatalogue

**Package:** `com.openframe.api.service.access`

`AccessCatalogue` is annotated as a Lombok utility class, so its methods are static and the class is not instantiated. It centralizes the translation from internal access enums and rules to API DTOs.

#### `view()`

Returns an `AccessCatalogueView` containing:

- A group list ordered by `Area.Group.values()`.
- Area entries ordered by `Area.values()` within each group.
- Allowed levels copied from each area.
- The area ordinal, which provides a stable ordering value for consumers.
- Hidden-editor state, currently always false because `HIDDEN_IN_EDITOR` is an empty enum set.
- All declared level dependencies.
- All permissions that can be required by an access check, plus ownership transfer.

The method intentionally preserves the order declared by the source enums and dependency collection. Consumers can use that ordering to render a stable role editor without maintaining a second ordering configuration.

#### `permissions()`

Returns an immutable list of permission names. For every area, the method checks `Level.VIEW` and then `Level.MANAGE`; a level is included only when `Area.canSet(level)` returns true. `Permissions.OWNERSHIP_TRANSFER` is appended after all area-level permissions.

This method is the catalogue's bridge to the GraphQL `AccessPermission` vocabulary. It does not infer permissions from roles and does not filter permissions for a tenant or user.

#### `everyArea(AccessLevels levels)`

Returns an immutable list containing an `AreaLevel` for every defined area. The supplied `AccessLevels` instance determines the effective level for each area. Areas with no granted access are still included, which makes the result suitable for complete role summaries and editor state.

### RoleChangeListener

**Package:** `com.openframe.api.service.access`

`RoleChangeListener` is a single-method extension point. Implementations receive the tenant and role identifiers after a role update or deletion has completed its cache-eviction step. Because it is functional, callers can provide a lambda when a lightweight reaction is sufficient.

The interface does not prescribe how listeners refresh data, publish events, or handle failures. It only defines the timing and identity information required by those consumers.

## Ordering And Immutability Guarantees

The module's behavior depends on predictable ordering:

- Groups follow `Area.Group` declaration order.
- Areas follow `Area` declaration order.
- Permission names follow area order, with `VIEW` preceding `MANAGE`.
- Ownership transfer is always last.
- Dependencies follow the order of `LevelDependencies.ALL`.

Returned lists are immutable through `List.copyOf` or an immutable stream result. Internal grouping uses mutable lists only while the view is being assembled. This prevents API consumers from accidentally changing the catalogue or permission vocabulary after construction.

## Security And Tenant Boundaries

The module describes authorization metadata but does not enforce authorization. The catalogue contains the complete model rather than a caller-specific subset. Access checks, caller identity, tenant scoping, and role persistence belong to the surrounding security and data layers.

`RoleChangeListener` includes `tenantId` in every notification so downstream consumers can scope invalidation correctly. Implementations should treat both identifiers as part of the cache key or event identity where applicable.

## Operational Characteristics

- **State:** Stateless. No fields hold runtime catalogue data.
- **Persistence:** None.
- **Caching:** None in this module. The listener contract assumes cache eviction is performed before notification.
- **Concurrency:** Catalogue construction uses local collections and is safe to call concurrently as long as the underlying enum and dependency definitions remain static.
- **Failure surface:** `view()` can fail if a canonical access definition or DTO construction fails; the module does not add retry or fallback behavior.
- **Compatibility:** Changes to area order, allowed levels, dependency definitions, or permission names can change the API contract consumed by role editors and authorization clients.

## Change Considerations

When changing this module, review the canonical security access definitions and all API consumers together. In particular:

1. Adding an `Area` can change group contents, area ordinals, generated permissions, and every-area responses.
2. Changing `Area.canSet` changes the permission vocabulary returned by `permissions()`.
3. Changing `LevelDependencies.ALL` changes role-editor validation metadata.
4. Renaming a permission can break GraphQL clients or persisted role configuration.
5. Changing the timing of `RoleChangeListener.roleChanged` can cause consumers to observe stale cached access.
6. Changing tenant or role identifier semantics can invalidate cache eviction and refresh behavior.

## Summary

Api Service Access is a deliberately narrow translation and notification layer. `AccessCatalogue` exposes the canonical authorization model in a stable, immutable API representation, while `RoleChangeListener` gives role-management flows a precise post-eviction callback. Together, they keep role-editor metadata and role-change propagation consistent without duplicating authorization state or persistence logic.
