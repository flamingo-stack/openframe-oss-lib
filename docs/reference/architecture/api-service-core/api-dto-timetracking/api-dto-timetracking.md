# Api Dto Timetracking

The Api Dto Timetracking module defines the validated input objects used by the API service for creating, editing, and timing work entries. Its classes form a small transport boundary between GraphQL or HTTP-facing API operations and the time-entry services that persist or query tracking data.

The module is part of the API service core and contains five Java DTOs in the `com.openframe.api.dto.timetracking` package. The DTOs use Lombok to provide boilerplate accessors and builders, Jakarta Bean Validation for required and positive values, and Java time types for timestamps and calendar-date ranges.

## Module Responsibilities

Api Dto Timetracking is responsible for:

- Capturing the user, ticket, organization, notes, start time, and duration needed to create a time entry.
- Representing a time-entry update while requiring the target entry identifier.
- Defining the optional context used when a timer starts or stops.
- Validating date-range boundaries for time-entry reporting or filtering.
- Providing consistent mutable Java objects that can be instantiated by frameworks or assembled with builders.

It does not persist entries, calculate elapsed time, authorize users, or expose an endpoint. Those behaviors belong to the API service, data, and security layers that consume these input objects.

## Architecture Overview

The DTOs sit at the API boundary. An API controller or data fetcher receives an input object, validation occurs according to the annotations on that object, and an application service then applies authorization and business rules before writing to or reading from the time-entry repository.

```mermaid
flowchart LR
    Client["API Client"] --> Boundary["API Controller or Data Fetcher"]
    Boundary --> Inputs["Api Dto Timetracking Inputs"]
    Inputs --> Validation["Bean Validation"]
    Validation --> Service["Time-Entry Service"]
    Service --> Security["Time-Entry Access Rules"]
    Service --> Repository["Time-Entry Repository"]
    Repository --> Storage["Time-Entry Storage"]
```

The module is intentionally dependency-light. Its primary dependencies are the Java time types, Jakarta Validation annotations, and Lombok-generated methods. It is consumed by higher-level API components rather than calling other modules directly.

## DTO Inventory

| DTO | Primary Use | Required Fields | Optional Context |
| --- | --- | --- | --- |
| `CreateTimeEntryInput` | Create a completed time entry | `userId`, `startedAt` | `ticketId`, `organizationId`, `notes`, `durationSeconds` |
| `UpdateTimeEntryInput` | Modify an existing time entry | `id` | User, ticket, organization, notes, start time, and duration |
| `StartTimerInput` | Start an active timer | None declared | `ticketId`, `organizationId`, `notes` |
| `StopTimerInput` | Stop an active timer | None declared | `ticketId`, `organizationId`, `notes` |
| `DateRangeInput` | Specify an inclusive or service-defined date window | `startDate`, `endDate` | None |

The table describes validation declared by the DTOs. Whether optional values are required by a particular operation, whether dates must be ordered, and whether a ticket or organization is needed are business rules enforced outside this module.

## Time-Entry Lifecycle

The create and update inputs represent explicit time-entry records. The start and stop inputs represent timer-oriented operations where the service determines the active timer and elapsed duration.

```mermaid
flowchart TD
    Start["Timer Start Request"] --> StartInput["StartTimerInput"]
    StartInput --> Active["Active Timer"]
    Active --> Stop["Timer Stop Request"]
    Stop --> StopInput["StopTimerInput"]
    StopInput --> Completed["Completed Time Entry"]
    Create["Create Request"] --> CreateInput["CreateTimeEntryInput"]
    CreateInput --> Completed
    Completed --> Update["Update Request"]
    Update --> UpdateInput["UpdateTimeEntryInput"]
    UpdateInput --> Revised["Revised Time Entry"]
```

## Component Details

### CreateTimeEntryInput

`CreateTimeEntryInput` captures a completed entry supplied by a caller. `userId` is marked `@NotBlank`, so the request must identify a non-empty user. `startedAt` is marked `@NotNull` and uses `Instant`, which represents an absolute point in time. `durationSeconds` is a primitive `long` with `@Positive`; when validation is applied, a supplied duration must be greater than zero.

The `ticketId`, `organizationId`, and `notes` fields are optional at the DTO level. They allow a time entry to be associated with a ticket or organization and to carry operator context. The service layer decides how those relationships and notes are interpreted.

### UpdateTimeEntryInput

