# Device Actions

The Device Actions sub-module exposes destructive and state-changing Windows MDM operations through GraphQL mutations. It contains `DeviceLockDataFetcher` and `DeviceWipeDataFetcher`.

## Responsibilities

Both fetchers are conditional DGS components. They are created only when the Windows MDM profiles feature flag is enabled. Both require `DEVICES_MANAGE`, validate their input DTOs, require a human authenticated principal, and delegate the operation to a dedicated service.

```mermaid
flowchart TD
    Request["GraphQL Device Mutation"] --> Flag["Windows MDM Feature Flag"]
    Flag --> Permission["DEVICES_MANAGE"]
    Permission --> Principal["Require Human User"]
    Principal --> Validate["Validate Input DTO"]
    Validate --> Service["Device Lock or Wipe Service"]
    Service --> Machine["Updated Machine"]
```

## DeviceLockDataFetcher

`lockWindowsDevice` accepts a validated `LockWindowsDeviceInput` and extracts its machine identifier. The current human user ID is supplied as `requestedBy` to `DeviceLockService.lockWindowsDevice`. The service result is returned as a `Machine`.

The fetcher does not perform device-state logic itself. It is responsible for API binding, authorization, principal handling, and forwarding the normalized request.

## DeviceWipeDataFetcher

`wipeWindowsDevice` accepts a validated `WipeWindowsDeviceInput`. It forwards the machine ID, confirmation value, and human actor ID to `DeviceWipeService.wipeWindowsDevice`. The confirmation value is intentionally passed to the service so the service can enforce the wipe-confirmation contract.

Wipe uses the same `DEVICES_MANAGE` permission as other device changes. The fetcher therefore makes no distinction in authorization between lock and wipe; the confirmation requirement provides an additional safety boundary for the destructive operation.

## Security and Validation

- `@RequiresPermission(Permissions.DEVICES_MANAGE)` protects both mutations.
- `@ConditionalOnProperty` removes both operations when Windows MDM is disabled.
- `@Valid` and `@Validated` activate bean validation for request inputs.
- `requireHumanUserId` prevents service calls from being attributed to an unsuitable principal.
- The service layer remains responsible for device existence, current state, command delivery, and persistence.

## Request Flow

```mermaid
sequenceDiagram
    participant Client as "GraphQL Client"
    participant Fetcher as "Device Action Fetcher"
    participant Service as "MDM Device Service"

    Client->>Fetcher: lockWindowsDevice or wipeWindowsDevice
    Fetcher->>Fetcher: Validate input and require human actor
    Fetcher->>Service: Submit machine ID, actor, and wipe confirmation when needed
    Service-->>Fetcher: Machine result
    Fetcher-->>Client: GraphQL Machine response
```
