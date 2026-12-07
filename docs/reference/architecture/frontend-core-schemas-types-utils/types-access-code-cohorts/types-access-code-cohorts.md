# Types Access Code Cohorts

The Types Access Code Cohorts module defines the TypeScript contracts used to manage invitation cohorts, access codes, waitlist relationships, membership progress, and cohort-level statistics. It is a data-contract module rather than a runtime service: it contains interfaces only and does not issue codes, validate requests, persist records, or enforce capacity.

The module is part of the frontend schemas, types, and utilities area of OpenFrame OSS. Its contracts allow frontend clients and backend-facing API code to agree on the shape of cohort-management resources and access-code flows without duplicating model definitions.

## Source File

The implementation is maintained in [`openframe-frontend-core/src/types/access-code-cohorts.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/access-code-cohorts.ts).

## Module Responsibilities

Types Access Code Cohorts provides contracts for five related concerns:

- **Cohort lifecycle:** defining, creating, updating, and presenting an access-code cohort.
- **Code issuance:** representing a code associated with a cohort and a waitlist entry.
- **Membership progression:** describing whether a waitlist member is pending, invited, or registered.
- **Code validation:** describing the input and result of checking an email and code pair.
- **Code consumption and reporting:** describing one-time consumption results and aggregate cohort statistics.

The module deliberately leaves the following responsibilities to consuming services and clients:

- generating unique codes;
- deciding whether a code is expired or already used;
- checking capacity;
- changing membership status;
- persisting cohort, code, or membership records; and
- translating failures into transport-specific errors.

## Contract Inventory

| Contract | Purpose | Primary Direction |
| --- | --- | --- |
| `AccessCodeCohort` | Complete persisted or returned cohort record | API response |
| `CreateAccessCodeCohort` | Fields required or accepted when creating a cohort | API request |
| `UpdateAccessCodeCohort` | Partial fields accepted when updating a cohort | API request |
| `AccessCode` | Issued code and its cohort and waitlist associations | API response |
| `CohortMembership` | Membership lifecycle record | API response |
| `AccessCodeValidation` | Email and code submitted for validation | API request |
| `AccessCodeValidationResponse` | Result of validating a code | API response |
| `AccessCodeConsumptionResponse` | Result of consuming a code | API response |
| `CohortWithStats` | Cohort enriched with operational counters | API response |

## Architecture Overview

The module is a shared contract boundary between user-facing flows and the systems that manage cohorts, codes, waitlist entries, and registrations. The interfaces are structurally independent, but their identifiers form the relationships shown below.

```mermaid
flowchart LR
    Client["Frontend Client"] --> Contracts["Types Access Code Cohorts"]
    Contracts --> Cohort["Access Code Cohort"]
    Contracts --> Code["Access Code"]
    Contracts --> Membership["Cohort Membership"]
    Contracts --> Validation["Validation And Consumption Results"]
    Cohort -->|"id"| Code
    Cohort -->|"id"| Membership
    Code -->|"access_code_id"| Membership
    Waitlist["Waitlist Entry"] -->|"waitlist_entry_id"| Code
    Waitlist -->|"waitlist_entry_id"| Membership
```

The diagram represents TypeScript relationships by identifier, not object nesting. None of the interfaces embeds another interface directly.

## Cohort Contracts

### AccessCodeCohort

`AccessCodeCohort` represents the complete cohort resource returned by an API or stored by a client.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable cohort identifier. |
| `name` | `string` | Human-readable cohort name. |
| `description` | `string` or omitted | Optional explanatory text. |
| `launch_date` | `string` | Launch date or timestamp in the format chosen by the API contract. |
| `capacity` | `number` or omitted | Optional maximum cohort capacity. |
| `created_at` | `string` | Creation date or timestamp. |
| `updated_at` | `string` | Last modification date or timestamp. |

The interface does not constrain date strings to ISO 8601, nor does it define whether `capacity` counts invited, registered, or all members. Those semantics must be established by the service that supplies the data.

### CreateAccessCodeCohort

`CreateAccessCodeCohort` is the creation payload. It contains the same business fields as a cohort except for server-managed identity and audit fields:

- `name` and `launch_date` are required.
- `description` is optional.
- `capacity` is optional.
- `id`, `created_at`, and `updated_at` are intentionally absent because they are normally assigned by the service.

### UpdateAccessCodeCohort

`UpdateAccessCodeCohort` is a partial update payload. Every field is optional, so a caller can submit only the values that need to change:

- `name`
- `description`
- `launch_date`
- `capacity`

The type does not require at least one field at compile time. Consumers that expose an update operation should reject an empty object if their API requires a meaningful change.

## Access-Code Contracts

### AccessCode

`AccessCode` represents an issued access code and its lifecycle metadata.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable access-code identifier. |
| `cohort_id` | `string` | Identifier of the associated cohort. |
| `waitlist_entry_id` | `string` | Identifier of the waitlist entry to which the code belongs. |
| `code` | `string` | User-facing access-code value. |
| `used_at` | `string`, `null`, or omitted | Time at which the code was consumed, when applicable. |
| `expires_at` | `string` or omitted | Optional expiration date or timestamp. |
| `created_at` | `string` | Creation date or timestamp. |

The optional and nullable `used_at` field permits both an omitted value and an explicit `null` for an unused code. Consumers should normalize those representations before presenting status or calculating unused-code counts.

### CohortMembership

`CohortMembership` links a waitlist entry and an access code to a cohort. Its `status` is a closed union with three supported states:

- `pending`: the membership has not reached the invitation stage.
- `invited`: an access code or invitation has been issued, but registration is not complete.
- `registered`: the member has completed registration.

The type does not include a transition timestamp or a separate consumed state. Code consumption and membership registration are represented by separate contracts and should not be assumed to be identical events.

## Validation And Consumption Contracts

### AccessCodeValidation

`AccessCodeValidation` is the input for a validation operation:

```typescript
interface AccessCodeValidation {
  email: string;
  code: string;
}
```

Both fields are required, but the interface does not impose email-format, code-format, normalization, or case-sensitivity rules. Those rules belong to the validation implementation.

### AccessCodeValidationResponse

`AccessCodeValidationResponse` reports whether the submitted credentials are valid.

| Field | Type | Meaning |
| --- | --- | --- |
| `valid` | `boolean` | Whether the email and code passed validation. |
| `message` | `string` or omitted | Optional human-readable result or error detail. |
| `cohort_name` | `string` or omitted | Optional cohort name associated with a valid code. |

The response intentionally does not expose the access-code identifier, waitlist entry identifier, expiration timestamp, or membership record.

### AccessCodeConsumptionResponse

`AccessCodeConsumptionResponse` reports the outcome of attempting to consume a code.

| Field | Type | Meaning |
| --- | --- | --- |
| `success` | `boolean` | Whether the consumption operation completed successfully. |
| `consumed` | `boolean` | Whether the code was actually consumed by this operation. |
| `message` | `string` or omitted | Optional human-readable result or error detail. |
| `cohort_name` | `string` or omitted | Optional cohort name associated with the code. |

`success` and `consumed` are separate flags. For example, an idempotent service may complete successfully while reporting that no new consumption occurred. The module does not define the exact truth table, so consumers should follow the service's documented semantics rather than infer them solely from the field names.

## Reporting Contract

### CohortWithStats

`CohortWithStats` extends `AccessCodeCohort` with aggregate counters:

| Field | Type | Meaning |
| --- | --- | --- |
| `member_count` | `number` | Number of members counted for the cohort. |
| `codes_generated` | `number` | Number of access codes generated for the cohort. |
| `codes_used` | `number` | Number of access codes counted as used. |

Because the counters are plain numbers, the interface does not define whether they are calculated transactionally, cached, or filtered by status. A reporting endpoint should document the consistency and inclusion rules it applies.

## Identifier Relationships

The contracts form a relational model through string identifiers:

```mermaid
flowchart TD
    Cohort["Access Code Cohort"] -->|"cohort_id"| AccessCode["Access Code"]
    Cohort -->|"cohort_id"| Membership["Cohort Membership"]
    Waitlist["Waitlist Entry"] -->|"waitlist_entry_id"| AccessCode
    Waitlist -->|"waitlist_entry_id"| Membership
    AccessCode -->|"access_code_id"| Membership
    Cohort -->|"enriched counters"| CohortStats["Cohort With Stats"]
```

A consuming application should treat these identifiers as references and fetch or join the related resources through its API layer. The TypeScript definitions do not guarantee that related records exist, are returned together, or are authorized for the same caller.

## Typical Operational Flows

### Create And Issue Flow

```mermaid
sequenceDiagram
    participant Admin as "Cohort Administrator"
    participant Client as "Frontend Client"
    participant Service as "Cohort Service"
    participant Store as "Cohort And Waitlist Store"
    Admin->>Client: Enter cohort details
    Client->>Service: Submit CreateAccessCodeCohort
    Service->>Store: Create cohort and audit fields
    Store-->>Service: Return AccessCodeCohort
    Service-->>Client: Return AccessCodeCohort
    Service->>Store: Generate AccessCode for eligible waitlist entry
    Store-->>Service: Persist code association
```

The interfaces describe the payload and returned records in this flow. They do not prescribe whether cohort creation and code generation occur in one transaction or in separate operations.

### Validate And Consume Flow

```mermaid
sequenceDiagram
    participant Member as "Potential Member"
    participant Client as "Frontend Client"
    participant Service as "Access Code Service"
    Member->>Client: Enter email and access code
    Client->>Service: Submit AccessCodeValidation
    Service-->>Client: Return AccessCodeValidationResponse
    Client->>Service: Request code consumption
    Service-->>Client: Return AccessCodeConsumptionResponse
    Service->>Service: Update code and membership state
```

Validation and consumption are modeled as distinct results. A client should not mark a member as registered solely because validation returned `valid: true`; registration and membership-state updates are service-level decisions.

### Statistics Flow

```mermaid
flowchart LR
    CohortQuery["Request Cohort Statistics"] --> Service["Cohort Service"]
    Service --> CohortRecord["Access Code Cohort"]
    Service --> MemberCount["Count Memberships"]
    Service --> GeneratedCount["Count Generated Codes"]
    Service --> UsedCount["Count Used Codes"]
    CohortRecord --> Aggregate["Cohort With Stats"]
    MemberCount --> Aggregate
    GeneratedCount --> Aggregate
    UsedCount --> Aggregate
    Aggregate --> Client["Frontend Client"]
```

## Type Design Considerations

### Optional Versus Nullable Fields

The module uses two distinct absence conventions:

- Optional properties, such as `description`, `capacity`, `expires_at`, and `message`, may be omitted from an object.
- `used_at` may be omitted or explicitly set to `null` in addition to containing a string.

Serialization, form-state, and cache code should preserve or normalize these distinctions deliberately. In particular, a UI should not display the string value of `null` when rendering an unused code.

### Date Representation

All dates and timestamps are represented as `string`. The module does not provide parsing helpers or a date standard. API clients should use the server's documented representation and should avoid assuming that every string is safe to pass directly to a locale formatter.

### Capacity Semantics

`capacity` is optional on cohort resources and write payloads. Its absence means the contract has no capacity value; it does not define whether the cohort is unlimited, pending configuration, or governed by another policy. Capacity enforcement belongs to the service layer.

### State Semantics

`CohortMembership.status` is the only explicit state union in the module. `AccessCode` uses the presence of `used_at` to expose usage, while validation and consumption use booleans. These representations should be treated as separate state models rather than combined into an implicit universal state machine.

## Consumer Guidance

When integrating these contracts:

1. Use `CreateAccessCodeCohort` for create forms and request payloads.
2. Use `UpdateAccessCodeCohort` for partial edits, while validating that the update is not empty when required by the endpoint.
3. Render `AccessCodeCohort` for base cohort details and `CohortWithStats` for dashboards or administrative summaries.
4. Keep `AccessCodeValidation` input separate from `AccessCodeValidationResponse` output.
5. Interpret `AccessCodeConsumptionResponse.success` and `.consumed` independently.
6. Use the literal membership values `pending`, `invited`, and `registered` rather than introducing client-only spellings.
7. Treat identifiers as opaque strings and avoid deriving meaning from their format.
8. Handle omitted optional fields and nullable `used_at` defensively.

## Scope And Limitations

Types Access Code Cohorts is intentionally narrow. It standardizes the shapes exchanged by access-code and cohort features, but it does not define endpoints, HTTP methods, authentication requirements, persistence schemas, error classes, authorization rules, or event messages. Those concerns should remain in the service and API modules that consume these interfaces.

The module also does not guarantee runtime validation. TypeScript interfaces are erased at runtime, so external responses and user input must be validated by the relevant API client or service boundary before they are trusted as these shapes.

## Summary

Types Access Code Cohorts provides a compact, shared vocabulary for cohort administration and invitation-based registration. Its nine interfaces cover cohort resources and mutations, access-code associations, membership progress, validation and consumption outcomes, and aggregate reporting. The design keeps relationships explicit through identifiers and leaves policy and state transitions to the systems that implement the corresponding operations.
