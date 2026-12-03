# Organization Repository

The Organization Repository module provides the MongoDB persistence boundary for organization records in OpenFrame. It combines filtered organization lookup, cursor-based pagination, result counting, sort-field validation, and organization aggregate publication metadata.

The module is part of the `openframe-data-mongo-sync` library and is implemented with Spring Data MongoDB. Its query implementation keeps filtering in MongoDB, which avoids loading an unbounded organization set into application memory before applying business-facing filters.

## Responsibilities

The Organization Repository module is responsible for:

- Building a reusable MongoDB query from an `OrganizationQueryFilter` and free-text search input.
- Applying default active-status behavior when no explicit status is supplied.
- Filtering by category, employee count, contract state, last activity, and excluded organization identifiers.
- Reading organizations with either ordinary filtered queries or keyset pagination.
- Counting the unpaginated base query for pagination metadata.
- Validating supported sort fields and exposing the default sort field.
- Translating an `Organization` aggregate into an organization event for downstream projections.
- Defining the persisted ticket-side view used by the organization-on-tickets projection.

## Architecture Overview

The module has two cooperating areas:

1. **Query access** — `CustomOrganizationRepository` defines the persistence contract, while `CustomOrganizationRepositoryImpl` builds and executes MongoDB queries through `MongoTemplate`.
2. **Aggregate publication** — `OrganizationAggregateSpec` converts an organization into an `OrganizationEvent` and registers the organization-on-tickets projection. `TicketOrganizationView` describes the ticket document fields reconciled by that projection.

```mermaid
flowchart LR
    Caller["Service or API caller"] --> Contract["CustomOrganizationRepository"]
    Contract --> Impl["CustomOrganizationRepositoryImpl"]
    Impl --> Query["MongoDB Query"]
    Query --> Mongo["Organization documents"]
    Aggregate["Organization aggregate"] --> Spec["OrganizationAggregateSpec"]
    Spec --> Event["OrganizationEvent"]
    Spec --> Projection["OrganizationOnTicketsProjection"]
    Projection --> TicketView["TicketOrganizationView"]
    TicketView --> TicketDocs["Ticket documents"]
```

## Query Access

### Repository Contract

`CustomOrganizationRepository` exposes a deliberately small contract for organization retrieval:

- `buildOrganizationQuery` creates the base filter and search query without executing it.
- `findOrganizationsWithFilters` executes a regular filtered lookup.
- `findOrganizationsWithCursor` applies keyset pagination and sorting to an existing query.
- `countOrganizations` counts records matching the supplied base query.
- `isSortableField` rejects unsupported client sort fields.
- `getDefaultSortField` supplies `_id` as the stable default.

Keeping query construction separate from execution allows callers to reuse the same base query for both page retrieval and total-count calculation. The count operation must receive the query before cursor criteria and limits are added.

### Filter Construction

`CustomOrganizationRepositoryImpl.buildOrganizationQuery` combines all applicable criteria with a single logical `$and`. The implementation uses quoted regular expressions for user-provided category and search values, preventing regular-expression metacharacters from changing the intended match pattern.

| Filter or input | MongoDB behavior |
|---|---|
| Explicit status | Matches the requested `status` value. |
| Missing status | Defaults to `ACTIVE` or a document where `status` does not exist. |
| Category | Case-insensitive exact match. |
| Minimum employees | `numberOfEmployees` must be greater than or equal to the bound. |
| Maximum employees | `numberOfEmployees` must be less than or equal to the bound. |
| Active contract | Start date is present and no later than today, and end date is present and no earlier than today. |
| Inactive or absent contract | Allows missing dates, a future start date, or a past end date. |
| Last activity lower bound | `updatedAt` is greater than or equal to `lastActivityFrom`. |
| Last activity upper bound | `updatedAt` is less than or equal to `lastActivityTo`. |
| Excluded organizations | `organizationId` is not in the excluded identifier set. |
| Search text | Case-insensitive partial match against `name`, `organizationId`, or `category`. |

If the filter object itself is `null`, the implementation still applies the default active-status criterion. An empty or whitespace-only search value contributes no search criterion.

### Filter and Search Flow

```mermaid
flowchart TD
    Start["Receive filter and search"] --> Base["Create empty MongoDB query"]
    Base --> Status["Add status criterion"]
    Status --> Optional["Add category, employee, contract, activity, and exclusion criteria"]
    Optional --> SearchCheck{{"Search text present?"}}
    SearchCheck -->|"Yes"| Search["Match name, organizationId, or category"]
    SearchCheck -->|"No"| Combine["Combine criteria with logical AND"]
    Search --> Combine
    Combine --> Query["Return base query"]
```

### Regular Retrieval

`findOrganizationsWithFilters` builds the base query and passes it to `MongoTemplate.find` for `Organization` documents. It logs the generated query at debug level, which helps diagnose filter behavior without changing the repository contract.

## Cursor Pagination

`findOrganizationsWithCursor` implements keyset pagination rather than offset pagination. It accepts an existing base query, an optional cursor, a page limit, a sort field, and a sort direction.

The supported sort fields are:

- `_id`
- `name`
- `organizationId`
- `createdAt`
- `updatedAt`

The default sort field is `_id`. Any caller-facing sort validation should use `isSortableField` before passing a field to the query implementation.

### Ordering and Tie-Breaking

For `_id`, the query sorts directly by the MongoDB identifier. For every other supported field, the query sorts first by the requested field and then by `_id` in the same direction. The identifier tie-breaker makes the ordering deterministic when multiple organizations share the same primary sort value.

