# Types Tmcg

Types Tmcg is the TypeScript contract module for representing The Miami Cyber Gang member directory in OpenFrame frontend code. It defines member records, social links, API response envelopes, presentation props, hook result shapes, and the controlled vocabulary used for member roles.

The module is part of the `@flamingo-stack/openframe-frontend-core` package. Its definitions are compile-time contracts: they do not fetch data, render components, or perform validation at runtime. Consumers use them to keep API clients, hooks, cards, grids, and social-link presentations consistent.

Source: [tmcg.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/tmcg.ts)

## Purpose and Scope

Types Tmcg supports two related boundaries:

- **Data boundary:** `TMCGMember`, `TMCGMemberSocialLink`, `TMCGMembersResponse`, and `TMCGMemberResponse` describe records exchanged with an API.
- **UI boundary:** `TMCGMemberCardProps`, `TMCGMembersGridProps`, and `TMCGSocialLinksProps` describe the inputs required by member-facing components.
- **Hook boundary:** `UseTMCGMembersResult` and `UseTMCGMemberResult` standardize loading, error, data, and refetch behavior.
- **Role vocabulary:** `TMCG_ROLES`, `TMCGRole`, and `TMCG_ROLE_DISPLAY_NAMES` provide stable role identifiers and human-readable labels.

The module intentionally separates transport envelopes from the underlying member model. A collection response includes a member count, while a single-member response contains one member directly.

## Architecture Overview

Types Tmcg is a leaf type-definition module. It sits inside the frontend core schemas and types package and is consumed by runtime modules such as API clients, data hooks, and presentation components.

```mermaid
flowchart LR
    Api["TMCG API"] -->|"Collection or member payload"| Contracts["Types Tmcg Contracts"]
    Contracts --> Hooks["Member Hooks"]
    Contracts --> ApiClients["API Clients"]
    Contracts --> Cards["Member Cards and Grids"]
    Contracts --> Social["Social Links UI"]
    Roles["Role Constants and Labels"] --> Cards
    Roles --> Social
```

The module does not define the runtime modules shown in the diagram. It supplies their shared TypeScript shapes through the frontend core package.

## Component Inventory

| Component | Kind | Responsibility |
| --- | --- | --- |
| `TMCGMemberSocialLink` | Interface | Describes one social profile link. |
| `TMCGMember` | Interface | Describes a complete TMCG member record. |
| `TMCGMembersResponse` | Interface | Wraps a successful or failed collection request. |
| `TMCGMemberResponse` | Interface | Wraps a successful or failed single-member request. |
| `TMCGMemberCardProps` | Interface | Defines inputs for one member card. |
| `TMCGMembersGridProps` | Interface | Defines inputs for a member grid. |
| `TMCGSocialLinksProps` | Interface | Defines inputs for a social-links presentation. |
| `UseTMCGMembersResult` | Interface | Defines the result of a collection hook. |
| `UseTMCGMemberResult` | Interface | Defines the result of a single-member hook. |
| `TMCG_ROLES` | Constant | Provides canonical role identifiers. |
| `TMCGRole` | Type | Derives a union of canonical role values. |
| `TMCG_ROLE_DISPLAY_NAMES` | Constant | Maps role identifiers to display labels. |

## Domain Model

### TMCG Member

`TMCGMember` is the central domain type. It combines identity, profile information, role membership, social links, and audit timestamps.

| Property | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Stable member identifier. |
| `full_name` | `string` | Yes | Member's complete display name. |
| `avatar_url` | `string \| null` | No | Avatar address, or an explicit null value when unavailable. |
| `company` | `string \| null` | No | Associated company, when known. |
| `about` | `string \| null` | No | Biography or profile description. |
| `job_title` | `string \| null` | No | Member's professional title. |
| `tmcg_roles` | `string[]` | Yes | One or more TMCG roles. |
| `social_links` | `TMCGMemberSocialLink[]` | Yes | Social profiles associated with the member. |
| `created_at` | `string` | Yes | Creation timestamp in the API's serialized format. |
| `updated_at` | `string` | Yes | Last-update timestamp in the API's serialized format. |

