# Api Dto Organization

The Api Dto Organization module defines the GraphQL input objects used to filter and sort organizations in the OpenFrame API service. It contains two small, validation-aware data-transfer objects:

- `OrganizationFilterInput` describes optional organization search criteria.
- `OrganizationSortInput` describes a supported sort field and sort direction.

Together, these types form the request-side contract for organization collection queries. They do not retrieve data, apply filtering, or perform sorting themselves. Instead, they carry validated client intent from the GraphQL boundary into the API service and repository layers.

## Module Position

Api Dto Organization is a child module of the API DTO area within the API Service Core library. Its classes are in the `com.openframe.api.dto.organization` package and are published as part of the `com.openframe.oss:openframe-api-service-core` Maven artifact.

```mermaid
flowchart TD
    Client["GraphQL Client"] --> ApiLayer["API Service Core"]
    ApiLayer --> OrganizationDto["Api Dto Organization"]
    OrganizationDto --> OrganizationQuery["Organization Query Processing"]
    OrganizationQuery --> OrganizationData["Organization Data Access"]
```

The module is intentionally limited to transport and validation concerns. Query controllers or data fetchers consume these inputs, while downstream services translate them into organization query criteria.

## Components

| Component | Role | Main Responsibilities |
| --- | --- | --- |
| `OrganizationFilterInput` | Filter DTO | Captures category, employee-count, contract, status, and last-activity constraints. |
| `OrganizationSortInput` | Sort DTO | Captures a supported organization sort field and a shared sort direction. |
| `OrganizationSortField` | Sort-field enum | Constrains sorting to the supported `LAST_ACTIVITY` field. |

The first two classes are the public DTO components of this module. `OrganizationSortField` is a required type for the sort DTO and is defined in the same organization DTO package.

## OrganizationFilterInput

`OrganizationFilterInput` is a Lombok `@Data` class representing optional organization filtering criteria. It is documented as a GraphQL input type and is intended to map to the corresponding GraphQL schema input.

### Fields

| Field | Type | Meaning |
| --- | --- | --- |
| `category` | `String` | Restricts results to an organization category. The accepted category vocabulary is owned by the consuming query layer or schema. |
| `minEmployees` | `Integer` | Inclusive or query-defined lower bound for employee count. The DTO itself does not enforce a non-negative value or a relationship with `maxEmployees`. |
| `maxEmployees` | `Integer` | Inclusive or query-defined upper bound for employee count. The DTO itself does not enforce a non-negative value or a relationship with `minEmployees`. |
| `hasActiveContract` | `Boolean` | Restricts organizations according to whether they have an active contract. A `null` value represents an unspecified criterion. |
| `status` | `String` | Organization lifecycle status. Bean validation limits the value to `ACTIVE` or `ARCHIVED`. |
| `lastActivityFrom` | `Instant` | Inclusive lower bound of the last-activity interval, interpreted in UTC. |
| `lastActivityTo` | `Instant` | Inclusive upper bound of the last-activity interval, interpreted in UTC. |

All fields are nullable because the object represents a composable filter. An omitted field should not add a restriction unless the consuming query implementation assigns a default.

### Validation Behavior

The `status` field is annotated with `@Pattern` using the regular expression `ACTIVE|ARCHIVED`. When Jakarta Bean Validation is applied, values outside those two literals fail validation with the message `status must be ACTIVE or ARCHIVED`.

The class does not declare validation annotations for:

- Employee-count bounds.
- The ordering of `lastActivityFrom` and `lastActivityTo`.
- The accepted values of `category`.
- Cross-field combinations such as contract status and organization status.

Those rules, if required, must be enforced by the schema, service layer, or query implementation. The DTO's `Instant` fields provide a typed representation for time boundaries but do not by themselves validate range ordering.

## OrganizationSortInput

`OrganizationSortInput` is a Lombok data class for typed organization ordering. It has a builder, a no-argument constructor, and an all-argument constructor, which supports both framework binding and programmatic construction.

### Fields

| Field | Type | Meaning |
| --- | --- | --- |
| `field` | `OrganizationSortField` | The organization property used for ordering. The current enum supports `LAST_ACTIVITY`. |
| `direction` | `SortDirection` | The ascending or descending direction supplied by the shared API DTO sort contract. |

The class-level documentation states that the `field` type constrains callers to supported orderings. This prevents clients from requesting arbitrary property names through a free-form string.

`SortDirection` is imported from the shared DTO package. Its definition is outside the Api Dto Organization component set supplied for this module, so this document treats it as the shared direction contract without assuming its exact enum members.

## Request Processing Flow