Ascending and descending behavior is selected by comparing the direction with `DESC`; every other value is treated as ascending. When a cursor is present, the implementation adds a “past the cursor” condition before applying the result limit.

```mermaid
flowchart TD
    Input["Existing base query"] --> CursorCheck{{"Cursor present?"}}
    CursorCheck -->|"No"| Limit["Apply page limit"]
    CursorCheck -->|"Yes"| Parse["Parse cursor and resolve sort value"]
    Parse --> Direction{{"Ascending?"}}
    Direction -->|"Yes"| AfterAsc["Select values greater than cursor"]
    Direction -->|"No"| AfterDesc["Select values less than cursor"]
    AfterAsc --> Tie["Use _id as tie-breaker"]
    AfterDesc --> Tie
    Tie --> Limit
    Limit --> Sort["Sort by requested field and _id"]
    Sort --> Results["Read organization page"]
```

For a value-based sort, the keyset condition is logically equivalent to:

- ascending: a greater sort value, or the same sort value with a greater `_id`;
- descending: a lesser sort value, or the same sort value with a lesser `_id`.

For `_id` sorting, only the identifier comparison is needed. The implementation adds the compound condition under an explicit `$or` key so it can coexist with the base query’s keyless `$and` criterion.

### Cursor Compatibility and Errors

A cursor containing only a row identifier is still accepted when sorting by a value field. In that case, `resolveCursor` loads the anchor organization, derives the anchor’s sort value, and converts the legacy cursor into the compound form required for keyset pagination.

A cursor that cannot be parsed, or whose identifier does not resolve to an organization during legacy-cursor conversion, results in `InvalidCursorException`. This prevents the repository from silently returning a page from an ambiguous position.

## Counting and Pagination Metadata

`countOrganizations` delegates to `MongoTemplate.count` and does not apply pagination itself. Callers should use the query returned by `buildOrganizationQuery`, count it, and then pass that same base query to the paginated retrieval path. Applying cursor criteria or a limit before counting would produce a page count rather than the total matching count.

## Aggregate Publication

`OrganizationAggregateSpec` adapts an `Organization` document to the publishing abstraction through `AggregateSpec<Organization, OrganizationEvent>`.

The published aggregate type is `organizations`. Each event contains:

- `organizationId`
- `name`
- `isDefault`, normalized so only `Boolean.TRUE` becomes `true`
- `status`

The specification also returns the `OrganizationOnTicketsProjection` as its projection list. This connects changes to organization aggregates with the ticket-side organization representation.

```mermaid
sequenceDiagram
    participant Store as "Organization store"
    participant Spec as "OrganizationAggregateSpec"
    participant Bus as "Publishing pipeline"
    participant Projection as "OrganizationOnTicketsProjection"
    participant Ticket as "TicketOrganizationView"

    Store->>Spec: Provide Organization aggregate
    Spec->>Spec: Map identity, name, default flag, and status
    Spec->>Bus: Publish organizations event
    Bus->>Projection: Apply organization projection
    Projection->>Ticket: Reconcile ticket organization fields
```

## Ticket Organization View

`TicketOrganizationView` is a small Spring Data projection model for the ticket-side data used by the organization projection. It contains:

- `id`, mapped as the persisted identifier;
- `tenantId`, preserving tenant ownership;
- `organizationId`, identifying the organization;
- `organizationName`, storing the organization name used by the ticket.

The class is a mutable data carrier with no query behavior. Its field names intentionally represent ticket properties because the reconciliation job reads those names from ticket documents.

## Data and Consistency Considerations

- **Database-side filtering:** Filter criteria are assembled before the MongoDB read, reducing application-side filtering and preserving database query semantics.
- **Stable pages:** Compound sorting by the requested field and `_id` prevents duplicate or skipped rows when values tie between pages.
- **Cursor scope:** Cursors are interpreted with the requested sort field. A caller should retain the sort field and direction used to issue a cursor when requesting the next page.
- **Default visibility:** Omitting a status filter selects active organizations and legacy records without a status field.
- **Date boundaries:** Contract and last-activity bounds are inclusive at the comparison operators used by the implementation.
- **Tenant context:** Tenant ownership is represented in the ticket view and is expected to be enforced by the surrounding data-access configuration and calling context; this module’s shown query code does not add a tenant criterion itself.
- **Publication consistency:** Organization events expose a compact aggregate representation, while ticket synchronization uses the projection and ticket view rather than copying the full organization document.

## Component Reference

| Component | Role |
|---|---|
| `CustomOrganizationRepository` | Defines organization query, pagination, count, and sort-validation operations. |
| `CustomOrganizationRepositoryImpl` | Implements MongoDB criteria construction, execution, cursor handling, sorting, and counting. |
| `OrganizationAggregateSpec` | Publishes organization aggregate events and registers the ticket projection. |
| `TicketOrganizationView` | Models the ticket fields read and reconciled by the organization projection. |

## Source Files

- [`CustomOrganizationRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/organization/CustomOrganizationRepository.java)
- [`CustomOrganizationRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/organization/CustomOrganizationRepositoryImpl.java)
- [`OrganizationAggregateSpec.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/organization/publishing/OrganizationAggregateSpec.java)
- [`TicketOrganizationView.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/organization/publishing/TicketOrganizationView.java)

## Related Module Context

The Organization Repository module is a child of the synchronous MongoDB data layer. Shared MongoDB configuration, tenant isolation, repository support, and retry behavior belong to that parent data layer and are not duplicated here. The module’s public contract is consumed by higher-level service and API components through the library’s published artifacts.
