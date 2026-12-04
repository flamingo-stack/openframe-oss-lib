# Types Delivery

The Types Delivery module defines the canonical TypeScript wire contracts for delivery work items, including ClickUp bug fixes and enhancements. It provides the shared shape used by the hub delivery API responses and the frontend delivery presentation surfaces such as delivery tables, lists, sections, compact chat cards, and related release-detail views.

The module is intentionally data-only. It does not fetch tasks, resolve ClickUp identities, calculate status, or render components. Producers assemble the contracts, while consumers use them to render consistent delivery information.

Source: [Types Delivery source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/delivery.ts)

## Module Scope

Types Delivery contains three interfaces and two presentation constants:

| Definition | Responsibility |
| --- | --- |
| `TaskAssigneeDisplay` | Wire-safe public identity for one task assignee |
| `DeliveryItem` | Canonical representation of one ClickUp delivery task |
| `DeliveryResponse` | Two-bucket response containing completed and in-progress tasks |
| `TASK_TYPE_LABELS` | Converts supported task types into badge labels |
| `TASK_TYPE_TEXT_COLORS` | Converts supported task types into badge text-color classes |

The module belongs to the frontend-core schemas and types area. It is consumed by delivery-oriented UI code and by release-detail surfaces that display related delivery items. Its contracts also allow API producers and embedded consumers to share one shape rather than maintaining separate hub and library definitions.

## Architecture Overview

Types Delivery sits between server-side delivery aggregation and frontend presentation. Server-side producers resolve ClickUp task data and, when available, enrich assignee identities with profile data. The shared interfaces then carry only the fields needed by UI consumers.

```mermaid
flowchart LR
    ClickUp["ClickUp task data"] --> Producer["Delivery API producer"]
    Profiles["Profile data"] --> Producer
    Producer --> Contract["Types Delivery contracts"]
    Contract --> Table["Delivery table and list surfaces"]
    Contract --> Section["Delivery section"]
    Contract --> Chat["Compact chat card"]
    Contract --> Release["Release detail page"]
    Labels["Task type constants"] --> Table
    Labels --> Chat
```

The contracts are a boundary rather than a persistence model. In particular, `TaskAssigneeDisplay` deliberately excludes email addresses because delivery and roadmap surfaces may be public.

## Core Data Model

### Task Assignee Display

`TaskAssigneeDisplay` represents the minimum identity required to render an assignee avatar stack:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `number` | Stable ClickUp member identifier and render key |
| `name` | `string \| null` | Display name, when available |
| `avatarUrl` | `string \| null` | Avatar URL, when available |

The shape is wire-safe: it contains a name and avatar only. Emails are intentionally absent. Producers may resolve a ClickUp assignee against profile data before creating this object, but consumers should not expect profile-specific fields beyond those declared here.

### Delivery Item

`DeliveryItem` is the canonical task shape. It combines task identity, status, classification, list placement, dates, and a public URL.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Delivery task identifier |
| `title` | `string` | Task title |
| `description` | `string` | Task description |
| `status` | `string` | Current ClickUp status name |
| `statusColor` | `string` | ClickUp status color |
| `taskType` | `'Request' \| 'Bug' \| string` | Task classification; unknown ClickUp types remain representable |
| `customItemId` | `number \| null` | Canonical ClickUp custom item identifier |
| `assignees` | `TaskAssigneeDisplay[] \| undefined` | Optional enriched assignee identities |
| `listNames` | `string[]` | Every ClickUp list associated with the task |
| `dateOpened` | `number` | Opened time as a Unix timestamp |
| `dateUpdated` | `number` | Last-updated time as a Unix timestamp |
| `dateClosed` | `number \| null` | Closed time as a Unix timestamp, or `null` when open |
| `clickupUrl` | `string` | Link to the ClickUp task |

#### Task Classification

`taskType` supports the known values `Request` and `Bug`, while the trailing `string` keeps the contract forward-compatible with additional ClickUp task types. `customItemId` provides the numeric source classification used when a consumer needs an exact task-type icon. It is nullable because some producers may not have a custom item classification.

