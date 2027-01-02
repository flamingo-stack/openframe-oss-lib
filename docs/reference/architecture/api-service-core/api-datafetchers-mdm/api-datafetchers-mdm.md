# Api Datafetchers Mdm

The Api Datafetchers Mdm module exposes the GraphQL boundary for Windows mobile device management (MDM) capabilities in OpenFrame. It translates GraphQL queries, mutations, and nested field requests into calls to MDM application services while enforcing permissions, validating inputs, honoring the Windows MDM feature flag, and resolving related users, machines, and organizations through DataLoader.

The module is part of `openframe-api-service-core` and is published with the OpenFrame OSS Library Maven artifacts. Its fetchers are presentation-layer components: business rules and persistence remain in the injected MDM services and data modules.

## Purpose and Scope

Api Datafetchers Mdm covers:

- Locking and wiping Windows devices.
- Reading and updating organization-level lock-screen messages.
- Exposing MDM details and Windows MDM profiles on a machine.
- Listing MDM device events with cursor pagination.
- Listing supported MDM platforms.
- Resolving the users responsible for MDM actions and profile changes.
- Reading, updating, and inspecting Windows disk-encryption coverage.
- Revealing a device recovery key under device-management authorization.

All components are conditionally registered only when the `WindowsMdmProfilesFlag` property is enabled with the value `true`. This prevents the MDM GraphQL surface from being active when the feature is disabled.

## Architecture Overview

```mermaid
flowchart LR
    Client["GraphQL Client"] --> Fetchers["Api Datafetchers Mdm"]
    Fetchers --> Auth["Authentication and Permission Checks"]
    Fetchers --> Services["MDM Application Services"]
    Services --> Data["Device, Organization, Audit, and MDM Data"]
    Fetchers --> Loaders["GraphQL DataLoaders"]
    Loaders --> Related["Users, Machines, and Organizations"]
    Flag["Windows MDM Feature Flag"] --> Fetchers
```

Each fetcher is a DGS component. Query and mutation methods map to GraphQL fields using `@DgsQuery` and `@DgsMutation`; nested object fields use `@DgsData`. Human-actor fields are resolved asynchronously through the shared `userDataLoader`, while machine and organization references use their corresponding loaders.

## Module Components

The detailed documentation is split by responsibility:

- [Device Actions](api-datafetchers-mdm/device_actions/device_actions.md) covers Windows device lock and wipe mutations, validation, actor attribution, and authorization.
- [Lock-Screen Messaging and Machine MDM](api-datafetchers-mdm/machine_mdm/machine_mdm.md) covers organization messages, machine MDM projection, profile expansion, and MDM actor fields.
- [Events, Platforms, and Recovery](api-datafetchers-mdm/events_platforms_recovery/events_platforms_recovery.md) covers event pagination, platform discovery, recovery-key reveal, and shared user resolution.
- [Windows Disk Encryption](api-datafetchers-mdm/windows_disk_encryption/windows_disk_encryption.md) covers encryption configuration, filtered device status, nested entity loading, and updates.

## Request and Resolution Flow

```mermaid
sequenceDiagram
    participant Client as "GraphQL Client"
    participant DGS as "DGS Data Fetcher"
    participant Security as "Security Layer"
    participant Service as "MDM Service"
    participant Loader as "DataLoader"

    Client->>DGS: Query or mutation
    DGS->>Security: Check feature flag, identity, and permission
    Security-->>DGS: Authorized request
    DGS->>Service: Invoke application service
    Service-->>DGS: Domain result
    DGS->>Loader: Resolve related actor or entity when requested
    Loader-->>DGS: Batched related records
    DGS-->>Client: GraphQL response
```

For mutations that record an actor, `requireHumanUserId` extracts a human user identifier from `AuthPrincipal`. The fetcher passes that identifier to the service as `requestedBy`, `updatedBy`, or `viewedBy`. This keeps audit attribution explicit and prevents non-human principals from being used for user-attributed changes.

## Authorization and Feature Gating

The module uses two complementary controls:

1. `@ConditionalOnProperty` gates bean registration behind the Windows MDM profiles feature flag.
2. `@RequiresPermission` enforces operation-specific authorization.