The DTOs are populated at the API boundary and then interpreted by downstream query logic. The DTO classes do not directly call repositories or mutate organization records.

```mermaid
sequenceDiagram
    participant Client as GraphQL Client
    participant Boundary as API Boundary
    participant Filter as OrganizationFilterInput
    participant Sort as OrganizationSortInput
    participant Service as Organization Query Service
    participant Store as Organization Data Access
    Client->>Boundary: Submit organizations query
    Boundary->>Filter: Bind optional filter arguments
    Boundary->>Sort: Bind optional sort arguments
    Boundary->>Boundary: Apply Jakarta validation
    Boundary->>Service: Pass filter and sort criteria
    Service->>Store: Execute translated organization query
    Store-->>Service: Return matching organizations
    Service-->>Client: Return organization page or collection
```

If validation fails, the normal request pipeline should stop before the service executes the query. The DTOs themselves do not define the error transport format; that responsibility belongs to the API and GraphQL error-handling layers.

## Component Interaction

The following relationships show the type-level design:

```mermaid
classDiagram
    class OrganizationFilterInput {
        +String category
        +Integer minEmployees
        +Integer maxEmployees
        +Boolean hasActiveContract
        +String status
        +Instant lastActivityFrom
        +Instant lastActivityTo
    }
    class OrganizationSortInput {
        +OrganizationSortField field
        +SortDirection direction
    }
    class OrganizationSortField {
        <<enumeration>>
        LAST_ACTIVITY
    }
    class SortDirection {
        <<shared sort type>>
    }
    OrganizationSortInput --> OrganizationSortField : selects
    OrganizationSortInput --> SortDirection : uses
```

`OrganizationFilterInput` and `OrganizationSortInput` are independent inputs. A query may use either one, both, or neither, depending on the API operation's schema and resolver behavior.

## Data and Time Semantics

The last-activity fields are `java.time.Instant` values. This gives callers a timezone-independent timestamp representation and aligns the documented interval with UTC:

- `lastActivityFrom` is the inclusive lower boundary.
- `lastActivityTo` is the inclusive upper boundary.
- The DTO does not normalize timestamps or resolve an invalid interval.
- Query logic should define behavior when one boundary is absent or when the lower boundary is later than the upper boundary.

Employee bounds are represented by `Integer`, allowing omission through `null`. The consuming layer should decide whether bounds are inclusive and how invalid or contradictory values are reported.

## Typical Usage Shape

The following example illustrates the intended object shape without prescribing a particular resolver or service API:

```java
OrganizationFilterInput filter = new OrganizationFilterInput();
filter.setCategory("managed-services");
filter.setMinEmployees(10);
filter.setHasActiveContract(true);
filter.setStatus("ACTIVE");
filter.setLastActivityFrom(Instant.parse("2025-01-01T00:00:00Z"));
filter.setLastActivityTo(Instant.parse("2025-03-31T23:59:59Z"));

OrganizationSortInput sort = OrganizationSortInput.builder()
        .field(OrganizationSortField.LAST_ACTIVITY)
        .direction(direction)
        .build();
```

The example demonstrates Java binding and builder usage only. The valid value of `direction` depends on the shared `SortDirection` type, and the service layer remains responsible for translating these values into a data query.

## Design Characteristics

### Boundary-Focused Types

Both classes are deliberately passive. Lombok generates accessors and standard object methods, while query behavior remains in API services and data-access components. This separation keeps GraphQL binding independent from persistence implementation details.

### Typed Sorting

Using `OrganizationSortField` instead of a string limits the sortable surface to fields explicitly supported by the API. At the current implementation state, `LAST_ACTIVITY` is the only declared field.

### Partial Filter Composition

Nullable fields allow clients to compose only the restrictions they need. Consumers should distinguish between `null` and explicit values such as `false` for `hasActiveContract`.

### Layered Validation

The status pattern is enforced declaratively at the DTO boundary. Other constraints are not declared here, so maintainers should avoid assuming that constructing a DTO guarantees a semantically complete query.

## Source References

- [`OrganizationFilterInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/organization/OrganizationFilterInput.java)
- [`OrganizationSortInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/organization/OrganizationSortInput.java)

## Maintenance Considerations

When extending this module:

1. Add new filter fields only when the GraphQL schema, service translation, and data-access behavior support them.
2. Add sortable fields to `OrganizationSortField` deliberately, then update query translation and tests together.
3. Preserve the `ACTIVE` and `ARCHIVED` status contract unless the schema and all consumers are updated in the same change.
4. Define cross-field validation explicitly if employee bounds or activity ranges require ordering checks.
5. Keep DTOs free of repository calls and business workflows so they remain suitable for API binding and serialization.
