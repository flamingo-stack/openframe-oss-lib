# Api Dto Timetracking

The Api Dto Timetracking module defines the request objects used by the API service for creating, updating, starting, stopping, and querying time-tracking data. The module contains five Lombok-backed Java DTOs in the `com.openframe.api.dto.timetracking` package.

These classes are transport-layer models rather than persistence entities or service implementations. They describe the shape of API input, apply a small set of Jakarta Bean Validation constraints, and provide generated accessors, constructors, builders, equality, and string representations through Lombok.

## Module Scope

The module provides input models for four time-tracking operations:

- **Create** a completed time entry with an owner, start instant, and duration.
- **Update** an existing time entry identified by its ID.
- **Start** a timer with optional ticket, organization, and notes context.
- **Stop** a timer with optional context matching the start operation.
- **Filter** or query data using an inclusive-looking date-range structure containing a start and end date. The DTO itself does not enforce ordering or inclusivity semantics.

The source files are part of the published `com.openframe.oss:openframe-api-service-core` artifact.

## Architecture Overview

Api Dto Timetracking sits at the API boundary. Controllers or data-fetching components can deserialize incoming requests into these DTOs, validation infrastructure can inspect their Jakarta constraints, and downstream services can translate valid values into domain or persistence operations. Those consumers are outside the supplied module scope, so this document describes the contracts expressed by the DTOs without assigning routes or service methods to them.

```mermaid
flowchart LR
    Client["API Client"] -->|"Request payload"| Binding["API Binding Layer"]
    Binding -->|"Deserialize"| Inputs["Api Dto Timetracking Inputs"]
    Inputs -->|"Bean Validation"| Validation["Jakarta Validation"]
    Validation -->|"Valid input"| Services["Time-Tracking Services"]
    Validation -->|"Constraint violations"| Errors["API Error Handling"]
    Services --> Domain["Domain and Persistence Operations"]
```

### Package Organization

All five classes share one package:

```text
com.openframe.api.dto.timetracking
```

The package is organized by operation rather than by a common base type. Each DTO is an independent mutable data object, and none of the supplied classes inherits from another DTO.

## Component Inventory

| Component | Primary Use | Required Values | Optional Values |
| --- | --- | --- | --- |
| `CreateTimeEntryInput` | Create a completed time entry | `userId`, `startedAt`, positive `durationSeconds` | `ticketId`, `organizationId`, `notes` |
| `UpdateTimeEntryInput` | Modify an existing time entry | `id` | `userId`, `ticketId`, `organizationId`, `notes`, `startedAt`, `durationSeconds` |
| `StartTimerInput` | Start a running timer with context | None enforced by the DTO | `ticketId`, `organizationId`, `notes` |
| `StopTimerInput` | Stop a running timer with context | None enforced by the DTO | `ticketId`, `organizationId`, `notes` |
| `DateRangeInput` | Supply a date range for filtering or reporting | `startDate`, `endDate` | None |

## Create Time Entry Input

Source: [CreateTimeEntryInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/CreateTimeEntryInput.java)

`CreateTimeEntryInput` represents a completed time entry submitted directly rather than produced by a start-and-stop timer flow.

| Field | Java Type | Validation | Description |
| --- | --- | --- | --- |
| `userId` | `String` | `@NotBlank` | Identifies the user to whom the entry belongs. It must be present and contain non-whitespace characters. |
| `ticketId` | `String` | None | Optional ticket context. |
| `organizationId` | `String` | None | Optional organization context. |
| `notes` | `String` | None | Optional explanatory or work-detail text. |
| `startedAt` | `Instant` | `@NotNull` | Start timestamp with an absolute point-in-time representation. |
| `durationSeconds` | `long` | `@Positive` | Duration in seconds. Because this is a primitive, its default value is `0`, which does not satisfy `@Positive`. |

The primitive `long` is intentionally different from the nullable `Long` used by `UpdateTimeEntryInput`: a create request always carries a numeric duration at the Java object level, while an update request can omit duration.

## Update Time Entry Input

Source: [UpdateTimeEntryInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/UpdateTimeEntryInput.java)

`UpdateTimeEntryInput` identifies an existing entry and carries fields that may be changed.