The current canonical mapping is:

| Task type | Badge label | Text color |
| --- | --- | --- |
| `Request` | `ENHANCEMENT` | Default styling, represented by an empty class string |
| `Bug` | `BUG-FIX` | `text-[var(--ods-attention-red-error)]` |

Consumers should use `customItemId` for type-specific icon selection and the constants for the standard badge label and color treatment. They should not infer task type from title text or from the first characters of a label.

#### Assignee Enrichment

`assignees` is optional rather than required. This supports two producer modes:

1. An enriched delivery response includes resolved names and avatar URLs.
2. A lightweight producer, such as a cached recent-task feed, omits assignee enrichment.

Consumers must therefore handle `undefined` as a valid state and should render an empty or omitted avatar stack rather than treating it as malformed data.

#### List Membership

`listNames` contains all ClickUp lists associated with a task, including the home list and additional locations from ClickUp's multiple-list support. A producer without additional locations should still provide a single-element array containing the home list. This gives UI consumers one consistent collection to render.

### Delivery Response

`DeliveryResponse` groups tasks into the two collections used by delivery views:

| Field | Type | Meaning |
| --- | --- | --- |
| `completed` | `DeliveryItem[]` | Tasks considered complete |
| `inProgress` | `DeliveryItem[]` | Tasks that remain active or incomplete |

The response has no pagination metadata, totals, or error envelope. Those concerns belong to the surrounding API or fetch layer. An empty array is the valid representation for a bucket with no matching tasks.

## Data Flow

The normal flow is a transformation from ClickUp and profile data into the shared wire contract, followed by presentation-specific formatting.

```mermaid
flowchart TD
    Source["ClickUp tasks"] --> Normalize["Normalize task fields"]
    Profile["Resolved profile records"] --> Enrich["Build public assignee identities"]
    Normalize --> Enrich
    Enrich --> Item["Create DeliveryItem"]
    Item --> Classify{{"Completed or in progress?"}}
    Classify -->|"Completed"| Completed["DeliveryResponse.completed"]
    Classify -->|"Active"| InProgress["DeliveryResponse.inProgress"]
    Completed --> Render["Render delivery surfaces"]
    InProgress --> Render
```

The contract preserves source timestamps as numbers. Date formatting, sorting, filtering, and status presentation remain consumer responsibilities. This avoids coupling the wire format to a particular locale, timezone, or component library.

## Component Interaction

The interfaces support several presentation paths without changing the underlying task shape:

```mermaid
sequenceDiagram
    participant Producer as Delivery API producer
    participant Types as Types Delivery contract
    participant Surface as Delivery UI surface
    participant User as User
    Producer->>Types: Assemble DeliveryItem values
    Producer->>Types: Group items into completed and inProgress
    Types-->>Surface: Provide DeliveryResponse
    Surface->>Surface: Map task type to label and color
    Surface->>Surface: Render status, lists, dates, and assignees
    Surface-->>User: Display delivery information
```

A compact card may use `customItemId` to select an icon, `TASK_TYPE_LABELS` to select a badge label, and `assignees` to populate an avatar stack. A table may additionally display `listNames`, status color, timestamps, and the ClickUp URL. Both consumers use the same `DeliveryItem` contract.

## Process Flows

### Building a Delivery Item

```mermaid
flowchart TD
    Start["Receive ClickUp task"] --> Identity["Copy task id and title"]
    Identity --> Details["Copy description and status fields"]
    Details --> Type["Copy task type and custom item id"]
    Type --> Lists["Collect all list names"]
    Lists --> Dates["Copy Unix timestamps"]
    Dates --> Assignee{{"Assignee enrichment available?"}}
    Assignee -->|"Yes"| PublicIdentity["Attach name and avatar only"]
    Assignee -->|"No"| Omit["Omit assignees"]
    PublicIdentity --> Url["Attach ClickUp URL"]
    Omit --> Url
    Url --> Finish["Return DeliveryItem"]
```

### Rendering Task Classification