The principal permissions are:

| Capability | Permission |
| --- | --- |
| View MDM platforms, MDM events, disk-encryption configuration, and disk-encryption devices | `DEVICES_VIEW` |
| Lock, wipe, or reveal a recovery key | `DEVICES_MANAGE` |
| Read an organization lock-screen message | `CUSTOMERS_VIEW` |
| Change an organization lock-screen message | `CUSTOMERS_MANAGE` |

`MachineMdmDataFetcher` additionally requires a human principal before returning machine MDM data, even though its class does not carry a class-level `@RequiresPermission` annotation. The effective authorization for nested machine fields therefore depends on the surrounding API security model as well as principal validation.

## GraphQL Surface Summary

| Fetcher | GraphQL operation or field | Result |
| --- | --- | --- |
| `DeviceLockDataFetcher` | `lockWindowsDevice` mutation | Updated `Machine` |
| `DeviceWipeDataFetcher` | `wipeWindowsDevice` mutation | Updated `Machine` |
| `LockScreenMessageDataFetcher` | `organizationLockScreenMessage` query | `OrganizationLockScreenMessage` |
| `LockScreenMessageDataFetcher` | `setOrganizationLockScreenMessage` mutation | Updated `OrganizationLockScreenMessage` |
| `MachineMdmDataFetcher` | `Machine.mdm` field | `DeviceMdmResponse` or no MDM data |
| `MachineMdmDataFetcher` | `DeviceMdm.profiles` field | Windows device profiles |
| `MdmDeviceEventDataFetcher` | `mdmDeviceEvents` query | Cursor-paginated connection |
| `MdmPlatformDataFetcher` | `mdmPlatforms` query | MDM platform statuses |
| `RecoveryKeyDataFetcher` | `revealRecoveryKey` mutation | `RecoveryKey` |
| `WindowsDiskEncryptionDataFetcher` | `windowsDiskEncryption` query | Encryption configuration |
| `WindowsDiskEncryptionDataFetcher` | `windowsDiskEncryptionDevices` query | Counted device-status connection |
| `WindowsDiskEncryptionDataFetcher` | `updateWindowsDiskEncryption` mutation | Updated encryption configuration |

Nested fields include actor references such as `requestedByUser`, `createdByUser`, `updatedByUser`, `updatedByUser` on lock-screen messages, `recoveryKeyLastViewedBy`, plus machine and organization relationships for disk-encryption records.

## Data Loading and Null Handling

The fetchers deliberately use DataLoader for related records to avoid issuing one lookup per GraphQL object. Actor resolvers return a completed future containing `null` when the source identifier is absent. When an identifier exists but the referenced user is unavailable, the result remains nullable rather than failing the parent object.

`MachineMdmDataFetcher` uses a local GraphQL context to carry the source `Machine` from the `Machine.mdm` resolver to the `DeviceMdm.profiles` resolver. This avoids reconstructing the machine from a second identifier lookup. It also returns `null` for machines that are not MDM-capable according to `DeviceMdmService.isMdmPlatform`.

## Pagination and Filtering

MDM device events use `first` and `after`, converted by `GraphQLMdmDeviceEventMapper` into `CursorPaginationCriteria`, then mapped back to a generic GraphQL connection. Disk-encryption device status supports organization filters, encryption-state filters, and the same cursor inputs. Its response includes both page information and a filtered count.

## Operational Notes

- Enable the Windows MDM profiles feature flag before expecting these DGS components to be registered.
- Keep the GraphQL schema, MDM DTOs, and service contracts synchronized with fetcher method names and nested parent types.
- Preserve permission annotations when adding operations; the fetchers are the API boundary where capability checks are declared.
- Preserve DataLoader names such as `userDataLoader` and `machineDataLoader` unless the corresponding registry and all consumers are changed together.
- Treat recovery-key reveal, wipe, and lock operations as audited, actor-attributed mutations.

## Source Location

The implementation is under `openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/mdm/` in the OpenFrame OSS Library repository. The module is packaged as part of `com.openframe.oss:openframe-api-service-core` version `7.3.41` in the repository ecosystem snapshot.