| Field | Java Type | Validation | Description |
| --- | --- | --- | --- |
| `id` | `String` | `@NotBlank` | Required identifier of the time entry to update. |
| `userId` | `String` | None | Optional replacement user identifier. |
| `ticketId` | `String` | None | Optional replacement ticket context. |
| `organizationId` | `String` | None | Optional replacement organization context. |
| `notes` | `String` | None | Optional replacement notes. |
| `startedAt` | `Instant` | None | Optional replacement start timestamp. |
| `durationSeconds` | `Long` | None | Optional replacement duration in seconds. The DTO does not apply `@Positive`; range and business validation must therefore occur elsewhere if required. |

The DTO does not declare whether omitted fields mean “leave unchanged” or whether explicitly supplied null values clear a field. That distinction is determined by the binding and service layers consuming the object.

## Start Timer Input

Source: [StartTimerInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/StartTimerInput.java)

`StartTimerInput` supplies optional context when a timer begins:

| Field | Java Type | Validation | Description |
| --- | --- | --- | --- |
| `ticketId` | `String` | None | Optional ticket associated with the running timer. |
| `organizationId` | `String` | None | Optional organization associated with the running timer. |
| `notes` | `String` | None | Optional notes captured at start time. |

No field is constrained with `@NotNull` or `@NotBlank`. The DTO therefore permits an empty context object from a Bean Validation perspective. Authentication, current-user resolution, timer uniqueness, and any requirement for ticket or organization context are not represented here.

## Stop Timer Input

Source: [StopTimerInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/StopTimerInput.java)

`StopTimerInput` has the same field set and validation surface as `StartTimerInput`:

| Field | Java Type | Validation | Description |
| --- | --- | --- | --- |
| `ticketId` | `String` | None | Optional ticket context supplied when stopping the timer. |
| `organizationId` | `String` | None | Optional organization context supplied when stopping the timer. |
| `notes` | `String` | None | Optional notes supplied when stopping the timer. |

The matching shapes allow callers to carry the same contextual identifiers across a timer lifecycle, but the DTOs do not enforce that values passed to start and stop are equal. That correlation belongs to the timer service or domain layer.

## Date Range Input

Source: [DateRangeInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/DateRangeInput.java)

`DateRangeInput` models a calendar-date range:

| Field | Java Type | Validation | Description |
| --- | --- | --- | --- |
| `startDate` | `LocalDate` | `@NotNull` | Required calendar date at the beginning of the requested range. |
| `endDate` | `LocalDate` | `@NotNull` | Required calendar date at the end of the requested range. |

Both fields are date-only values and do not carry a time zone or time-of-day. The class requires both values but does not check that `startDate` precedes or equals `endDate`. It also does not define whether the eventual query treats either boundary as inclusive.

## Data Flow

The DTOs participate in two related request patterns: direct entry creation and timer-based tracking. `DateRangeInput` is orthogonal to both and can support date-based retrieval or reporting when used by an external API component.

```mermaid
flowchart TD
    Request["Incoming API Request"] --> Choice{{"Tracking operation?"}}
    Choice -->|"Create entry"| Create["CreateTimeEntryInput"]
    Choice -->|"Start timer"| Start["StartTimerInput"]
    Choice -->|"Stop timer"| Stop["StopTimerInput"]
    Choice -->|"Update entry"| Update["UpdateTimeEntryInput"]
    Choice -->|"Date filtering"| Range["DateRangeInput"]
    Create --> Validate["Validate constraints"]
    Start --> Validate
    Stop --> Validate
    Update --> Validate
    Range --> Validate
    Validate --> Operation["Time-Tracking Operation"]
```

## Timer Lifecycle Interaction

The input models support a lifecycle without implementing it. Starting and stopping use separate objects, and neither object contains a timer ID, timestamp, or calculated duration. Consequently, the component that handles the timer operation must obtain the current user and time, locate the active timer, calculate elapsed time, and decide how the optional context is applied.

