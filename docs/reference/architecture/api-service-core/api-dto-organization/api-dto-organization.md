# Api Dto Organization

## Purpose

The Api Dto Organization module defines the typed input objects used to filter and sort organizations in the API service. It belongs to the API service core and provides a boundary between client-supplied organization query parameters and the service layer that interprets those parameters.

The module contains two DTOs:

- `OrganizationFilterInput` represents optional organization filtering criteria.
- `OrganizationSortInput` represents an optional sort field and sort direction.

These classes are data carriers. They do not query persistence, apply business rules, or perform organization authorization. Those responsibilities remain with the API controllers, GraphQL data fetchers, services, and repositories that consume the inputs.

## Module Location

The DTOs are in the `com.openframe.api.dto.organization` package within the API service core artifact. The module is published as part of `com.openframe.oss:openframe-api-service-core` version `7.3.41`.

## Architecture Overview

Api Dto Organization sits at the API input boundary. A client submits organization query arguments, the API framework binds those arguments to the DTOs, and downstream query handling translates the values into filtering and ordering operations.

```mermaid
flowchart LR
    Client["API Client"] --> Request["Organization Query Request"]
    Request --> Filter["OrganizationFilterInput"]
    Request --> Sort["OrganizationSortInput"]
    Filter --> Query["Organization Query Handling"]
    Sort --> Query
    Query --> Fetcher["Organization Data Fetcher"]
    Fetcher --> Repository["Organization Persistence Access"]
    Repository --> Response["Organization Query Response"]
```

The DTOs intentionally keep the boundary narrow:

- Filtering values are represented as simple scalar properties and UTC timestamps.
- Status values are constrained to the supported `ACTIVE` and `ARCHIVED` values through Jakarta Bean Validation.
- Sorting uses an enum-typed field and a shared `SortDirection`, preventing arbitrary field names from being passed through the typed input model.

## Components

### Organization Filter Input

`OrganizationFilterInput` is a Lombok data class representing organization filtering criteria. Every property is optional at the Java field level, allowing callers to combine only the restrictions they need.

| Property | Type | Meaning |
| --- | --- | --- |
| `category` | `String` | Filters organizations by category. |
| `minEmployees` | `Integer` | Establishes a lower bound for employee count. |
| `maxEmployees` | `Integer` | Establishes an upper bound for employee count. |
| `hasActiveContract` | `Boolean` | Filters by whether an organization has an active contract. |
| `status` | `String` | Filters by organization lifecycle status. Accepted values are `ACTIVE` and `ARCHIVED`. |
| `lastActivityFrom` | `Instant` | Inclusive lower bound of the last-activity range, expressed in UTC. |
| `lastActivityTo` | `Instant` | Inclusive upper bound of the last-activity range, expressed in UTC. |

The `status` property carries a `@Pattern` constraint with the expression `ACTIVE|ARCHIVED`. Invalid non-null values should fail validation with the message `status must be ACTIVE or ARCHIVED` before normal query processing proceeds.

The employee bounds and activity bounds are represented independently. The DTO declares the values but does not itself enforce cross-field rules such as requiring the minimum to be less than or equal to the maximum, or requiring `lastActivityFrom` to precede `lastActivityTo`. Any such consistency checks must be handled by the consuming validation or query layer.

### Organization Sort Input

`OrganizationSortInput` is a typed sort descriptor with two properties:

| Property | Type | Meaning |
| --- | --- | --- |
| `field` | `OrganizationSortField` | Identifies the supported organization field used for ordering. |
| `direction` | `SortDirection` | Identifies the ordering direction. |

The field is represented by `OrganizationSortField`, rather than a free-form string. This constrains callers to sortable fields exposed by the organization API contract. The direction uses the shared `com.openframe.api.dto.shared.SortDirection` type so ordering semantics remain consistent with other API inputs.

The class provides a builder, a no-argument constructor, an all-arguments constructor, getters, setters, and standard data-class methods through Lombok annotations. It therefore supports both framework binding and programmatic construction.

## Request Processing Flow

The following flow describes the DTO-level processing boundary without assuming a particular persistence implementation.

```mermaid
flowchart TD
    Start["Organization Query"] --> Bind["Bind Query Arguments"]
    Bind --> Validate["Validate OrganizationFilterInput"]
    Validate --> ValidStatus{{"Status Valid?"}}
    ValidStatus -->|"No"| Reject["Return Validation Error"]
    ValidStatus -->|"Yes"| Build["Build Organization Query"]
    Bind --> Sort["Read OrganizationSortInput"]
    Sort --> SortField["Resolve OrganizationSortField"]
    SortField --> Build
    Build --> Execute["Execute Query"]
    Execute --> Result["Return Organizations"]
```

## Validation And Semantics

### Optional Criteria

The DTOs do not define default values. An omitted property remains unset, so downstream query handling can distinguish an unfiltered dimension from a supplied criterion. Consumers should avoid interpreting an unset filter as a zero, empty string, or false value unless that behavior is explicitly part of the API contract.

### Status Validation

Status validation is declarative and applies to values supplied to `OrganizationFilterInput`. The supported values are:

- `ACTIVE`
- `ARCHIVED`

The regular expression is case-sensitive. Values such as `active`, `archived`, or other lifecycle labels do not satisfy the declared constraint.

### Numeric Ranges

`minEmployees` and `maxEmployees` model lower and upper employee-count bounds. The DTO does not declare a positivity constraint or a cross-field ordering constraint. Consumers should apply any domain-specific range validation before constructing a persistence query.

### Activity Ranges

`lastActivityFrom` and `lastActivityTo` use Java `Instant`, making the intended representation an absolute point in time. Both bounds are documented as inclusive and UTC-based. The DTO does not validate that both values are present together or that the lower bound is earlier than the upper bound.

### Sort Safety

`OrganizationSortInput` avoids arbitrary string-based ordering. Its enum field provides a finite set of supported sort keys, while `SortDirection` standardizes ascending and descending behavior. Query handling should map these enum values to known persistence fields rather than concatenate client input into a query expression.

## Relationship To The API Service Core

Api Dto Organization is a contract-oriented module inside the API service core. Its neighboring API layers have distinct roles:

- API controllers expose HTTP-facing operations and coordinate request handling.
- GraphQL data fetchers resolve organization query operations and consume typed arguments.
- Data loaders can batch or enrich related organization data where required.
- Services apply business workflows and domain rules.
- Persistence repositories execute organization queries.

Api Dto Organization should remain focused on transport models. Changes to these classes can affect GraphQL schema binding, validation behavior, generated client expectations, and downstream query construction, so additions or renames should be treated as API contract changes.

## Extension Guidelines

When extending this module:

1. Add a filter property only when the API contract and query implementation can interpret it consistently.
2. Use an enum for a finite set of accepted values instead of accepting arbitrary strings where practical.
3. Add field-level validation for independently valid values, such as a constrained status or a non-negative employee count.
4. Add cross-field validation in a validator or service boundary when correctness depends on multiple properties.
5. Preserve UTC and inclusive-bound semantics when changing activity range fields.
6. Keep sorting mapped to an allowlisted `OrganizationSortField` value and never treat the field as an unchecked query fragment.

## Summary

Api Dto Organization provides the typed organization filtering and sorting inputs used by the API service core. `OrganizationFilterInput` captures category, employee-count, contract, status, and last-activity criteria, with explicit validation for lifecycle status. `OrganizationSortInput` pairs an allowlisted organization sort field with the shared sort direction type. Together, they make organization query intent explicit while leaving validation beyond field-level constraints and query execution to the surrounding API layers.