```mermaid
flowchart TD
    Item["DeliveryItem"] --> Known{{"Known task type?"}}
    Known -->|"Request"| Enhancement["Show ENHANCEMENT"]
    Known -->|"Bug"| BugFix["Show BUG-FIX in attention red"]
    Known -->|"Other string"| Fallback["Use consumer fallback behavior"]
    Item --> Icon["Use customItemId for type icon when present"]
```

The constants provide mappings for the two supported display types. Because `taskType` accepts arbitrary strings, consumers should define a deliberate fallback for unrecognized values instead of assuming every task is a `Request` or `Bug`.

## Public Data and Privacy Boundaries

The module establishes a narrow public identity boundary:

- `TaskAssigneeDisplay` exposes `id`, `name`, and `avatarUrl`.
- Email addresses are not represented and must not be added to the wire object for convenience.
- Producers are responsible for resolving ClickUp member data and profile data before enrichment.
- Consumers should treat missing names and avatars as valid because both fields are nullable.
- The ClickUp URL is exposed for navigation, while private source details remain outside this contract.

This design lets public roadmap, release, and delivery surfaces render useful ownership information without exposing direct contact data.

## Consumer Guidance

### Rendering a Response

A consumer should render both response buckets independently. The absence of completed tasks does not imply an error, and an absent assignee list does not imply that the task has no assignee in ClickUp.

```typescript
function getTaskBadge(task: DeliveryItem) {
  const label = TASK_TYPE_LABELS[task.taskType as keyof typeof TASK_TYPE_LABELS] ?? task.taskType
  const color = TASK_TYPE_TEXT_COLORS[task.taskType as keyof typeof TASK_TYPE_TEXT_COLORS] ?? ''

  return { label, color }
}
```

For unknown task types, the example preserves the source value as the badge label and falls back to default text styling. A stricter consumer may instead use a generic label, but it should still preserve the original `DeliveryItem` value for diagnostics and future support.

### Handling Dates

`dateOpened`, `dateUpdated`, and `dateClosed` are Unix timestamps. Consumers should:

1. Convert them at the presentation boundary.
2. Apply the product's timezone and locale policy there.
3. Check `dateClosed` for `null` before formatting it.
4. Avoid mutating the shared task object while sorting or formatting.

### Handling Multiple Lists

Render `listNames` as a collection. Do not assume the first element is the only list or discard additional list locations. If a compact surface has limited space, it may collapse or summarize the collection while retaining all values for expanded views.

## Compatibility and Evolution

The contracts are designed for additive evolution:

- New ClickUp task types can be represented by the existing `string` branch of `taskType`.
- New display mappings can be added to the constants without changing existing task records.
- Optional `assignees` allows lightweight producers to remain compatible with enriched producers.
- Nullable fields represent source values that may legitimately be unavailable.
- New required fields would be a wire-contract change and require coordinated producer and consumer updates.

When adding a field, preserve the privacy boundary and consider whether every producer can populate it. When changing or removing a field, update all delivery tables, lists, sections, chat cards, and release-detail consumers together.

## Testing Considerations

Tests for consumers of Types Delivery should cover:

- A completed response with one or more `DeliveryItem` values.
- An in-progress response with an empty completed bucket.
- `dateClosed: null` for an open task and a numeric value for a closed task.
- Missing `assignees` and assignees containing nullable names or avatar URLs.
- A task with multiple `listNames` entries.
- `Request` and `Bug` badge mappings.
- An unknown `taskType` and a `null` `customItemId`.
- Preservation of the ClickUp URL and numeric timestamps.
- Assurance that no email field is serialized into the public assignee shape.

These cases validate both the normal path and the intentional flexibility in the wire contract.

## Summary

Types Delivery is the shared boundary for ClickUp delivery data in frontend-core. `DeliveryItem` describes one task, `DeliveryResponse` organizes tasks into completed and in-progress collections, and `TaskAssigneeDisplay` provides a privacy-conscious public identity. The task-type constants standardize badges while `customItemId` supports precise icon selection. Together, these definitions keep API payloads and delivery-oriented UI surfaces aligned without embedding fetching, persistence, or rendering behavior in the type module.