```mermaid
sequenceDiagram
    participant Client as API Client
    participant Binding as API Binding Layer
    participant Validator as Jakarta Validator
    participant Timer as Timer Service
    Client->>Binding: Submit StartTimerInput
    Binding->>Validator: Validate input
    Validator-->>Binding: Validation result
    Binding->>Timer: Start timer with optional context
    Timer-->>Client: Operation result
    Client->>Binding: Submit StopTimerInput
    Binding->>Validator: Validate input
    Validator-->>Binding: Validation result
    Binding->>Timer: Stop active timer and calculate duration
    Timer-->>Client: Operation result
```

## Validation And Semantics

### Constraint Summary

- `@NotBlank` on `CreateTimeEntryInput.userId` rejects null, empty, and whitespace-only values.
- `@NotBlank` on `UpdateTimeEntryInput.id` requires a usable entry identifier.
- `@NotNull` on `CreateTimeEntryInput.startedAt` requires a timestamp.
- `@Positive` on `CreateTimeEntryInput.durationSeconds` requires a value greater than zero.
- `@NotNull` on both `DateRangeInput` dates requires a complete date range.
- No validation annotations are present on `StartTimerInput` or `StopTimerInput`.
- No validation annotation is present on `UpdateTimeEntryInput.durationSeconds` or `UpdateTimeEntryInput.startedAt`.

These annotations only have an effect when the surrounding API stack invokes Jakarta Bean Validation. The DTO classes themselves do not perform validation in constructors or setters.

### Validation Not Expressed By The DTOs

Consumers should not infer the following rules from these classes because they are not encoded here:

- Whether a user, ticket, or organization identifier exists.
- Whether a user is authorized to create or update an entry.
- Whether an entry ID belongs to the authenticated tenant.
- Whether a date range is ordered, bounded, or inclusive.
- Whether a duration fits a maximum or minimum business threshold beyond the create-time `@Positive` check.
- Whether a timer already exists when starting or whether one exists when stopping.
- Whether start and stop context values must match.
- Whether null update fields are ignored, cleared, or rejected.

## Lombok And Object Construction

Each DTO uses the following Lombok annotations:

- `@Data` generates getters, setters, `equals`, `hashCode`, and `toString`.
- `@Builder` provides fluent builder-based construction.
- `@NoArgsConstructor` supports frameworks that require a no-argument constructor and setter-based binding.
- `@AllArgsConstructor` provides a constructor containing all declared fields.

For example, application code can construct a complete entry with the generated builder:

```java
CreateTimeEntryInput input = CreateTimeEntryInput.builder()
        .userId("user-123")
        .startedAt(startedAt)
        .durationSeconds(1800L)
        .ticketId("ticket-456")
        .build();
```

The example shows generated API only. It does not imply that the literal identifiers or duration are valid in a particular tenant.

## Design Considerations

### Absolute Versus Calendar Time

Completed entries use `Instant`, which represents an absolute point in time and is suitable for event timestamps. Date-range filtering uses `LocalDate`, which represents a calendar date without a time zone. Converting between these representations requires an explicit zone and boundary policy in the consuming service.

### Create And Update Asymmetry

Creation requires identity, start time, and a positive duration. Updating requires only the entry ID at the DTO validation level and makes all other values nullable or optional. This supports partial updates, but the service layer must define patch semantics and protect against invalid combinations.

### Context Is Optional

Ticket and organization context are optional in all operation DTOs that expose them. The absence of a constraint means the DTO can represent uncategorized work; it does not establish whether downstream reporting, authorization, or persistence accepts missing context.

## Extension Guidance

When changing this module:

1. Preserve the distinction between primitive `long` on create and nullable `Long` on update unless the API contract intentionally changes.
2. Add validation annotations only when the rule is stable at the transport boundary; cross-entity and authorization checks belong downstream.
3. Document any change to date boundary or time-zone semantics in the consuming API contract.
4. Consider compatibility for clients that use generated setters, no-argument constructors, or builder methods.
5. Treat public DTO field renames and type changes as API changes because the containing artifact is published for reuse.

## Source Files

- [CreateTimeEntryInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/CreateTimeEntryInput.java)
- [DateRangeInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/DateRangeInput.java)
- [StartTimerInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/StartTimerInput.java)
- [StopTimerInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/StopTimerInput.java)
- [UpdateTimeEntryInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/UpdateTimeEntryInput.java)