Optional nullable fields communicate two distinct states: the property may be omitted from a partial object, or it may be present with `null` to explicitly indicate that no value exists. Consumers should account for both states before rendering profile metadata.

### Social Links

`TMCGMemberSocialLink` describes a platform-specific external profile:

- `platform` identifies the social network or service.
- `url` contains the destination address.
- `username` optionally provides the handle to display alongside the link.

The type does not constrain platform names to a union. This permits the API and UI to support additional platforms without changing the contract, while still requiring every link to identify its platform and URL.

### Role Vocabulary

`TMCG_ROLES` is the canonical runtime object and contains these values:

| Constant | Value | Display name |
| --- | --- | --- |
| `FOUNDER` | `founder` | Founder |
| `ORGANIZER` | `organizer` | Organizer |
| `MEMBER` | `member` | Member |
| `CONTRIBUTOR` | `contributor` | Contributor |
| `SPEAKER` | `speaker` | Speaker |
| `MENTOR` | `mentor` | Mentor |

`TMCGRole` is derived from the values of `TMCG_ROLES`, so code can accept only the six canonical values when strict role typing is desired. `TMCG_ROLE_DISPLAY_NAMES` is a `Record<string, string>` rather than a `Record<TMCGRole, string>`, allowing it to safely display role strings received from an API even if a future server introduces a new role.

## API Response Contracts

The response types use a common envelope:

```typescript
interface ResponseEnvelope<T> {
  success: boolean;
  data: T;
  error?: string;
}
```

Types Tmcg expresses the concrete payloads rather than declaring this generic helper. The collection and single-record contracts are:

- `TMCGMembersResponse`: `data.members` contains an array of `TMCGMember` and `data.count` contains the collection count.
- `TMCGMemberResponse`: `data` contains one `TMCGMember`.
- Both responses expose `success` and may expose `error`.

The interfaces do not make `data` conditional on `success`. Runtime consumers should therefore use the success flag and their request-layer conventions before assuming that the payload is usable.

```mermaid
flowchart TD
    Request["TMCG Request"] --> Response["Response Envelope"]
    Response --> Success{{"Successful response?"}}
    Success -->|"Yes"| Collection["Members payload or member payload"]
    Success -->|"No"| Error["Optional error message"]
    Collection --> Grid["Grid or detail presentation"]
```

## Presentation Contracts

### Member Card

`TMCGMemberCardProps` supplies one `member` and supports two presentation controls:

- `className` optionally adds styling hooks.
- `compact` optionally requests a reduced card layout.

The member itself is required, ensuring that a card cannot be instantiated without its primary data.

### Members Grid

`TMCGMembersGridProps` supplies a required `members` array and optional state controls:

- `isLoading` indicates that the collection is being retrieved.
- `error` carries a displayable error string or `null`.
- `className` provides an optional styling hook.

The grid contract keeps loading and error state at the presentation boundary, so a grid can render an empty, loading, error, or populated state without defining a second data model.

### Social Links

`TMCGSocialLinksProps` requires `socialLinks` and supports:

- `className` for styling customization.
- `size` with the constrained values `sm`, `md`, or `lg`.

The size union prevents arbitrary size values from silently reaching a component that only implements three visual variants.

## Hook Result Contracts

`UseTMCGMembersResult` and `UseTMCGMemberResult` make asynchronous state predictable for consuming components.

| Concern | Collection hook | Single-member hook |
| --- | --- | --- |
| Data | `members: TMCGMember[]` | `member: TMCGMember \| null` |
| Loading state | `isLoading: boolean` | `isLoading: boolean` |
| Error state | `error: string \| null` | `error: string \| null` |
| Refresh operation | `refetch: () => void` | `refetch: () => void` |

The collection result uses an empty array when no members are available, whereas the single-member result uses `null` when no member is selected or loaded. Both results use nullable error strings so the absence of an error is explicit.

