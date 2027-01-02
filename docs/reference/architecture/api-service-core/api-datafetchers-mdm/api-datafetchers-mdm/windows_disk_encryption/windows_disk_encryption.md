# Windows Disk Encryption

`WindowsDiskEncryptionDataFetcher` is the GraphQL boundary for organization-level Windows disk-encryption configuration and device-level encryption status.

## Operations

### Read Configuration

`windowsDiskEncryption` requires `DEVICES_VIEW` and delegates to `WindowsDiskEncryptionService.getWindowsDiskEncryption`. The result contains the configured organization scope and supports an `organizations` nested field.

### List Device Status

`windowsDiskEncryptionDevices` requires `DEVICES_VIEW` and requires a human principal. It accepts organization IDs, `DiskEncryptionState` filters, `first`, and `after`. `WindowsDiskEncryptionDevices.page` supplies the page data, which the fetcher converts into `GenericEdge<DiskEncryptionDeviceStatus>` values and a `CountedGenericConnection`.

The filtered count is preserved alongside page information, allowing clients to show both the current page and the size of the filtered result set.

### Update Configuration

`updateWindowsDiskEncryption` requires `DEVICES_MANAGE`, validates `UpdateWindowsDiskEncryptionInput`, extracts the human actor as `updatedBy`, and delegates the selected organization IDs to `WindowsDiskEncryptionService.updateWindowsDiskEncryption`.

```mermaid
flowchart TD
    Config["Windows Disk Encryption Configuration"] --> Read["Read Configuration"]
    Config --> Update["Update Organization Scope"]
    Read --> Organizations["Organization DataLoader"]
    Devices["Filtered Device Status Request"] --> Page["WindowsDiskEncryptionDevices.page"]
    Page --> Edges["Counted Generic Connection"]
    Edges --> MachineLoader["Machine DataLoader"]
```

## Nested Fields

| Parent type | Field | Resolution |
| --- | --- | --- |
| `WindowsDiskEncryption` | `organizations` | `DiskEncryptionOrganizations.list` from configured organization IDs |
| `DiskEncryptionDeviceStatus` | `machine` | `machineDataLoader` by machine ID |
| `DiskEncryptionOrganization` | `organization` | `OrganizationDataLoader` by organization ID |
| `WindowsDiskEncryption` | actor fields where present | `MdmUserDataFetcher` and `userDataLoader` |

The machine and organization resolvers are asynchronous and DataLoader-backed. This prevents repeated entity lookups when a page contains multiple records connected to the same organization or machine.

## Edge Construction

The private `edge` helper obtains a stable cursor from `WindowsDiskEncryptionDevices.cursorOf` and pairs it with each `DiskEncryptionDeviceStatus`. The fetcher does not calculate cursor semantics itself; it preserves the cursor contract owned by the device-status service.

## Authorization and Safety

- Viewing configuration and device status uses `DEVICES_VIEW`.
- Updating organization scope uses `DEVICES_MANAGE`.
- Updates require a validated DTO and a human actor ID.
- The Windows MDM feature flag gates registration of the entire fetcher.
- State filtering is represented by the domain `DiskEncryptionState` enum rather than free-form strings.
