# Api Dto Organization

The Api Dto Organization module defines the typed request objects used to filter and sort organizations in the OpenFrame API service. It is a small transport-layer module in the `com.openframe.api.dto.organization` package and contains no persistence or business-service implementation.

The module exposes two GraphQL-oriented DTOs:

- `OrganizationFilterInput` describes optional organization search constraints.
- `OrganizationSortInput` describes a supported sort field and sort direction.

Together, these types form the input contract consumed by the organizations query and the API service components that translate query arguments into repository or service calls.

## Module Scope

Api Dto Organization is part of the `openframe-api-service-core` Maven artifact, published as `com.openframe.oss:openframe-api-service-core` at version `7.3.41` in the indexed repository state. Its classes are intended to be consumed by the API GraphQL layer rather than instantiated as domain entities.

The module is deliberately limited to request-shape modeling:

- It gives GraphQL inputs a Java representation.
- It provides Bean Validation metadata for the organization status value.
- It constrains sort requests through the `OrganizationSortField` and `SortDirection` types.
- It carries temporal boundaries as UTC-capable `Instant` values.

It does not perform filtering, sorting, authorization, organization lookup, or database access.

## Architecture Overview

The module sits between the GraphQL request boundary and the API service or data-access layers. A resolver or data fetcher receives the DTOs, validates the input, and passes the resulting criteria to application services. Those downstream components decide how to apply the criteria to organization data.

```mermaid
flowchart LR
    Client["GraphQL Client"] --> Query["Organizations Query"]
    Query --> Filter["OrganizationFilterInput"]
    Query --> Sort["OrganizationSortInput"]
    Filter --> Validation["Bean Validation"]
    Sort --> Validation
    Validation --> Fetcher["Organization Resolver or Data Fetcher"]
    Fetcher --> Service["Organization Service"]
    Service --> Repository["Organization Repository"]
    Repository --> Result["Organization Results"]
```

The DTOs are data carriers in this flow. They do not own the query execution policy represented by the downstream service and repository stages.

## Components

### Organization Filter Input

`OrganizationFilterInput` is a Lombok `@Data` class representing optional organization filters. Its source file is [`OrganizationFilterInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/organization/OrganizationFilterInput.java).

The available fields are:

| Field | Java Type | Meaning |
| --- | --- | --- |
| `category` | `String` | Restricts organizations by category. The accepted category vocabulary is defined outside this DTO by the API and domain layers. |
| `minEmployees` | `Integer` | Inclusive or implementation-defined lower employee-count constraint. The DTO carries the value but does not apply comparison semantics. |
| `maxEmployees` | `Integer` | Inclusive or implementation-defined upper employee-count constraint. The DTO carries the value but does not apply comparison semantics. |
| `hasActiveContract` | `Boolean` | Restricts results according to whether the organization has an active contract. |
| `status` | `String` | Organization lifecycle status. Bean Validation restricts the value to `ACTIVE` or `ARCHIVED`. |
| `lastActivityFrom` | `Instant` | Inclusive lower bound for the last-activity range, documented as UTC. |
| `lastActivityTo` | `Instant` | Inclusive upper bound for the last-activity range, documented as UTC. |

The class uses `@Pattern(regexp = "ACTIVE|ARCHIVED")` on `status`. This is an input-shape constraint, not a domain-state transition: it rejects unsupported status text but does not change organization state.

Because all fields are nullable reference types, callers can omit individual criteria. A null field should be interpreted by the consuming API layer according to its query semantics; this DTO itself does not distinguish between an omitted value and a deliberately supplied null.

### Organization Sort Input

`OrganizationSortInput` is a Lombok-backed typed sort request. Its source file is [`OrganizationSortInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/organization/OrganizationSortInput.java).

It contains two fields:

| Field | Java Type | Meaning |
| --- | --- | --- |
| `field` | `OrganizationSortField` | The organization property by which results should be ordered. Using an enum-like type prevents arbitrary field names from entering the query contract. |
| `direction` | `SortDirection` | The requested ordering direction, shared with the API DTO layer. |

The class supplies:

- `@Builder` for readable programmatic construction.
- `@NoArgsConstructor` and `@AllArgsConstructor` for framework and direct construction paths.
- `@Data` for accessors and value-style utility methods.

The implementation intentionally delegates the list of supported fields to `OrganizationSortField` rather than accepting a free-form string. This supports safer query translation and reduces the risk of exposing unsupported or unsafe sort expressions.

## Input Processing Flow

The normal processing sequence is validation followed by translation. The DTOs only represent the first two stages; the remaining stages belong to the API service architecture.

