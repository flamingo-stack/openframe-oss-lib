# Api Dto Audit

The Api Dto Audit module defines the GraphQL-facing input objects used to filter audit events and operational logs, together with the sort descriptor used by log queries. It belongs to the `openframe-api-service-core` artifact and provides a small, strongly typed boundary between API clients and the audit and logging data-access layers.

The module contains three DTOs:

- `AuditEventFilterInput` describes filters for audit-event searches.
- `LogFilterInput` describes date, timestamp, classification, tenant, and device filters for log searches.
- `LogSortInput` describes the requested log sort field and direction.

These classes are transport objects rather than persistence models. They carry client-supplied query criteria into API data fetchers and downstream services, where the criteria can be translated into repository or analytics queries.

## Module Location

The Java package is `com.openframe.api.dto.audit` within the `openframe-api-service-core` module.

The source files are:

- [`AuditEventFilterInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/audit/AuditEventFilterInput.java)
- [`LogFilterInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/audit/LogFilterInput.java)
- [`LogSortInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/audit/LogSortInput.java)

## Architecture Overview

Api Dto Audit sits at the API boundary. GraphQL requests populate these input objects, API data fetchers consume them, and the service or repository layer applies the criteria to audit-event or log queries.

```mermaid
flowchart LR
    Client["GraphQL Client"] --> ApiSchema["GraphQL API Schema"]
    ApiSchema --> AuditInputs["Api Dto Audit Inputs"]
    AuditInputs --> Fetchers["Audit and Log Data Fetchers"]
    Fetchers --> Services["Application Services"]
    Services --> Stores["Audit and Log Data Stores"]

    AuditInputs --> AuditFilter["AuditEventFilterInput"]
    AuditInputs --> LogFilter["LogFilterInput"]
    AuditInputs --> LogSort["LogSortInput"]
```

The DTOs are intentionally independent of query execution. They do not fetch data, enforce authorization, or perform persistence operations. Those responsibilities remain with the API service, security, data-fetcher, and repository layers that consume the inputs.

## Component Responsibilities

### AuditEventFilterInput

`AuditEventFilterInput` represents a multi-dimensional audit-event filter. Its fields allow callers to constrain events by:

- Time range through `occurredFrom` and `occurredTo`.
- Actor classification and identity through `actorTypes` and `actorIds`.
- Action names through `actions`.
- Result status through `outcomes`.
- Target classification and identity through `targetTypes` and `targetIds`.
- Organization scope through `organizationIds` and `withoutOrganization`.
- Related devices through `deviceIds`.
- Event relationships through `correlationId`, `parentEventId`, and `rootEventId`.
- Remote-session association through `remoteSessionIds`.
- Event hierarchy through `topLevelOnly`.

The actor and outcome lists use the domain types `AuditActorType` and `AuditOutcome` from the audit data model. This keeps those filter values aligned with the domain vocabulary instead of accepting arbitrary strings.

The event relationship fields support tracing a single operation across related audit records. For example, a caller can search by a correlation identifier, select a specific parent event, or restrict results to top-level events.

### LogFilterInput

`LogFilterInput` is the GraphQL input filter for log operations. It supports both calendar-based and timestamp-based constraints:

- `startDate` and `endDate` provide `LocalDate` boundaries for date-oriented searches.
- `timestampFrom` and `timestampTo` provide `Instant` boundaries for precise time filtering.
- `eventTypes`, `toolTypes`, and `severities` classify the log records to return.
- `organizationIds` limits results to selected organizations.
- `deviceId` limits results to a single device.

The DTO contains both date and timestamp ranges because log consumers may need either user-facing calendar filtering or precise event-time filtering. The implementation that consumes this object is responsible for defining how overlapping date and timestamp criteria are combined.

`LogFilterInput` uses Lombok `@Builder`, `@NoArgsConstructor`, and `@AllArgsConstructor` in addition to `@Data`. As a result, it supports GraphQL or framework construction as well as convenient programmatic construction in tests and service code.

### LogSortInput

`LogSortInput` carries the ordering requested for a log query:

- `field` identifies the `LogSortField` member on which results should be ordered.
- `direction` identifies ascending or descending behavior through the shared `SortDirection` type.

The class does not contain sorting logic. Consumers translate this descriptor into the sort representation required by the underlying data source. Keeping the field and direction separate gives the API a structured alternative to accepting a raw sort expression.

Like `LogFilterInput`, `LogSortInput` provides Lombok-generated accessors, constructors, and a builder.

## Data Flow

The usual request path is:

```mermaid
flowchart TD
    Start["Client Sends Audit or Log Query"] --> Parse["GraphQL Parses Input"]
    Parse --> Select["Select DTO by Query Type"]
    Select --> AuditChoice{{"Audit Event Query?"}}
    AuditChoice -->|"Yes"| AuditInput["Build AuditEventFilterInput"]
    AuditChoice -->|"No"| LogInput["Build LogFilterInput"]
    LogInput --> SortChoice{{"Sort Requested?"}}
    SortChoice -->|"Yes"| SortInput["Build LogSortInput"]
    SortChoice -->|"No"| Fetch["Invoke Data Fetcher"]
    SortInput --> Fetch
    AuditInput --> Fetch
    Fetch --> Apply["Apply Scope, Filters, and Sorting"]
    Apply --> Results["Return API Results"]
```

## Type and Boundary Semantics

### Temporal Values

`AuditEventFilterInput` uses `Instant` for event occurrence boundaries. `LogFilterInput` combines `LocalDate` for calendar boundaries with `Instant` for exact timestamps. API clients should provide values that match the GraphQL scalar configuration used by the host service.

### Collections

Actor, action, outcome, target, organization, device, session, event-type, tool-type, and severity criteria are represented as lists where multiple values are meaningful. The DTOs do not specify whether a list is interpreted as an inclusive match, exclusive match, or another predicate; that behavior belongs to the consuming query implementation.

### Nullable Criteria

All fields are nullable reference types in Java. An omitted field therefore represents an unspecified criterion at the DTO level. Consumers must decide whether a null value means no restriction and must validate any combinations that are not supported by the underlying query.

### Domain Enums and Shared Types

The audit filter uses the audit domain enums `AuditActorType` and `AuditOutcome`. The log sort descriptor uses `LogSortField` and the shared API `SortDirection` type. These typed fields prevent clients from bypassing the API's declared vocabulary with arbitrary values.

## Lombok and Construction Model

`AuditEventFilterInput` uses Lombok `@Data`, which supplies getters, setters, equality, hashing, and a string representation. `LogFilterInput` and `LogSortInput` add builder and constructor annotations to support both framework binding and explicit object creation.

The generated methods are part of the DTO contract at compile time. Changes to field names or types can therefore affect GraphQL binding, generated schema behavior, client queries, tests, and any service code that constructs these objects.

## Integration Considerations

When extending this module:

1. Add a field only when the consuming API and query implementation can apply it consistently.
2. Prefer existing domain enums or shared API types for constrained values.
3. Preserve the distinction between calendar dates and absolute timestamps.
4. Document how multiple criteria combine, especially when date and timestamp ranges are both supplied.
5. Keep authorization and tenant enforcement outside the DTO. A filter object describes requested criteria; it does not grant access to the requested data.
6. Treat field renames and type changes as API contract changes because these classes are exposed through GraphQL input binding.

## Relationship to the Host Service

Api Dto Audit is a focused DTO slice of `openframe-api-service-core`. It complements the host service's API configuration, data-fetcher, security, and persistence integrations, but does not replace them. In a running service, the DTOs are most useful as the stable input contract that lets those layers evolve independently while retaining a consistent audit and log query vocabulary.

## Summary

Api Dto Audit provides three concise API boundary types:

- `AuditEventFilterInput` supports detailed audit-event discovery and event-trace filtering.
- `LogFilterInput` supports broad log filtering by time, classification, organization, and device.
- `LogSortInput` provides structured log ordering.

Together, they convert client query criteria into typed Java objects that can be validated, scoped, and translated by the surrounding API service without coupling clients directly to storage-specific query syntax.
