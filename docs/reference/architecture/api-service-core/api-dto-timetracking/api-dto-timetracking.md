# Api Dto Timetracking

The Api Dto Timetracking module defines the Java input models used by the OpenFrame API for creating, updating, querying, and controlling time entries. The module is part of `openframe-api-service-core` and centralizes the request shapes exchanged by time-tracking operations.

Its five DTOs separate three related concerns:

- **Time-entry persistence:** creating and updating completed time entries.
- **Timer lifecycle:** starting and stopping an active timer.
- **Reporting filters:** constraining time-entry queries to a calendar date range.

The DTOs are data-only boundary objects. Lombok supplies builders, constructors, accessors, and value-oriented utility methods, while Jakarta Bean Validation annotations express required and positive-value constraints at the API boundary.

## Module Location

The source package is `com.openframe.api.dto.timetracking` in the `openframe-api-service-core` Maven artifact, published as part of OpenFrame OSS Library version `7.3.41`.

Source files:

- [`CreateTimeEntryInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/CreateTimeEntryInput.java)
- [`DateRangeInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/DateRangeInput.java)
- [`StartTimerInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/StartTimerInput.java)
- [`StopTimerInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/StopTimerInput.java)
- [`UpdateTimeEntryInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/timetracking/UpdateTimeEntryInput.java)

## Architecture Overview

The module sits between API callers and the time-tracking application services. Controllers or GraphQL data fetchers deserialize incoming requests into these DTOs, validation checks their annotated fields, and downstream services use the resulting values to create or modify time-entry records.

```mermaid
flowchart LR
    Client["API Client"] --> Boundary["API Boundary"]
    Boundary --> Validation["Bean Validation"]
    Validation --> Inputs["Time-Tracking Input DTOs"]
    Inputs --> Fetcher["TimeEntryDataFetcher"]
    Fetcher --> Service["Time-Tracking Service"]
    Service --> Repository["Time-Tracking Repository"]
    Repository --> Storage["Time-Entry Storage"]
    Inputs --> DateFilter["Date Range Filter"]
    DateFilter --> Fetcher
```

The module does not perform persistence, authorization, date-range comparison, duration calculation, or timer state transitions itself. Those behaviors belong to the consuming API and service layers. The DTOs provide the typed contract those layers consume.

## DTO Responsibilities

| DTO | Primary use | Required fields | Optional fields |
|---|---|---|---|
| `CreateTimeEntryInput` | Create a completed time entry | `userId`, `startedAt` | `ticketId`, `organizationId`, `notes`, `durationSeconds` |
| `UpdateTimeEntryInput` | Modify an existing time entry | `id` | `userId`, `ticketId`, `organizationId`, `notes`, `startedAt`, `durationSeconds` |
| `StartTimerInput` | Start a timer in an optional context | None | `ticketId`, `organizationId`, `notes` |
| `StopTimerInput` | Stop a timer in an optional context | None | `ticketId`, `organizationId`, `notes` |
| `DateRangeInput` | Filter entries by calendar dates | `startDate`, `endDate` | None |

## Data Flow by Operation

```mermaid
flowchart TD
    Operation["Time-Tracking Operation"] --> Choice{{"Operation Type"}}
    Choice -->|"Create"| Create["CreateTimeEntryInput"]
    Choice -->|"Update"| Update["UpdateTimeEntryInput"]
    Choice -->|"Start timer"| Start["StartTimerInput"]
    Choice -->|"Stop timer"| Stop["StopTimerInput"]
    Choice -->|"Query range"| Range["DateRangeInput"]
    Create --> Validate["Validate Input"]
    Update --> Validate
    Start --> Validate
    Stop --> Validate
    Range --> Validate
    Validate --> Execute["Execute API Operation"]
```

## CreateTimeEntryInput

`CreateTimeEntryInput` describes a completed time entry supplied directly by a caller.

| Field | Java type | Validation | Meaning |
|---|---|---|---|
| `userId` | `String` | `@NotBlank` | Identifies the user associated with the entry. |
| `ticketId` | `String` | None | Optionally associates the entry with a ticket. |
| `organizationId` | `String` | None | Optionally associates the entry with an organization. |
| `notes` | `String` | None | Free-form context for the entry. |
| `startedAt` | `Instant` | `@NotNull` | The timestamp at which the work began. |
| `durationSeconds` | `long` | `@Positive` | Duration of the work in seconds when supplied as a positive value. |

`userId` and `startedAt` are mandatory. `durationSeconds` is a primitive `long`, so its Java default is zero; the `@Positive` constraint means a validated request must provide a value greater than zero. This DTO is therefore suited to recording a finished interval rather than representing an open timer.

## UpdateTimeEntryInput

`UpdateTimeEntryInput` identifies an existing entry and carries any fields that should be changed.

| Field | Java type | Validation | Meaning |
|---|---|---|---|
| `id` | `String` | `@NotBlank` | Identifies the time entry to update. |
| `userId` | `String` | None | Reassigns the entry to a user when supported by the consuming service. |
| `ticketId` | `String` | None | Changes the associated ticket. |
| `organizationId` | `String` | None | Changes the associated organization. |
| `notes` | `String` | None | Replaces or updates entry notes. |
| `startedAt` | `Instant` | None | Changes the recorded start timestamp. |
| `durationSeconds` | `Long` | None | Changes the duration; the wrapper type permits omission. |

Only `id` is required at the DTO boundary. The nullable `Long durationSeconds` distinguishes an omitted update from a supplied numeric value, unlike the primitive duration in `CreateTimeEntryInput`. Whether omitted fields preserve existing values, and whether a supplied null clears a value, is determined by the consuming service.

## StartTimerInput and StopTimerInput

`StartTimerInput` and `StopTimerInput` intentionally have the same shape:

| Field | Java type | Meaning |
|---|---|---|
| `ticketId` | `String` | Optional ticket context for the timer action. |
| `organizationId` | `String` | Optional organization context for the timer action. |
| `notes` | `String` | Optional notes associated with the action or resulting entry. |

The two separate types communicate different lifecycle operations even though their fields are currently identical. Keeping them distinct allows the API contract and downstream method signatures to evolve independently—for example, if starting later requires a category or stopping later requires a completion note.

These DTOs do not contain a timer identifier, timestamp, or duration. The service layer is responsible for resolving the active timer and determining lifecycle timestamps and elapsed duration.

## DateRangeInput

`DateRangeInput` represents an inclusive-or-exclusive date interval according to the query implementation that consumes it. The DTO itself only guarantees that both boundaries are present:

| Field | Java type | Validation | Meaning |
|---|---|---|---|
| `startDate` | `LocalDate` | `@NotNull` | Lower calendar-date boundary. |
| `endDate` | `LocalDate` | `@NotNull` | Upper calendar-date boundary. |

Because the fields use `LocalDate`, the input expresses calendar dates without time zones or times of day. The service or repository layer must define boundary inclusivity, validate chronological ordering, and translate dates into timestamp predicates when querying stored entries.

## Validation and Construction Behavior

All five classes use Lombok annotations:

- `@Data` generates accessors and standard object methods.
- `@Builder` supports fluent construction in application code and tests.
- `@NoArgsConstructor` supports framework deserialization.
- `@AllArgsConstructor` supports complete programmatic construction.

Validation annotations are declarative and take effect only when the consuming API path invokes Jakarta Bean Validation. The DTO classes do not normalize strings, reject unknown relationships, enforce authorization, or compare `startDate` with `endDate`.

```mermaid
flowchart TD
    Deserialize["Deserialize Request"] --> Construct["Construct DTO"]
    Construct --> Validate["Run Jakarta Validation"]
    Validate --> Decision{{"Valid?"}}
    Decision -->|"No"| Error["Return Validation Error"]
    Decision -->|"Yes"| Consumer["Invoke Time-Tracking Consumer"]
    Consumer --> Persist["Persist or Query Time Entry"]
```

## Integration Points

The module is consumed by the API-service layer, particularly time-entry API handling represented in the module tree by `TimeEntryDataFetcher`. The surrounding API service also provides configuration, authentication, data loading, and persistence integration; those concerns are outside this DTO package.

At runtime, a typical flow is:

1. An API client submits a create, update, timer, or date-range request.
2. The API boundary maps the request to the corresponding DTO.
3. Jakarta Bean Validation checks required and positive-value constraints.
4. The time-entry data-fetching or service layer interprets the DTO.
5. The service applies authorization, business rules, timer state transitions, and persistence behavior.
6. The API returns the operation result through its surrounding GraphQL or REST contract.

## Design Considerations

- Keep `CreateTimeEntryInput` and `UpdateTimeEntryInput` separate because creation requires a complete interval while updates are partial.
- Preserve `Long` in `UpdateTimeEntryInput` when adding patch semantics; changing it to `long` would remove the ability to distinguish omission from zero.
- Treat `Instant` values as absolute timestamps and `LocalDate` values as calendar boundaries. Do not silently substitute one for the other.
- Do not infer date-range ordering from `DateRangeInput`; validate `startDate` and `endDate` in the consuming service or query layer.
- Do not assume that optional ticket or organization identifiers are valid merely because they are non-null. Relationship and tenant checks belong to application services.
- Keep start and stop inputs distinct even while their fields match, because their semantic contracts are different.

## Summary

Api Dto Timetracking is a compact API-contract module for time-entry workflows. It defines validated request data for completed entries, partial updates, timer lifecycle actions, and calendar-range queries. Its deliberately thin design keeps transport concerns separate from timer state management, authorization, persistence, and reporting rules implemented by the surrounding API-service components.
