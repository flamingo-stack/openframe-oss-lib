# Notification Read State

The Notification Read State sub-module provides bulk persistence for recipient-specific notification status. `CustomNotificationReadStateRepository` defines the `bulkInsertUnordered` operation, and `CustomNotificationReadStateRepositoryImpl` implements it with tenant-aware MongoDB bulk operations.

## Write Behavior

A null or empty list is a no-op. Otherwise, the implementation uses `BulkOperations.BulkMode.UNORDERED` to insert all supplied `NotificationReadState` rows. Unordered execution avoids making the whole batch depend on the position of one conflicting row.

```mermaid
flowchart TD
    Input["Read State Rows"] --> Empty{{"Rows empty?"}}
    Empty -->|"Yes"| NoOp["Return without database call"]
    Empty -->|"No"| Bulk["Unordered MongoDB bulk insert"]
    Bulk --> Result{{"Bulk exception?"}}
    Result -->|"No"| Done["Return successfully"]
    Result -->|"All errors are duplicate key"| Ignore["Log debug message and return"]
    Result -->|"Any other error"| Throw["Rethrow exception"]
```

## Duplicate-Key Handling

The implementation treats MongoDB error code `11000` as an expected duplicate-key race. A `BulkOperationException` is swallowed only when it contains at least one error and every error has that code. Mixed failures and empty error lists are not considered safe and cause the exception to be rethrown.

This behavior supports idempotent creation of read-state rows when multiple notification or delivery paths attempt to establish the same state concurrently. It does not suppress validation, connectivity, write, or other non-duplicate failures.

## Tenant Scope

The implementation extends `TenantAwareRepositorySupport` and receives a `TenantAwareMongoTemplate` through its constructor. It is conditional on `openframe.tenant-isolation.enabled=true`, ensuring the tenant-aware persistence configuration is active before the repository bean is registered.