```mermaid
stateDiagram-v2
    [*] --> Loading
    Loading --> Ready: Data loaded
    Loading --> Failed: Request failed
    Ready --> Loading: Refetch requested
    Failed --> Loading: Refetch requested
    Ready --> [*]
    Failed --> [*]
```

## Typical Data Flow

A typical consumer flow is:

1. An API client requests either the member collection or one member.
2. The client interprets the corresponding response envelope.
3. A hook exposes normalized data and request state through one of the hook result interfaces.
4. A grid, card, or social-links component receives the typed data.
5. Role identifiers are converted to display labels through `TMCG_ROLE_DISPLAY_NAMES`.

```mermaid
sequenceDiagram
    participant View as "TMCG View"
    participant Hook as "TMCG Hook"
    participant Client as "API Client"
    participant Api as "TMCG API"
    View->>Hook: Request members or member
    Hook->>Client: Start typed request
    Client->>Api: Fetch response envelope
    Api-->>Client: Return member payload
    Client-->>Hook: Resolve typed data or error
    Hook-->>View: Expose loading, data, error, and refetch
    View->>View: Render roles and social links
```

## Type Safety and Consumer Guidance

- Prefer `TMCG_ROLES` values over handwritten role strings when creating or filtering records.
- Use `TMCGRole` for internal functions that should accept only the supported role vocabulary.
- Treat `avatar_url`, `company`, `about`, and `job_title` as potentially absent or null.
- Check both `success` and the availability of the relevant response data before rendering API results.
- Preserve `social_links` as an array; an empty array represents a member with no links without requiring a separate null case.
- Keep timestamps as strings at this contract boundary. Parsing and timezone policy belong to the consuming service or UI utility.
- Use the hook result contracts to distinguish an empty collection from an unavailable single member.
- Use `TMCG_ROLE_DISPLAY_NAMES` for labels rather than exposing storage values such as `founder` directly to users.

## Design Characteristics and Constraints

### Flexible External Data

Social platform names and member roles on `TMCGMember` are represented as `string` values. This matches an API-facing model that can receive values outside the current frontend vocabulary. Code that needs stricter guarantees can narrow `tmcg_roles` to `TMCGRole` after validation.

### Explicit Optionality

Profile metadata uses optional properties whose values may also be null. This is useful when payloads vary between omitted fields and explicit database nulls, but it means UI code must use null-safe rendering.

### Compile-Time Only

The file contains interfaces, a type alias, and constants. It does not provide runtime parsers, schema validation, network operations, or component implementations. If untrusted API data must be validated, that validation should occur before data is treated as a `TMCGMember`.

### Stable UI State Shape

The hook result interfaces establish a small, reusable state protocol: data, loading, error, and refetch. This allows multiple screens to share state handling even when their layouts differ.

## Package and Integration Context

Types Tmcg is distributed as part of the `@flamingo-stack/openframe-frontend-core` npm artifact, which is published by OpenFrame OSS Library at version `0.0.108` according to the repository ecosystem metadata. The module is therefore a shared frontend contract and should be changed with awareness that downstream frontend consumers may compile against these exported names.

The module has no direct runtime dependency on the backend Java or Rust artifacts listed in the repository ecosystem. Its API shapes may correspond to service responses, but the source file itself only defines frontend TypeScript contracts.

## Maintenance Guidance

When extending Types Tmcg:

1. Add fields to `TMCGMember` only when the API and all primary consumers agree on their meaning and nullability.
2. Add a role to `TMCG_ROLES` and `TMCG_ROLE_DISPLAY_NAMES` together so a new canonical role has both a stable value and a display label.
3. Preserve existing response envelope fields to avoid breaking API clients and hooks.
4. Prefer additive changes to presentation props, especially when the type is used by published package consumers.
5. Update this documentation when adding a new contract, role, response shape, or state transition.

## Summary

Types Tmcg is the shared TypeScript vocabulary for TMCG member data and its frontend presentation lifecycle. It connects API response envelopes to hooks and UI components, while centralizing social-link structure, loading and error state, and role labels. Its design favors explicit optionality, flexible server-facing strings, and narrowly constrained UI variants.