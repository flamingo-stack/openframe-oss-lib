# Types Tmcg

The Types Tmcg module defines the TypeScript contracts used to represent TMCG (The Miami Cyber Gang) members, member collections, social links, UI properties, asynchronous hook results, and the role vocabulary used by the frontend. It is a type-and-constant boundary: it does not fetch data, render components, or perform validation itself, but gives those layers a shared shape for exchanging TMCG data.

Source: [`openframe-frontend-core/src/types/tmcg.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/tmcg.ts)

## Module Responsibilities

Types Tmcg covers four related concerns:

- **Domain data:** `TMCGMember` and `TMCGMemberSocialLink` describe a member and their public social profiles.
- **Transport responses:** `TMCGMembersResponse` and `TMCGMemberResponse` model successful and failed collection or single-member responses.
- **Presentation contracts:** `TMCGMembersGridProps` and `TMCGSocialLinksProps` define the inputs expected by member-grid and social-link UI components.
- **Async state:** `UseTMCGMembersResult` and `UseTMCGMemberResult` standardize hook state, errors, and refetch operations.
- **Role vocabulary:** `TMCG_ROLES`, `TMCGRole`, and `TMCG_ROLE_DISPLAY_NAMES` keep role values and their user-facing labels consistent.

## Architecture Overview

Types Tmcg sits between remote or application data sources, asynchronous hooks, and presentation components. The module contains no runtime service layer; the two exported constant objects are the only runtime values in the file.

```mermaid
flowchart LR
    Source["TMCG Data Source"] --> Response["Response Contracts"]
    Response --> Hook["TMCG Hooks"]
    Hook --> Grid["Member Grid"]
    Hook --> Profile["Member Profile"]
    Member["TMCGMember"] --> Grid
    Member --> Profile
    Social["Social Link Contracts"] --> SocialView["Social Links UI"]
    Roles["Role Constants and Labels"] --> Grid
    Roles --> Profile
```

The module is part of the frontend-core package and is consumed by feature code that needs a stable representation of TMCG membership. It is independent of the server implementation and therefore does not prescribe a transport library, endpoint path, cache, or persistence mechanism.

## Type Inventory

### Member Social Links

`TMCGMemberSocialLink` represents one external profile or social presence:

| Property | Type | Required | Meaning |
| --- | --- | --- | --- |
| `platform` | `string` | Yes | Platform identifier or display name. |
| `url` | `string` | Yes | Link to the member's profile or presence. |
| `username` | `string` | No | Optional platform username or handle. |

The type intentionally leaves platform naming open. Consumers can use platform-specific icons or labels without changing the shared contract.

### TMCG Members

`TMCGMember` is the canonical member entity. Its required identity and membership fields are:

| Property | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Stable member identifier. |
| `full_name` | `string` | Yes | Member's display name. |
| `tmcg_roles` | `string[]` | Yes | One or more TMCG roles. |
| `social_links` | `TMCGMemberSocialLink[]` | Yes | Associated social profiles. |
| `created_at` | `string` | Yes | Creation timestamp in the source representation. |
| `updated_at` | `string` | Yes | Last-update timestamp in the source representation. |

Profile fields are nullable or optional so the UI can represent incomplete public profiles:

- `avatar_url?: string | null`
- `company?: string | null`
- `about?: string | null`
- `job_title?: string | null`

The distinction between optional and nullable is meaningful. An omitted property may not have been supplied at all, while `null` explicitly represents an empty value from the data source. Consumers should handle both states.

### Response Contracts

`TMCGMembersResponse` wraps a collection and its count:

- `success: boolean` indicates the operation outcome.
- `data.members: TMCGMember[]` contains the returned members.
- `data.count: number` contains the collection count.
- `error?: string` optionally carries an error description.

`TMCGMemberResponse` uses the same success and error convention for one member, with `data` containing a `TMCGMember`.

The response contracts do not make `data` optional when `success` is false. As a result, consumers should follow the API's established behavior for failed responses and avoid assuming that `success` alone provides TypeScript-level narrowing.

## Presentation Contracts

### Member Grid Properties

`TMCGMembersGridProps` supplies a collection to a member-grid component:

- `members` is required and contains the members to display.
- `isLoading` is optional and defaults to component behavior when omitted.
- `error` is optional and accepts either an error message or `null`.
- `className` is optional for styling integration.

The grid contract separates data from loading and error state, allowing the same component to render initial, successful, empty, and failed states.

### Social Links Properties

`TMCGSocialLinksProps` supplies social links to a focused presentation component:

- `socialLinks` is required.
- `className` is optional.
- `size` is optional and accepts `'sm'`, `'md'`, or `'lg'`.

The size union is a closed presentation vocabulary. Callers should use one of these values rather than passing arbitrary CSS sizing strings.

## Hook Result Contracts

`UseTMCGMembersResult` models collection loading:

- `members: TMCGMember[]` is the current collection.
- `isLoading: boolean` describes an active or initial load.
- `error: string | null` describes the latest failure, if any.
- `refetch: () => void` requests a new collection load.

`UseTMCGMemberResult` has the same state shape for one member, except `member` is `TMCGMember | null`.

These contracts make loading and error state explicit and give consuming components a consistent refetch entry point. The return types do not define whether refetch is synchronous internally; callers only depend on the no-argument function signature.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Loading: initial hook use
    Loading --> Ready: member data received
    Loading --> Failed: request fails
    Ready --> Loading: refetch
    Failed --> Loading: refetch
    Ready --> Empty: no member or empty collection
    Empty --> Loading: refetch
    Empty --> Ready: data received
```

The state diagram describes the states that the result contracts can represent. `UseTMCGMembersResult` represents an empty collection with `members: []`; `UseTMCGMemberResult` represents an absent member with `member: null`.

## Role Vocabulary

`TMCG_ROLES` is a runtime constant declared with `as const`:

| Constant | Stored value | Display label |
| --- | --- | --- |
| `FOUNDER` | `founder` | Founder |
| `ORGANIZER` | `organizer` | Organizer |
| `MEMBER` | `member` | Member |
| `CONTRIBUTOR` | `contributor` | Contributor |
| `SPEAKER` | `speaker` | Speaker |
| `MENTOR` | `mentor` | Mentor |

`TMCGRole` is derived from the values of `TMCG_ROLES`, producing a string-literal union of the six supported role values. This is preferable to duplicating the strings in function signatures or component props.

`TMCG_ROLE_DISPLAY_NAMES` maps role values to user-facing labels through `Record<string, string>`. The map currently includes every value in `TMCG_ROLES`. Because its key type is broader than `TMCGRole`, consumers should provide a fallback when rendering an unknown role received from external data.

## Data Flow

A typical collection flow uses the contracts in the following order:

```mermaid
sequenceDiagram
    participant View as "TMCG View"
    participant Hook as "TMCG Hook"
    participant Source as "Data Source"
    participant Types as "Types Tmcg"
    View->>Hook: request member collection
    Hook->>Types: expose UseTMCGMembersResult
    Hook->>Source: fetch member data
    Source-->>Hook: TMCGMembersResponse
    Hook-->>View: members, loading, error, refetch
    View->>Types: pass TMCGMembersGridProps
    View->>Types: pass TMCGSocialLinksProps
```

Types Tmcg supplies the shapes at each boundary, while the hook and data source remain responsible for execution details such as requests, retries, caching, and response parsing.

## Component Interaction

The module supports a layered interaction model:

```mermaid
flowchart TD
    HookResult["UseTMCGMembersResult or UseTMCGMemberResult"] --> StateDecision{{"Loading or error?"}}
    StateDecision -->|"Loading"| LoadingView["Loading presentation"]
    StateDecision -->|"Error"| ErrorView["Error presentation"]
    StateDecision -->|"Ready"| MemberData["TMCGMember data"]
    MemberData --> GridProps["TMCGMembersGridProps"]
    MemberData --> LinkProps["TMCGSocialLinksProps"]
    MemberData --> RoleLookup["TMCG_ROLE_DISPLAY_NAMES lookup"]
    GridProps --> GridView["Member grid presentation"]
    LinkProps --> LinkView["Social links presentation"]
    RoleLookup --> RoleView["Role labels"]
```

This separation keeps the member entity reusable across views. A grid can render collection-level state, a profile can render one member, and a social-links component can be reused wherever the link array is available.

## Invariants And Consumer Guidance

- Treat `id` as the stable identity for list keys and member navigation.
- Render optional profile fields defensively because avatar, company, biography, and job title may be omitted or explicitly `null`.
- Treat `social_links` as an empty-capable array even though the property itself is required.
- Prefer `TMCGRole` and `TMCG_ROLES` for internal role-aware code instead of repeating literal role values.
- Use `TMCG_ROLE_DISPLAY_NAMES` for labels, but provide a fallback for roles supplied by an evolving external source.
- Keep API response handling separate from presentation props. A response wrapper should be interpreted before its `data` is passed to a grid or profile component.
- Preserve the distinction between `error: undefined` in response objects and `error: null` in hook or UI state where the contract specifies it.
- Treat timestamp strings as transport values. Formatting, timezone handling, and date validation belong to the consuming layer.

## Process Flow For A Member View

```mermaid
flowchart TD
    Start["Start member view"] --> Invoke["Invoke member hook"]
    Invoke --> Loading["Set isLoading true"]
    Loading --> Request["Request member response"]
    Request --> Result{{"Request succeeded?"}}
    Result -->|"No"| Failure["Set error and clear or retain member"]
    Failure --> Retry["Expose refetch"]
    Result -->|"Yes"| Store["Store TMCGMember"]
    Store --> Render["Render profile and social links"]
    Render --> Role["Map roles to display names"]
    Role --> Complete["View ready"]
    Retry --> Request
```

The process is a consumer-level flow inferred from the exposed result contracts. Types Tmcg itself does not implement these transitions.

## Boundaries And Non-Responsibilities

Types Tmcg does not define:

- HTTP or GraphQL endpoint paths.
- Request parameters or authentication behavior.
- Runtime validation or schema parsing.
- Data fetching, caching, retries, or cancellation.
- UI markup, layout, icons, or styling.
- Timestamp parsing or localization.

Those concerns should remain in the corresponding data, hook, and component layers. Keeping them outside this module allows the contracts to be shared without coupling consumers to a particular runtime implementation.

## Summary

Types Tmcg is the shared contract layer for TMCG member experiences in frontend-core. It standardizes member identity and profile data, response envelopes, UI props, hook state, social-link sizing, and role display. Its strongest design feature is the explicit separation between domain data, transport state, and presentation state, enabling TMCG views to evolve without duplicating member shapes or role strings.