`UpdateTimeEntryInput` identifies the entry to modify through the `@NotBlank` `id` field. All other fields are nullable, including `durationSeconds`, which uses the boxed `Long` type so that omission can be distinguished from an explicit numeric value during partial updates.

The update object supports changing the user association, ticket association, organization association, notes, start timestamp, and duration. The DTO does not declare an ordering or consistency rule between these values; such rules must be applied by the update service.

### StartTimerInput

`StartTimerInput` carries optional work context for a newly started timer. A caller may associate the timer with a ticket or organization and attach notes. No field is required by Bean Validation, so the timer service determines whether an unassociated timer is valid and whether the current principal supplies the user identity.

### StopTimerInput

`StopTimerInput` has the same shape as `StartTimerInput`, but is used for stopping an active timer. It can carry ticket, organization, and note context to the stop operation. The DTO does not contain a timer identifier or duration because the service is expected to resolve the active timer and calculate or finalize its elapsed time.

### DateRangeInput

`DateRangeInput` represents a calendar-date window using `LocalDate`. Both `startDate` and `endDate` are marked `@NotNull`, ensuring that a date range is complete when validation is enabled. The class does not enforce that the start precedes the end, nor does it specify inclusivity; the consuming query or service defines those semantics.

## Validation and Type Semantics

Validation is declarative and only runs when the surrounding API path invokes Bean Validation. The annotations express the minimum structural contract:

- `@NotBlank` rejects null, empty, and whitespace-only strings for `userId` and update `id`.
- `@NotNull` requires `startedAt`, `startDate`, and `endDate` to be present.
- `@Positive` requires a numeric duration to be greater than zero.
- Primitive `long` in `CreateTimeEntryInput` cannot represent omission; its Java default is zero, which does not satisfy `@Positive` when validated.
- Boxed `Long` in `UpdateTimeEntryInput` can be null, supporting partial-update semantics.
- `Instant` is appropriate for event timestamps across time zones, while `LocalDate` is appropriate for calendar-based reporting boundaries.

The DTOs use Lombok `@Data`, `@Builder`, `@NoArgsConstructor`, and `@AllArgsConstructor`. Consequently, they expose generated getters and setters, value-oriented `equals` and `hashCode`, a builder API, a no-argument constructor for framework binding, and an all-argument constructor for direct construction.

## Request Processing Flow

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant API as "API Boundary"
    participant Validator as "Bean Validator"
    participant Service as "Time-Entry Service"
    participant Store as "Time-Entry Repository"

    Client->>API: Submit time-tracking input
    API->>Validator: Validate DTO annotations
    alt Validation fails
        Validator-->>API: Return constraint violations
        API-->>Client: Return input error
    else Validation succeeds
        Validator-->>API: Accept input
        API->>Service: Apply authorization and business rules
        Service->>Store: Read or write time-entry data
        Store-->>Service: Return persistence result
        Service-->>API: Return operation result
        API-->>Client: Return response
    end
```

## Integration Considerations

Consumers should treat these classes as input contracts rather than domain entities. In particular:

1. Validate at the API boundary before invoking time-entry services.
2. Apply tenant, organization, user, and ticket authorization independently of DTO validation.
3. Define whether date ranges are inclusive and reject reversed ranges where the operation requires ordered dates.
4. Preserve the distinction between omitted and supplied update fields, especially for nullable `Long durationSeconds`.
5. Normalize or constrain notes according to the consuming API's data-retention and presentation requirements.
6. Use an absolute-time interpretation for `Instant` values and avoid converting them to local time before applying persistence or audit rules.

## Relationship to the Wider System

Api Dto Timetracking belongs to the API service core's DTO layer. The adjacent API data-fetcher layer contains the time-entry integration point, represented in the module tree by `TimeEntryDataFetcher`; the DTOs provide request data to that higher-level API component. Time-entry access control is represented separately by `TimeEntryAccess`, so authorization should not be inferred from the presence of a valid DTO.

The repository and persistence implementation for time tracking are separate from this module. This separation keeps transport validation and request shape stable while allowing service and storage implementations to evolve independently.

## Source Components

All components documented here are in the `com.openframe.api.dto.timetracking` package:

- `CreateTimeEntryInput`
- `DateRangeInput`
- `StartTimerInput`
- `StopTimerInput`
- `UpdateTimeEntryInput`

No child sub-module is generated because the five components are closely related, each is a small DTO, and the module does not contain a distinct complex subsystem that benefits from separate documentation.
