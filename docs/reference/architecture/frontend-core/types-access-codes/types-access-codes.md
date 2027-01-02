# Types Access Codes

The Types Access Codes module defines the TypeScript contracts used to represent invitation cohorts, access codes, cohort membership, and access-code validation and consumption results. It is a data-contract module: it describes the shape of data exchanged by frontend features and access-code utilities, but it does not implement persistence, validation, code generation, or HTTP requests.

The module is implemented in [`openframe-frontend-core/src/types/access-code-cohorts.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/access-code-cohorts.ts).

## Purpose And Scope

Types Access Codes provides a shared vocabulary for an access-controlled onboarding flow:

- An **access-code cohort** groups people around a launch date and optional capacity.
- An **access code** connects a cohort to a waitlist entry and records lifecycle timestamps.
- A **cohort membership** records the invitation state of a person in a cohort.
- **Validation contracts** describe checking an email and code before registration.
- **Consumption contracts** describe using a code and reporting the resulting cohort.
- **Statistics contracts** extend cohort details with member and code counts.

The module deliberately keeps transport-facing fields close to the API naming convention, including identifiers and timestamp fields such as `cohort_id`, `waitlist_entry_id`, `created_at`, and `launch_date`.

## Architecture Overview

Types Access Codes sits at the boundary between frontend features and the services that manage waitlist invitations. It is consumed as a set of compile-time contracts rather than as a runtime service.

```mermaid
flowchart LR
    Feature["Frontend Feature"] --> Contracts["Types Access Codes"]
    Contracts --> Cohorts["Cohort Contracts"]
    Contracts --> Codes["Access Code Contracts"]
    Contracts --> Results["Validation And Consumption Results"]
    Cohorts --> API["Access-Code API Or Service"]
    Codes --> API
    Results --> API
```

## Contract Inventory

The module contains nine interfaces grouped into four related contract families.

| Contract | Role | Main Relationships |
| --- | --- | --- |
| `AccessCodeCohort` | Full cohort record | Base shape for `CohortWithStats` |
| `CreateAccessCodeCohort` | Cohort creation input | Selects writable cohort fields |
| `UpdateAccessCodeCohort` | Cohort update input | Makes all editable cohort fields optional |
| `AccessCode` | Issued code record | References a cohort and waitlist entry |
| `CohortMembership` | Person-to-cohort lifecycle record | References a cohort, waitlist entry, and access code |
| `AccessCodeValidation` | Validation request | Carries an email and code |
| `AccessCodeValidationResponse` | Validation result | Reports validity and optional cohort context |
| `AccessCodeConsumptionResponse` | Consumption result | Reports whether use succeeded and was consumed |
| `CohortWithStats` | Enriched cohort record | Adds member and code counters |

## Cohort Contracts

### AccessCodeCohort

`AccessCodeCohort` represents the persisted or returned definition of a cohort:

- `id` uniquely identifies the cohort.
- `name` gives the cohort a human-readable label.
- `description` optionally explains the cohort.
- `launch_date` identifies the planned launch date as a string.
- `capacity` optionally limits the cohort size.
- `created_at` and `updated_at` record the cohort timestamps.

The interface does not constrain the timestamp or date strings to a specific format. The producing API and consuming feature must therefore agree on the serialization format.

### CreateAccessCodeCohort

`CreateAccessCodeCohort` contains the fields needed to create a cohort. It excludes server-managed fields such as `id`, `created_at`, and `updated_at`. The description and capacity remain optional, while `name` and `launch_date` are required.

### UpdateAccessCodeCohort

`UpdateAccessCodeCohort` is a partial update contract. Every editable cohort field is optional, allowing callers to send only the values that changed. The interface does not include the cohort identifier; the identifier must be supplied by the surrounding route, request wrapper, or operation context.

```typescript
export interface AccessCodeCohort {
  id: string;
  name: string;
  description?: string;
  launch_date: string;
  capacity?: number;
  created_at: string;
  updated_at: string;
}

export interface CreateAccessCodeCohort {
  name: string;
  description?: string;
  launch_date: string;
  capacity?: number;
}

export interface UpdateAccessCodeCohort {
  name?: string;
  description?: string;
  launch_date?: string;
  capacity?: number;
}
```

## Access Code And Membership Contracts

### AccessCode

`AccessCode` represents an issued invitation code. It links three concepts:

```mermaid
flowchart TD
    Cohort["AccessCodeCohort"] --> Code["AccessCode"]
    Waitlist["Waitlist Entry"] --> Code
    Code --> Membership["CohortMembership"]
    Waitlist --> Membership
    Cohort --> Membership
```

Its fields have the following responsibilities:

- `id` identifies the issued code record.
- `cohort_id` identifies the target cohort.
- `waitlist_entry_id` identifies the waitlist entry receiving the code.
- `code` contains the invitation value presented for validation or consumption.
- `used_at` is nullable and optional, allowing an unused code to omit the field or use `null`.
- `expires_at` is optional, so expiration may be absent for codes without an explicit expiry.
- `created_at` records when the code was issued.

The type does not expose an explicit `active`, `expired`, or `revoked` flag. Consumers must derive availability from the supplied timestamps and the result of the relevant operation.

### CohortMembership

`CohortMembership` links an individual waitlist entry to a cohort through an access code. Its `status` is a string-literal union with three allowed states:

| Status | Meaning |
| --- | --- |
| `pending` | The membership exists but has not yet reached the invitation stage. |
| `invited` | An invitation has been issued to the waitlist entry. |
| `registered` | The invitee has completed registration. |

The type does not define transition functions or enforce transition order. State changes are controlled by the service or feature that updates the membership.

## Validation And Consumption Contracts

### AccessCodeValidation

`AccessCodeValidation` is the request shape for checking a submitted access code. Both `email` and `code` are required strings. The contract allows the caller to associate a code with an email before any registration or consumption action occurs.

### AccessCodeValidationResponse

`AccessCodeValidationResponse` reports whether submitted credentials are valid:

- `valid` is the required boolean decision.
- `message` optionally provides user-facing or diagnostic context.
- `cohort_name` optionally identifies the cohort associated with the code.

The response does not return the complete cohort, code, or membership record. It is intentionally a compact validation result.

### AccessCodeConsumptionResponse

`AccessCodeConsumptionResponse` reports the outcome of attempting to consume a code:

- `success` indicates whether the operation completed successfully.
- `consumed` indicates whether the code was consumed.
- `message` optionally explains the result.
- `cohort_name` optionally identifies the associated cohort.

Keeping `success` and `consumed` separate allows a caller to distinguish a completed request from a state in which the code was actually consumed. The exact interpretation of combinations such as `success: true` with `consumed: false` belongs to the consuming service contract.

```typescript
export interface AccessCodeValidation {
  email: string;
  code: string;
}

export interface AccessCodeValidationResponse {
  valid: boolean;
  message?: string;
  cohort_name?: string;
}

export interface AccessCodeConsumptionResponse {
  success: boolean;
  consumed: boolean;
  message?: string;
  cohort_name?: string;
}
```

## Statistics Contract

`CohortWithStats` extends `AccessCodeCohort` without redefining its fields. It adds three required counters:

- `member_count` counts members associated with the cohort.
- `codes_generated` counts codes generated for the cohort.
- `codes_used` counts codes that have been used.

```typescript
export interface CohortWithStats extends AccessCodeCohort {
  member_count: number;
  codes_generated: number;
  codes_used: number;
}
```

Because the counters are numbers rather than optional values, a producer should return zero when a count is empty rather than omit the field.

## Component Relationships

The following diagram shows the type-level relationships. Arrows labeled `extends` represent TypeScript inheritance; references represent identifier fields rather than object nesting.

```mermaid
classDiagram
    class AccessCodeCohort {
        +string id
        +string name
        +string launch_date
        +number capacity
        +string created_at
        +string updated_at
    }
    class CreateAccessCodeCohort {
        +string name
        +string launch_date
        +number capacity
    }
    class UpdateAccessCodeCohort {
        +string name
        +string launch_date
        +number capacity
    }
    class AccessCode {
        +string id
        +string cohort_id
        +string waitlist_entry_id
        +string code
        +string used_at
        +string expires_at
        +string created_at
    }
    class CohortMembership {
        +string id
        +string cohort_id
        +string waitlist_entry_id
        +string access_code_id
        +string status
        +string created_at
    }
    class AccessCodeValidation {
        +string email
        +string code
    }
    class AccessCodeValidationResponse {
        +boolean valid
        +string message
        +string cohort_name
    }
    class AccessCodeConsumptionResponse {
        +boolean success
        +boolean consumed
        +string message
        +string cohort_name
    }
    class CohortWithStats {
        +number member_count
        +number codes_generated
        +number codes_used
    }
    CohortWithStats --|> AccessCodeCohort : extends
    AccessCode --> AccessCodeCohort : cohort_id
    CohortMembership --> AccessCodeCohort : cohort_id
    CohortMembership --> AccessCode : access_code_id
    AccessCode --> CohortMembership : waitlist_entry_id
```

## Typical Access-Code Flow

Types Access Codes supports a flow in which a client submits an email and code, receives a validation result, and then attempts consumption. The interfaces describe the messages at each boundary; they do not perform any step.

```mermaid
sequenceDiagram
    participant Visitor as Visitor
    participant Feature as Frontend Feature
    participant Service as Access-Code Service
    participant Store as Cohort And Code Store
    Visitor->>Feature: Submit email and code
    Feature->>Service: AccessCodeValidation
    Service->>Store: Find matching code and cohort
    Store-->>Service: Code and cohort records
    Service-->>Feature: AccessCodeValidationResponse
    Feature->>Service: Request code consumption
    Service->>Store: Mark code used and update membership
    Store-->>Service: Operation result
    Service-->>Feature: AccessCodeConsumptionResponse
    Feature-->>Visitor: Show access or failure message
```

## Data Flow And Lifecycle

The relationships among the contracts can be summarized as follows:

1. A cohort is created from `CreateAccessCodeCohort` and later represented by `AccessCodeCohort`.
2. A service issues an `AccessCode` for a cohort and a waitlist entry.
3. The waitlist entry progresses through a `CohortMembership` status.
4. A frontend submits `AccessCodeValidation` to check the code.
5. The service returns `AccessCodeValidationResponse` with a validity decision and optional cohort name.
6. A successful follow-up operation returns `AccessCodeConsumptionResponse` and may update `used_at` and membership status.
7. Administrative or reporting views can use `CohortWithStats` for aggregate counts.

```mermaid
stateDiagram-v2
    [*] --> Pending
    Pending --> Invited: Code issued
    Invited --> Registered: Code consumed
    Invited --> Pending: Invitation deferred
    Registered --> [*]
```

The state diagram reflects the `CohortMembership.status` values. It is a conceptual lifecycle view, not an implementation of state transitions.

## Optionality And Nullability

The interfaces distinguish between required fields, omitted optional fields, and nullable values:

- `description` and `capacity` are optional on cohort records and inputs.
- All fields in `UpdateAccessCodeCohort` are optional because updates may be partial.
- `used_at` is optional and explicitly nullable, covering both an omitted value and a returned `null`.
- `expires_at` is optional, so not every code is required to have an expiration.
- `message` and `cohort_name` are optional on operation responses.
- Identifiers, code values, status, and primary response booleans are required.

Consumers should avoid treating an omitted optional field as equivalent to a meaningful empty string unless the surrounding API contract defines that behavior.

## Integration Guidance

### For Cohort Creation

Use `CreateAccessCodeCohort` for form or request data. Do not ask the client to supply server-managed fields such as the cohort identifier or timestamps.

### For Cohort Editing

Use `UpdateAccessCodeCohort` to represent changed fields. The operation context must provide the target cohort identifier because it is not part of the interface.

### For Code Validation

Construct `AccessCodeValidation` from the submitted email and code. Use `valid` as the primary decision and treat `message` and `cohort_name` as optional display or flow context.

### For Code Consumption

Use both `success` and `consumed` when deciding how to update the user interface. A caller should not assume that a successful transport-level response means the code was consumed unless `consumed` also confirms it.

### For Reporting

Use `CohortWithStats` when a view requires cohort metadata and aggregate code or membership counts in one value. The module does not define whether counts are calculated live, cached, or returned from a reporting endpoint.

## Boundaries And Non-Responsibilities

Types Access Codes does not provide:

- Access-code generation or randomization.
- Email normalization or code normalization.
- Date parsing, timezone conversion, or expiration calculations.
- Persistence or database access.
- HTTP, GraphQL, or other transport clients.
- Authorization rules for creating cohorts or consuming codes.
- Runtime validation of TypeScript values.
- Enforcement of membership state transitions.

Those concerns must be implemented by the feature, service, or API layer that imports these contracts.

## Source Reference

The authoritative implementation is [`access-code-cohorts.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/access-code-cohorts.ts).