```mermaid
sequenceDiagram
    participant Client as "GraphQL Client"
    participant API as "API Layer"
    participant Validator as "Bean Validation"
    participant Fetcher as "Organization Fetcher"
    participant Service as "Organization Service"
    participant Store as "Organization Data Store"

    Client->>API: Submit organizations query
    API->>Validator: Bind filter and sort inputs
    Validator-->>API: Validated DTOs or validation errors
    API->>Fetcher: Pass OrganizationFilterInput and OrganizationSortInput
    Fetcher->>Service: Translate criteria to organization query
    Service->>Store: Execute filtered and sorted lookup
    Store-->>Service: Organization records
    Service-->>Fetcher: Application results
    Fetcher-->>Client: GraphQL response
```

For `OrganizationFilterInput`, validation primarily concerns the `status` pattern. Range consistency, such as whether `lastActivityFrom` precedes `lastActivityTo`, is not enforced by the class shown here and must be handled by the consuming application layer if required.

For `OrganizationSortInput`, enum conversion and downstream query translation determine which sort operations are ultimately supported. A non-null `field` and `direction` are not enforced by annotations in this class, so schema-level nullability or service-level validation may provide additional guarantees.

## Design Characteristics

### Transport Contract Rather Than Domain Model

The classes model API arguments and should not be treated as persistent organization records. They contain client-selected criteria, not organization identity, ownership, contract details, or audit state.

### Explicit Temporal Semantics

The last-activity fields use `Instant`, avoiding local-time ambiguity at the DTO boundary. Their Javadoc specifies inclusive UTC range boundaries. Consumers should preserve those semantics when converting the values into database predicates or service queries.

### Restricted Status Values

The status pattern provides a narrow, visible contract: only `ACTIVE` and `ARCHIVED` are accepted by the declared validation rule. Any future status expansion requires coordinated changes to the validation expression and the downstream API behavior.

### Typed Sorting

Using `OrganizationSortField` instead of a string makes supported ordering options discoverable and gives the API layer a finite set of values to translate. `SortDirection` provides a shared direction abstraction rather than duplicating ascending and descending constants in this module.

## Usage Guidance

When adding a new organization filter:

1. Add the field to `OrganizationFilterInput` with an appropriate Java type.
2. Add validation metadata only when the constraint is part of the transport contract.
3. Update the GraphQL schema and the consuming resolver or data fetcher as required.
4. Ensure the service and repository layers define the field's comparison and null-handling semantics.
5. Add tests for valid input, invalid input, omitted input, and boundary values.

When adding a new organization sort option:

1. Add the option to `OrganizationSortField` rather than accepting a raw field name.
2. Update query translation in the consuming service or repository layer.
3. Verify null ordering and deterministic tie-breaking behavior.
4. Update GraphQL schema exposure and API tests.

## Validation and Edge Cases

The DTO declarations leave several cross-field concerns to downstream code:

- `minEmployees` should be checked against `maxEmployees` when both are supplied.
- `lastActivityFrom` should be checked against `lastActivityTo` when both are supplied.
- Negative employee counts may need rejection if the domain contract disallows them.
- Null `field` or `direction` may need rejection if sorting is requested.
- Unknown or newly introduced status values require coordinated contract changes.
- Time-zone normalization should remain UTC-based when values are converted into persistence predicates.

These are intentionally not inferred as implemented behavior in this module because neither class defines those checks.

## Testing Considerations

Tests for Api Dto Organization should focus on contract behavior at the API boundary:

- Construct `OrganizationFilterInput` with each individual criterion.
- Verify `ACTIVE` and `ARCHIVED` pass status validation.
- Verify other status strings fail the declared pattern constraint.
- Verify both activity boundaries are retained with their UTC instant values.
- Construct `OrganizationSortInput` through its builder and constructors.
- Verify the selected `OrganizationSortField` and `SortDirection` are preserved.
- Exercise omitted and null values according to the GraphQL schema's nullability rules.
- Test cross-field range validation at the service or resolver layer if that behavior is required.

## Dependencies And Consumers

Api Dto Organization depends directly on:

- Jakarta Bean Validation's `@Pattern` annotation.
- Lombok annotations used to generate accessors and constructors.
- Java's `Instant` type.
- The shared `SortDirection` type from `com.openframe.api.dto.shared`.
- The organization sort-field type referenced by `OrganizationSortInput`.

At runtime, the module is consumed by the API service's organization query path. The broader `openframe-api-service-core` artifact also contains organization controllers, data fetchers, data loaders, and services, but those components are outside the two core components documented here. They are the appropriate place to document request authorization, query execution, pagination, persistence, and response mapping.

The published OpenFrame OSS Tenant application is a downstream Maven consumer of the library artifact. Because these DTOs are part of a published API-service-core package, changes to field names, types, validation rules, or enum contracts should be treated as compatibility-sensitive changes.

## Compatibility Notes

Changing a DTO field can affect multiple boundaries at once:

- GraphQL schema binding and generated client expectations.
- Resolver or data-fetcher method signatures.
- Service-to-repository query translation.
- Validation and error responses.
- Downstream applications consuming the published Maven artifact.

Prefer additive changes when possible. For a breaking change, coordinate the Java DTO, GraphQL schema, validation behavior, query translation, and consumer releases together.
