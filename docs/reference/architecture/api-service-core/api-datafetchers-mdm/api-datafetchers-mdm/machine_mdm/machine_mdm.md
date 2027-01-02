# Lock-Screen Messaging and Machine MDM

This sub-module groups organization lock-screen messaging with machine-level MDM projection and actor fields. It contains `LockScreenMessageDataFetcher`, `MachineMdmDataFetcher`, and the MDM-specific actor resolution implemented by `MdmUserDataFetcher`.

## Lock-Screen Messages

`LockScreenMessageDataFetcher` exposes an organization-scoped query and mutation:

- `organizationLockScreenMessage` requires `CUSTOMERS_VIEW` and delegates retrieval to `LockScreenMessageService`.
- `setOrganizationLockScreenMessage` requires `CUSTOMERS_MANAGE`, extracts the human actor with `requireHumanUserId`, and delegates the new message and actor to the service.

The `OrganizationLockScreenMessage.updatedByUser` field is resolved through `userDataLoader`. If the stored actor ID is absent, the resolver returns a completed future containing `null`.

## Machine MDM Projection

`MachineMdmDataFetcher` resolves the `Machine.mdm` field. It first validates that the request has a human principal, then checks `DeviceMdmService.isMdmPlatform`. Non-MDM machines return no MDM projection. For eligible machines, `DeviceMdmService.mdmOf` creates the `DeviceMdmResponse`.

The resolver places the source `Machine` in the GraphQL local context. The `DeviceMdm.profiles` resolver retrieves that context and passes the machine and principal to `WindowsMdmProfileDashboardService.findWindowsDeviceProfiles`. This local-context handoff keeps profile expansion tied to the same machine object.

```mermaid
flowchart TD
    Machine["Machine"] --> MdmField["Machine.mdm"]
    MdmField --> PlatformCheck["Is MDM Platform?"]
    PlatformCheck -->|"No"| Empty["No MDM Projection"]
    PlatformCheck -->|"Yes"| Response["DeviceMdmResponse"]
    Response --> Context["GraphQL Local Context: Machine"]
    Context --> Profiles["DeviceMdm.profiles"]
    Profiles --> Dashboard["Windows MDM Profile Dashboard Service"]
```

`DiskEncryption.recoveryKeyLastViewedBy` converts a stored user ID into a display string by loading the user through `userDataLoader` and calling `nameOrEmail`. A missing ID or missing user produces `null`.

## MDM Actor Fields

`MdmUserDataFetcher` centralizes asynchronous actor resolution for these parent types and fields:

| Parent type | Field | Source actor |
| --- | --- | --- |
| `DeviceLock` | `requestedByUser` | Lock request actor |
| `DeviceWipe` | `requestedByUser` | Wipe request actor |
| `MdmProfile` | `createdByUser` | Profile creator |
| `WindowsDiskEncryption` | `updatedByUser` | Encryption updater |

Each resolver uses the shared `userDataLoader`. The common `userOf` helper handles absent IDs without invoking the loader.

## Design Characteristics

- The fetchers contain transport and projection logic, not MDM policy or persistence logic.
- Lock-screen read and write operations use separate customer permissions.
- Nested actor fields are nullable and asynchronous, which keeps parent results usable when historical users have been removed.
- All components remain gated by `WindowsMdmProfilesFlag`.
