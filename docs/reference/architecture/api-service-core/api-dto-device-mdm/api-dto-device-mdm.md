# Api Dto Device Mdm

## Overview

The Api Dto Device Mdm module defines the request objects used by the API service for Windows mobile device management actions. It contains two small, validation-aware Java DTOs:

- `LockWindowsDeviceInput` identifies the Windows machine that should be locked.
- `WipeWindowsDeviceInput` identifies the Windows machine that should be wiped and carries an explicit confirmation value for the destructive operation.

The module is part of the `com.openframe.oss:openframe-api-service-core` artifact, published at version `7.3.41` in the current repository ecosystem metadata.

## Module Location

The source package is `com.openframe.api.dto.device.mdm` in the `openframe-api-service-core` module.

| Component | Source File | Purpose |
| --- | --- | --- |
| `LockWindowsDeviceInput` | [`LockWindowsDeviceInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/device/mdm/LockWindowsDeviceInput.java) | Carries the target machine identifier for a Windows device lock request. |
| `WipeWindowsDeviceInput` | [`WipeWindowsDeviceInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/device/mdm/WipeWindowsDeviceInput.java) | Carries the target machine identifier and confirmation value for a Windows device wipe request. |

## Architecture Overview

Api Dto Device Mdm sits at the boundary between API request handling and the device-management data-fetching or service logic. The DTOs do not perform the lock or wipe operation themselves. Instead, they provide typed input that can be validated before downstream MDM processing begins.

```mermaid
flowchart LR
    Client["API Client"] --> Controller["API Controller or GraphQL Resolver"]
    Controller --> Validation["Jakarta Bean Validation"]
    Validation --> LockInput["LockWindowsDeviceInput"]
    Validation --> WipeInput["WipeWindowsDeviceInput"]
    LockInput --> LockFetcher["Device Lock Processing"]
    WipeInput --> WipeFetcher["Device Wipe Processing"]
    LockFetcher --> Mdm["Windows MDM Integration"]
    WipeFetcher --> Mdm
```

The module has no persistence, transport, or external-client implementation of its own. Those responsibilities remain in the API service and downstream MDM layers that consume the validated inputs.

## Component Responsibilities

### LockWindowsDeviceInput

`LockWindowsDeviceInput` is the input model for requesting a Windows device lock.

Its single field is:

| Field | Type | Validation | Meaning |
| --- | --- | --- | --- |
| `machineId` | `String` | `@NotBlank` | Identifies the Windows machine on which the lock action should be performed. |

A blank or whitespace-only `machineId` fails Jakarta Bean Validation. The class uses Lombok to provide getters, setters, `equals`, `hashCode`, `toString`, a no-argument constructor, an all-argument constructor, and a builder.

### WipeWindowsDeviceInput

`WipeWindowsDeviceInput` is the input model for requesting a Windows device wipe.

Its fields are:

| Field | Type | Validation | Meaning |
| --- | --- | --- | --- |
| `machineId` | `String` | `@NotBlank` | Identifies the Windows machine on which the wipe action should be performed. |
| `confirmation` | `String` | `@NotBlank` | Carries the caller's non-blank confirmation for the destructive action. |

Both fields must contain non-blank values. As with the lock input, Lombok supplies the standard data methods, constructors, and builder API.

## Validation And Safety

Validation is declarative and implemented with `jakarta.validation.constraints.NotBlank`:

- `LockWindowsDeviceInput` rejects requests without a target machine identifier.
- `WipeWindowsDeviceInput` rejects requests without either a target machine identifier or a confirmation value.
- The DTOs only enforce presence. They do not define the accepted machine identifier format, compare the confirmation value with a phrase, authorize the caller, or execute the MDM command.

The confirmation field provides a transport-level guard for wipe requests, but it is not a complete safety policy by itself. The consuming controller, data fetcher, service, and authorization layers remain responsible for checking access rights and applying any operation-specific confirmation semantics.

## Request Processing Flow

```mermaid
flowchart TD
    Start["Receive Windows MDM Request"] --> TypeCheck{{"Lock or Wipe?"}}
    TypeCheck -->|"Lock"| BuildLock["Bind LockWindowsDeviceInput"]
    TypeCheck -->|"Wipe"| BuildWipe["Bind WipeWindowsDeviceInput"]
    BuildLock --> ValidateLock["Validate machineId"]
    BuildWipe --> ValidateWipe["Validate machineId and confirmation"]
    ValidateLock --> ValidLock{{"Valid input?"}}
    ValidateWipe --> ValidWipe{{"Valid input?"}}
    ValidLock -->|"No"| Reject["Reject request"]
    ValidWipe -->|"No"| Reject
    ValidLock -->|"Yes"| LockAction["Dispatch device lock"]
    ValidWipe -->|"Yes"| WipeAction["Dispatch device wipe"]
    LockAction --> Result["Return operation result"]
    WipeAction --> Result
```

## API Integration Boundaries

The module is designed to be consumed by API entry points for device management. The surrounding API service contains the controllers and data fetchers that translate an incoming request into an operation. In particular, the module tree identifies device-lock and device-wipe data-fetching components in the API service, while these DTOs define the input shape passed into that boundary.

The DTOs should therefore be treated as API contract types rather than domain entities:

- They contain no database identifiers beyond the supplied `machineId` value.
- They contain no device state or operation result.
- They do not own authentication or authorization decisions.
- They do not perform retries, event publication, or MDM provider communication.

## Construction And Usage

Lombok's builder can be used by Java callers when constructing an input object in application code or tests:

```java
LockWindowsDeviceInput lockInput = LockWindowsDeviceInput.builder()
    .machineId(machineId)
    .build();

WipeWindowsDeviceInput wipeInput = WipeWindowsDeviceInput.builder()
    .machineId(machineId)
    .confirmation(confirmation)
    .build();
```

The no-argument and all-argument constructors support framework binding and direct construction. Validation is applied by the consuming API boundary when that boundary is configured to invoke Jakarta Bean Validation.

## Testing Coverage

The code graph identifies the following test references:

- `LockWindowsDeviceInput` is imported by `DeviceLockDataFetcherTest.java`.
- `WipeWindowsDeviceInput` is imported by `DeviceWipeDataFetcherTest.java` and `AdminEndpointsSecurityTest.java`.

These references indicate coverage at the device-operation and administrative-security boundaries. The DTO classes themselves remain intentionally simple, so the most important behavioral checks are validation and the correct propagation of their values into lock and wipe processing.

## Design Considerations

### Keep Validation At The Boundary

The `@NotBlank` constraints make missing required values visible before an MDM operation is dispatched. Additional semantic checks, such as verifying that a machine exists or belongs to the caller's tenant, should remain in the appropriate service and authorization layers.

### Treat Wipe Confirmation As Sensitive Input

A wipe request is destructive. Consumers should validate the confirmation according to the API contract, avoid logging it unnecessarily, and ensure that authorization is evaluated independently of the presence of a confirmation string.

### Preserve DTO Stability

These classes are part of the `openframe-api-service-core` public artifact. Changes to field names, validation annotations, or constructor behavior can affect API binding, tests, and downstream consumers. Any contract change should be coordinated with the API entry points and clients that use the published artifact.

## Summary

Api Dto Device Mdm provides the narrow request contract for two Windows MDM actions. `LockWindowsDeviceInput` requires a machine identifier, while `WipeWindowsDeviceInput` requires both a machine identifier and a non-blank confirmation. Lombok supplies the object boilerplate, Jakarta Bean Validation supplies required-field checks, and the surrounding API service owns authorization, dispatch, and interaction with Windows MDM systems.
