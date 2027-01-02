# Types Waitlist

The Types Waitlist module defines the TypeScript contracts for waitlist signups, persisted waitlist rows, and responses returned by waitlist operations. It is part of the Frontend Core library and provides a shared vocabulary for the waitlist form, client-side data handling, server responses, platform relationships, cohort assignment, tracking attribution, and HubSpot synchronization metadata.

The module is intentionally type-only: it contains no runtime functions, validation logic, persistence code, network client, or UI component. Its source is [`openframe-frontend-core/src/types/waitlist.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/waitlist.ts).

## Module Scope

The module exports three interfaces:

| Interface | Role | Typical Direction |
| --- | --- | --- |
| `CreateWaitlistEntry` | Shape of a signup submitted by a form or client | Client to service |
| `WaitlistEntry` | Shape of a waitlist row with persisted, joined, and enriched data | Service to client |
| `WaitlistResponse` | Envelope for a successful or failed waitlist operation | Service to client |

Both entry interfaces extend `ContactFields` from `utils/contact-fields`. `ContactFields` is a partial record keyed by `ContactField`, with values of `string` or `null`. This lets the waitlist contract reuse the contact-field vocabulary without duplicating the person-field definition.

## Architecture Overview

Types Waitlist sits at the boundary between waitlist input, persisted data, and presentation-oriented enrichment. The create contract is deliberately smaller than the read contract: submission data includes contact, intent, attribution, and optional tracking information, while a returned entry can additionally contain identifiers, timestamps, joins, and integration state.

```mermaid
flowchart LR
    SignupForm["Waitlist Signup Form"] --> CreateContract["CreateWaitlistEntry"]
    CreateContract --> WaitlistService["Waitlist Service"]
    WaitlistService --> PersistedRow["Persisted Waitlist Row"]
    PersistedRow --> EntryContract["WaitlistEntry"]
    PlatformJoin["Platform Relationship"] --> EntryContract
    CohortJoin["Cohort Membership Relationship"] --> EntryContract
    HubSpot["HubSpot Enrichment and Sync"] --> EntryContract
    EntryContract --> ResponseContract["WaitlistResponse"]
    ResponseContract --> Client["Frontend Consumer"]
```

The diagram describes the data-contract boundary rather than a concrete implementation. The source file does not define the form, service, database query, HubSpot client, or cohort-assignment workflow.

## Contract Relationships

The interfaces form a simple input-to-output progression:

```mermaid
flowchart TD
    ContactData["ContactFields"] --> CreateEntry["CreateWaitlistEntry"]
    ContactData --> ReadEntry["WaitlistEntry"]
    CreateEntry --> Operation["Waitlist Operation"]
    Operation --> Success["WaitlistResponse with data"]
    Operation --> Failure["WaitlistResponse with error"]
    ReadEntry --> Success
```

`CreateWaitlistEntry` and `WaitlistEntry` share the following business-oriented fields:

- Contact fields inherited from `ContactFields`.
- Required `email` and `platform_id` values.
- Optional `user_id`, `referral_source`, `help_category`, and `message` values.
- Attribution and request-context fields such as IP address, user agent, referrer URL, and UTM parameters.

`WaitlistEntry` adds server-managed and read-oriented fields, including the row identifier, timestamps, integration metadata, and relationship data.

## `CreateWaitlistEntry`

`CreateWaitlistEntry` models the payload sent by the signup form. It contains no database identifier, lifecycle timestamps, joined platform object, cohort membership, or HubSpot result fields.

### Required Submission Fields

| Field | Type | Meaning |
| --- | --- | --- |
| `email` | `string` | Email address associated with the signup. |
| `platform_id` | `string` | Identifier of the platform for which the person is joining the waitlist. |

The inherited `ContactFields` properties are optional because `ContactFields` is a `Partial<Record<...>>`. The concrete set of contact-field keys is owned by `utils/contact-fields`.

### Optional Submission Fields

| Field | Type | Meaning |
| --- | --- | --- |
| `user_id` | `string \| null` | Existing user identifier when the signup is associated with an authenticated or known user. |
| `referral_source` | `string` | Source or campaign that referred the person. |
| `help_category` | `string` | Category describing the person's expected need or interest. |
| `message` | `string` | Free-form context supplied with the signup. |
| `ip_address` | `string` | Client or service-captured IP address, when available. |
| `user_agent` | `string` | Client user-agent string, when available. |
| `referrer_url` | `string` | URL from which the visitor arrived. |
| `utm_source` | `string` | Campaign source attribution. |
| `utm_medium` | `string` | Campaign medium attribution. |
| `utm_campaign` | `string` | Campaign name attribution. |
| `utm_content` | `string` | Campaign content or variant attribution. |
| `utm_term` | `string` | Campaign keyword attribution. |
| `rdt_cid` | `string` | Optional Reddit campaign or click identifier. |

The optional fields are not marked nullable in the create contract. Callers should omit values they do not have rather than assuming that every optional property accepts `null`; `user_id` is the explicit exception.

## `WaitlistEntry`

`WaitlistEntry` models a waitlist row after it has been created and potentially enriched. It extends the same contact contract as the create payload and repeats the shared submission fields so the complete read model is explicit in the source.

### Identity And Lifecycle Fields

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Waitlist-row identifier. |
| `email` | `string` | Email address associated with the entry. |
| `user_id` | `string \| null` | Optional associated user identifier. |
| `platform_id` | `string` | Identifier of the related platform. |
| `created_at` | `string` | Creation timestamp in the serialized format chosen by the service. |
| `updated_at` | `string` | Last-update timestamp in the serialized format chosen by the service. |

The timestamp fields are strings rather than JavaScript `Date` objects. Consumers should preserve the serialized value at the contract boundary and use an explicit date parser or formatter when displaying it.

### Signup And Attribution Fields

The read model includes the optional `referral_source`, `help_category`, `message`, `ip_address`, `user_agent`, `referrer_url`, `utm_source`, `utm_medium`, `utm_campaign`, `utm_content`, and `utm_term` fields described for the create contract. Unlike the create-only `rdt_cid`, `rdt_cid` is not present on `WaitlistEntry`.

This asymmetry indicates that `rdt_cid` is accepted as an intake or attribution input but is not part of the declared waitlist read model. Code that needs to display or persist it after submission must use another contract or service-specific representation rather than assuming it exists on `WaitlistEntry`.

### HubSpot Integration Metadata

These fields describe synchronization with HubSpot and may be absent or unset when synchronization has not occurred:

| Field | Type | Meaning |
| --- | --- | --- |
| `hubspot_contact_id` | `string \| null` | HubSpot contact identifier. |
| `hubspot_company_id` | `string \| null` | HubSpot company identifier. |
| `hubspot_sync_status` | `'success' \| 'error' \| 'missing' \| null` | Declared synchronization state. |
| `hubspot_contact_url` | `string \| null` | URL for the corresponding HubSpot contact. |
| `hubspot_name` | `string \| null` | Name enriched from HubSpot. |
| `hubspot_company` | `string \| null` | Company name enriched from HubSpot. |
| `hubspot_company_logo_url` | `string \| null` | Company logo URL enriched from HubSpot. |

There are two different forms of optionality in this group. The properties themselves may be undefined because they are optional, and several properties may additionally be explicitly `null`. Consumers should handle both cases.

The `hubspot_sync_status` union is closed in this contract. Consumers should not treat arbitrary strings as valid statuses without first extending or changing the shared type.

### Platform Relationship Data

`platforms` is an optional joined object:

| Field | Type |
| --- | --- |
| `platforms.id` | `string` |
| `platforms.name` | `string` |
| `platforms.display_name` | `string` |

The property is named `platforms` even though its value is a single object rather than an array. This is part of the published contract and should be accessed according to the declared object shape.

### Cohort Membership Data

`cohort_memberships` is an optional array of membership records. The source comment states that the array is limited to one item by a business rule, but the type remains an array because the relationship is represented as a collection.

Each membership includes:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Membership identifier. |
| `status` | `string` | Membership status. |
| `created_at` | `string` | Membership creation timestamp. |

A membership may include nested relationship objects:

- `access_code_cohorts`, with `id`, `name`, `launch_date`, and `status`.
- `access_codes`, with `code` and nullable `used_at`.

The nested relationship properties are optional. A consumer must not assume that cohort or access-code details were selected by every query returning a `WaitlistEntry`.

### Enriched Cohort Data

`cohort` is a server-enriched summary derived from cohort membership data. It is optional and nullable:

| Field | Type | Meaning |
| --- | --- | --- |
| `cohort_id` | `string` | Cohort identifier. |
| `cohort_name` | `string` | Cohort display or business name. |
| `cohort_status` | `string` | Cohort lifecycle status. |
| `cohort_launch_date` | `string` | Cohort launch date in serialized form. |
| `access_code` | `string` | Access code associated with the membership. |
| `access_code_used` | `boolean` | Whether the access code has been used. |
| `membership_status` | `string` | Status of the waitlist member's cohort membership. |
| `membership_created_at` | `string` | Membership creation timestamp. |

The distinction between `cohort_memberships` and `cohort` supports two consumption styles: relationship-level data for detailed joins and a flattened summary for simpler presentation or list views.

## `WaitlistResponse`

`WaitlistResponse` is a generic response envelope with a success flag and optional success or error payloads:

| Field | Type | Meaning |
| --- | --- | --- |
| `success` | `boolean` | Indicates whether the operation succeeded. |
| `data` | `WaitlistEntry \| undefined` | Returned waitlist entry when available. |
| `error` | `string \| undefined` | Error message when available. |

The type does not encode a discriminated union. TypeScript cannot infer from `success` alone that `data` is present on success or that `error` is present on failure. Consumers should therefore narrow defensively:

```typescript
if (response.success && response.data) {
  renderWaitlistEntry(response.data);
} else if (!response.success && response.error) {
  showError(response.error);
}
```

The response contract also permits technically mixed states, such as a success response without `data` or a failure response without `error`. The interface does not prevent those states, so the consuming layer remains responsible for handling incomplete responses.

## Data Flow And Processing Boundaries

A typical contract-level flow is:

```mermaid
sequenceDiagram
    participant Visitor as "Visitor"
    participant Form as "Signup Form"
    participant Service as "Waitlist Service"
    participant Store as "Waitlist Store"
    participant Integrations as "Enrichment Services"
    Visitor->>Form: Enter contact and waitlist details
    Form->>Service: Submit CreateWaitlistEntry
    Service->>Store: Persist waitlist fields
    Store-->>Service: Return persisted row
    Service->>Integrations: Enrich platform, cohort, and HubSpot data
    Integrations-->>Service: Return optional relationship data
    Service-->>Form: Return WaitlistResponse
    Form-->>Visitor: Show signup result
```

This flow is conceptual. The module defines the shapes at each boundary but does not specify whether the service uses REST, GraphQL, a database SDK, or another transport.

## Type-Safety Considerations

### Optional Versus Nullable Values

The module uses both optional properties and nullable values:

- `property?: string` means the property may be absent.
- `property?: string | null` means the property may be absent or explicitly `null`.
- `cohort?: { ... } | null` means the complete object may be absent or explicitly unavailable.

UI and serialization code should account for both absence and `null` where the type declares both.

### Serialized Dates

All date-like fields are strings, including `created_at`, `updated_at`, cohort launch dates, membership creation dates, and access-code usage timestamps. The module does not constrain their exact wire format. Date parsing and validation belong to the consuming service or presentation layer.

### Relationship Availability

`platforms`, `cohort_memberships`, nested cohort relationships, nested access-code relationships, and `cohort` are all optional read-side data. A query or endpoint may return a base waitlist row without any joins. Consumers should render relationship-dependent UI only after checking that the corresponding property exists.

### Contact Contract Reuse

Because both entry interfaces extend `ContactFields`, changes to the shared contact-field contract can affect waitlist creation and display at the same time. Any change to contact-field names or value types should be reviewed as a cross-module contract change.

## Usage Guidance

- Use `CreateWaitlistEntry` for data assembled by the signup form.
- Use `WaitlistEntry` for persisted or enriched records returned to a client.
- Use `WaitlistResponse` for operations that return one waitlist entry or an error message.
- Treat `rdt_cid` as create-side input only; do not expect it on a returned `WaitlistEntry`.
- Check optional HubSpot, platform, and cohort fields before reading them.
- Preserve string timestamps until a consumer explicitly needs a `Date` or formatted value.
- Handle `WaitlistResponse.data` and `WaitlistResponse.error` independently because the response is not a discriminated union.
- Avoid inferring validation rules from the interfaces. The types identify shape and optionality, but they do not require email formatting, length limits, allowed category values, or URL validation.

## Integration With Nearby Frontend Core Areas

The module is consumed conceptually alongside several areas represented in the Frontend Core module tree:

- The waitlist form feature supplies user input for `CreateWaitlistEntry`.
- Shared contact utilities supply the inherited `ContactFields` contract.
- Platform and access-code-related types provide the broader vocabulary for platform and cohort relationships.
- General UI and data-fetching code can use `WaitlistResponse` and `WaitlistEntry` without duplicating field definitions.

No additional module links are included here because the available source context verifies the waitlist file and the `ContactFields` symbol, but does not verify generated documentation paths for those neighboring modules.

## Source Summary

| Symbol | Declared In | Primary Responsibility |
| --- | --- | --- |
| `CreateWaitlistEntry` | `openframe-frontend-core/src/types/waitlist.ts` | Signup input contract |
| `WaitlistEntry` | `openframe-frontend-core/src/types/waitlist.ts` | Persisted and enriched waitlist record |
| `WaitlistResponse` | `openframe-frontend-core/src/types/waitlist.ts` | Operation result envelope |
| `ContactFields` | `openframe-frontend-core/src/utils/contact-fields` | Shared optional contact-field record |
