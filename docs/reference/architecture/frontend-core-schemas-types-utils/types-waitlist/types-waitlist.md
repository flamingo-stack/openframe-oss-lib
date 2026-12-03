# Types Waitlist

The Types Waitlist module defines the TypeScript contracts for waitlist signups, persisted waitlist rows, and responses returned by waitlist operations. It is a type-only boundary in the frontend core library: it describes data shape and relationships but does not perform validation, persistence, enrichment, synchronization, or network requests.

The module is implemented in [`openframe-frontend-core/src/types/waitlist.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/waitlist.ts) and is distributed as part of the `@flamingo-stack/openframe-frontend-core` package.

## Purpose and Scope

Types Waitlist separates three related concerns:

- `CreateWaitlistEntry` describes the payload submitted by a signup form.
- `WaitlistEntry` describes a stored or retrieved waitlist record, including server-generated identifiers, timestamps, integrations, and joined data.
- `WaitlistResponse` wraps an operation result with a success flag and either waitlist data or an error message.

All person-oriented fields extend `ContactFields`, the shared contact contract imported from `utils/contact-fields`. The imported definition is `Partial<Record<ContactField, string | null>>`, so contact fields are optional and may explicitly contain `null`.

## Architecture Overview

Types Waitlist sits at the boundary between frontend forms, API-facing data access, and enriched waitlist views. The type definitions do not establish an endpoint or persistence technology; those behaviors belong to consuming application and service modules.

```mermaid
flowchart LR
    Signup["Signup Form"] --> Create["CreateWaitlistEntry"]
    Create --> Service["Waitlist Service"]
    Service --> Store["Waitlist Store"]
    Store --> Entry["WaitlistEntry"]
    Entry --> Response["WaitlistResponse"]
    Entry --> Enrichment["Platform, HubSpot, and Cohort Data"]
```

## Type Relationships

The three exported interfaces form a request-to-response model rather than an inheritance hierarchy. `WaitlistEntry` and `CreateWaitlistEntry` share the user-provided contact and signup fields, while `WaitlistResponse` carries a completed entry when an operation succeeds.

```mermaid
classDiagram
    class ContactFields {
        <<type alias>>
        optional contact field values
    }
    class CreateWaitlistEntry {
        email: string
        user_id: string | null
        platform_id: string
        referral_source: string
        help_category: string
        message: string
        tracking fields
        rdt_cid: string
    }
    class WaitlistEntry {
        id: string
        email: string
        platform_id: string
        created_at: string
        updated_at: string
        integration metadata
        platform relationship
        cohort relationship
    }
    class WaitlistResponse {
        success: boolean
        data: WaitlistEntry
        error: string
    }
    ContactFields <|-- CreateWaitlistEntry
    ContactFields <|-- WaitlistEntry
    WaitlistResponse --> WaitlistEntry : data
```

## `CreateWaitlistEntry`

`CreateWaitlistEntry` is the input contract for a new waitlist signup. It contains fields supplied by the form, client context, and attribution tracking.

### Required Fields

- `email: string` — email address associated with the signup.
- `platform_id: string` — identifier of the platform for which the person is joining the waitlist.

The interface also inherits optional contact fields from `ContactFields`.

### Optional Signup Fields

- `user_id?: string | null` — an existing user association, when one is known.
- `referral_source?: string` — source or explanation for how the person found the waitlist.
- `help_category?: string` — category of help or interest selected by the person.
- `message?: string` — free-form context supplied with the signup.
- `rdt_cid?: string` — attribution identifier captured from the signup context.

### Optional Tracking Fields

The request can carry acquisition and request-context metadata:

- `ip_address?: string`
- `user_agent?: string`
- `referrer_url?: string`
- `utm_source?: string`
- `utm_medium?: string`
- `utm_campaign?: string`
- `utm_content?: string`
- `utm_term?: string`

These properties are optional because the browser, embedding surface, privacy controls, or acquisition channel may not provide them.

## `WaitlistEntry`

`WaitlistEntry` represents a waitlist row after creation or retrieval. It includes the signup fields plus server-managed identity, timestamps, integration state, and related records.

### Identity and Lifecycle Fields

- `id: string` — waitlist row identifier.
- `email: string` — signup email address.
- `user_id?: string | null` — optional associated user identifier.
- `platform_id: string` — owning platform identifier.
- `created_at: string` — creation timestamp represented as a string.
- `updated_at: string` — most recent update timestamp represented as a string.

The interface also includes the same signup, tracking, and inherited contact fields described for `CreateWaitlistEntry`, except that `rdt_cid` is not part of the persisted entry contract.

### HubSpot Integration Metadata

The following optional fields describe synchronization with HubSpot. They can be absent or `null` when synchronization has not occurred or no corresponding record exists:

- `hubspot_contact_id?: string | null`
- `hubspot_company_id?: string | null`
- `hubspot_sync_status?: 'success' | 'error' | 'missing' | null`
- `hubspot_contact_url?: string | null`

`hubspot_sync_status` is a closed union. Consumers should handle all three status values and the unset state rather than treating arbitrary strings as valid statuses.

### HubSpot-Enriched Fields

These optional nullable fields are populated server-side from HubSpot data:

- `hubspot_name?: string | null`
- `hubspot_company?: string | null`
- `hubspot_company_logo_url?: string | null`

They should be treated as enrichment, not as the authoritative source for the original signup identity.

### Platform Relationship

`platforms?: { id: string; name: string; display_name: string }` contains platform data populated through a join. It is optional because a response may omit relationship expansion.

### Cohort Membership Relationship

`cohort_memberships?: Array<...>` contains membership records joined to the waitlist entry. Each item includes:

- `id: string`
- `status: string`
- `created_at: string`
- Optional `access_code_cohorts` data with `id`, `name`, `launch_date`, and `status`.
- Optional `access_codes` data with `code` and nullable `used_at`.

Although this property is an array, the source documentation states that business rules limit it to one membership. Consumers should still iterate or check for an empty array rather than assuming an element exists.

### Flattened Cohort Data

`cohort` is an optional enriched projection populated server-side from `cohort_memberships`. It is either `null` or an object containing:

- `cohort_id`
- `cohort_name`
- `cohort_status`
- `cohort_launch_date`
- `access_code`
- `access_code_used: boolean`
- `membership_status`
- `membership_created_at`

This projection is convenient for list and detail views because consumers do not need to traverse the nested membership, cohort, and access-code relationships. Its presence should not be assumed merely because `cohort_memberships` exists.

## `WaitlistResponse`

`WaitlistResponse` is a lightweight result envelope:

- `success: boolean` — indicates whether the operation succeeded.
- `data?: WaitlistEntry` — the resulting waitlist entry when available.
- `error?: string` — an error description when available.

The interface permits both optional properties at the type level. Consumers should branch on `success` and defensively check `data` or `error` rather than assuming that one is always present.

```mermaid
flowchart TD
    Start["Receive WaitlistResponse"] --> Check{{"success is true?"}}
    Check -->|"yes"| Data["Read optional data"]
    Check -->|"no"| Error["Read optional error"]
    Data --> EntryView["Render WaitlistEntry"]
    Error --> FailureView["Render failure state"]
```

## Signup Data Flow

The expected conceptual flow is a transformation from a user-entered signup to a persisted and enriched record. The types describe each boundary but do not enforce the transformations.

```mermaid
sequenceDiagram
    participant Form as Signup Form
    participant Client as Frontend Client
    participant Service as Waitlist Service
    participant Store as Persistence Layer
    participant Enricher as Integration Enrichment
    Form->>Client: Collect CreateWaitlistEntry
    Client->>Service: Submit signup payload
    Service->>Store: Persist signup fields and tracking data
    Store-->>Service: Return stored WaitlistEntry
    Service->>Enricher: Resolve platform, HubSpot, and cohort data
    Enricher-->>Service: Add optional relationship and enrichment fields
    Service-->>Client: Return WaitlistResponse
    Client-->>Form: Render success or error state
```

## Optionality and Nullability

The module uses both optional properties and nullable values, and the distinction is meaningful:

- An omitted optional property generally means the producer did not provide or expand the value.
- An explicit `null` generally means the value is known to be absent, not synchronized, or not associated.
- A required string, such as `email`, `platform_id`, or `created_at`, is expected to exist in the corresponding contract.

When mapping API data into UI state, preserve this distinction where it affects rendering, synchronization status, or fallback behavior.

## Consumer Guidance

### Creating a Signup

Construct a `CreateWaitlistEntry` with the required email and platform identifier, add available contact and attribution fields, and omit unavailable optional metadata. Do not send response-only fields such as `id`, timestamps, HubSpot fields, platform joins, or cohort projections as part of this type contract.

### Rendering an Entry

Treat integration and relationship properties as optional. A waitlist list can render the core identity using `email`, `platform_id`, and timestamps even when HubSpot or cohort enrichment is unavailable.

### Handling Cohorts

Prefer the flattened `cohort` projection for display-oriented code when it is present. Use `cohort_memberships` when the consumer needs the underlying membership, access-code, or joined-record details. Account for an empty array, missing nested joins, and a `null` flattened cohort.

### Handling Responses

Use the `success` flag as the primary discriminator. A successful response may still require a `data` presence check, and an unsuccessful response may require an `error` fallback because both properties are optional in the declared interface.

## Boundaries and Non-Responsibilities

Types Waitlist does not define:

- HTTP routes or request methods.
- Runtime validation or email normalization.
- Database schemas, migrations, or repository behavior.
- HubSpot synchronization logic.
- Platform or cohort lookup behavior.
- Timestamp parsing or timezone conversion.
- UI components, loading states, or error presentation.

Those concerns must remain in their respective consumers and services. Changes to these interfaces can affect any application importing the published frontend core package, so additions and changes should preserve compatibility where possible.

## Summary

Types Waitlist provides a compact, shared contract for waitlist lifecycle data. `CreateWaitlistEntry` captures signup input, `WaitlistEntry` models the persisted and enriched record, and `WaitlistResponse` communicates operation results. Its principal design characteristics are shared contact-field composition, explicit optional and nullable integration data, and support for both normalized relationship data and a flattened cohort projection.
