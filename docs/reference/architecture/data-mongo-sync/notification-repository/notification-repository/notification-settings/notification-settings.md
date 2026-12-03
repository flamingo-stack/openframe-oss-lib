# Notification Settings

The Notification Settings sub-module persists per-user notification preferences. `CustomNotificationSettingsRepository` exposes `saveSettings`, while `CustomNotificationSettingsRepositoryImpl` performs an atomic tenant-scoped upsert for the user's enabled flag and muted notification groups.

## Upsert Model

The write query matches `userId` within the tenant-aware scope. The update always sets `enabled` and `updatedAt`, and sets `createdAt` only when MongoDB inserts a new settings document. When `mutedGroups` is non-null, it replaces the stored set; when it is null, the field is left untouched.

```mermaid
flowchart LR
    Caller["Settings Request"] --> Query["Tenant scope plus user ID"]
    Query --> Upsert["MongoDB upsert"]
    Upsert --> Existing{{"Existing settings row?"}}
    Existing -->|"Yes"| Update["Update enabled and updatedAt"]
    Existing -->|"No"| Insert["Insert row with createdAt"]
    Caller --> Groups{{"Muted groups supplied?"}}
    Groups -->|"Yes"| SetGroups["Set mutedGroups"]
    Groups -->|"No"| Preserve["Preserve stored mutedGroups"]
    SetGroups --> Update
    SetGroups --> Insert
    Preserve --> Update
    Preserve --> Insert
```

## Concurrency Behavior

A duplicate-key exception can occur when concurrent callers both attempt the initial insert. The implementation treats that race as recoverable: it issues `updateFirst` using the same query and update after the conflicting insert has created the row. Other database failures are not caught by this recovery path.

## Compatibility Semantics

A null `mutedGroups` value means that the caller did not send a muted-group update. It is not interpreted as an instruction to clear all groups. To clear the stored groups, a caller must provide an explicit empty set.

The implementation logs the user identifier, enabled value, and number of supplied muted groups at debug level. It does not expose an HTTP endpoint or define notification delivery behavior.

## Tenant Scope and Activation

The implementation extends `TenantAwareRepositorySupport`, uses `TenantAwareMongoTemplate`, and is registered only when `openframe.tenant-isolation.enabled=true`. Tenant stamping for the update is achieved through the scoped filter because update-based writes do not rely on entity-write callbacks.
