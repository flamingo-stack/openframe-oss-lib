# Types Delivery

The Types Delivery module defines the shared TypeScript wire contracts for delivery items shown by OpenFrame's frontend delivery surfaces. It gives API producers, delivery lists, delivery tables, release detail views, and compact chat cards one canonical representation of ClickUp bug fixes and enhancements.

The module is intentionally data-focused. It does not fetch data, transform API responses, render components, or perform ClickUp operations. Instead, it establishes the shape and presentation metadata that those layers exchange.

The implementation is in [`openframe-frontend-core/src/types/delivery.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/delivery.ts).

## Module Role

Types Delivery belongs to the `frontend-core` package and is grouped with the package's other shared type modules. Its three core interfaces describe individual delivery records, the aggregate response returned by delivery endpoints, and privacy-safe assignee identities. Two constants provide consistent task-type badge behavior.

The package publishes these contracts through the `@flamingo-stack/openframe-frontend-core` artifact. The module can therefore be consumed by an application that owns the API route as well as by library components that render delivery data.

```mermaid
flowchart LR
    Producer["Delivery API Producer"] --> Contract["Types Delivery Contracts"]
    Contract --> Lists["Delivery Lists"]
    Contract --> Table["Delivery Table"]
    Contract --> Release["Release Detail Page"]
    Contract --> Chat["Compact Chat Card"]
    Contract --> Badges["Task Type Badges"]
```

## Design Goals

Types Delivery addresses several consistency and safety requirements:

- **Canonical wire shape:** The same `DeliveryItem` is used across delivery routes and frontend delivery surfaces.
- **Stable task identity:** Each item carries the ClickUp task identifier, URL, status metadata, and timestamps needed for rendering and navigation.
- **Task-type-aware presentation:** ClickUp task types are represented both by their display name and, when available, by the canonical custom item identifier.
- **Privacy-safe assignee data:** Public delivery and roadmap surfaces receive names and avatars, not assignee email addresses.
- **Partial enrichment:** Assignees are optional because some producers, including cached recent-task feeds, do not enrich task records with profile data.
- **Explicit lifecycle buckets:** `DeliveryResponse` separates completed work from work still in progress instead of requiring every consumer to infer the grouping.

## Architecture Overview

The module sits at the boundary between server-side delivery data and reusable frontend presentation. Server-side code resolves ClickUp and profile information into wire-safe objects. Consumer components then use the shared interfaces to render lists, tables, avatars, task badges, and links without maintaining parallel local definitions.

```mermaid
flowchart TD
    ClickUp["ClickUp Task Data"] --> Enrichment["Server-Side Enrichment"]
    Profiles["Profile Data"] --> Enrichment
    Enrichment --> Item["DeliveryItem"]
    Item --> Response["DeliveryResponse"]
    Response --> Completed["completed"]
    Response --> InProgress["inProgress"]
    Item --> Surface["Delivery Presentation Surfaces"]
    Surface --> Table["DeliveryTable"]
    Surface --> Lists["DeliveryLists"]
    Surface --> Section["DeliverySection"]
    Surface --> Related["Related Items in Release Detail"]
    Surface --> Compact["Compact Chat Card"]
```

The module does not define the server-side enrichment algorithm. Its contract documents the result that enrichment must produce and the information that presentation components may safely rely on.

## Core Interfaces

### Delivery Item

`DeliveryItem` represents one ClickUp task exposed through a delivery surface.

| Field | Type | Required | Meaning |
| --- | --- | ---: | --- |
| `id` | `string` | Yes | Public task identifier. |
| `title` | `string` | Yes | Human-readable task title. |
| `description` | `string` | Yes | Task description supplied to the delivery surface. |
| `status` | `string` | Yes | Current ClickUp status label. |
| `statusColor` | `string` | Yes | ClickUp status color used by status-oriented UI. |
| `taskType` | `'Request' \| 'Bug' \| string` | Yes | ClickUp task type. Known values are `Request` and `Bug`, while the open string branch preserves forward compatibility. |
| `customItemId` | `number \| null` | Yes | Canonical ClickUp `custom_item_id`, such as `1008` for Bug and `1009` for Request, when available. |
| `assignees` | `TaskAssigneeDisplay[]` | No | Privacy-safe display identities for task assignees. Producers may omit this when enrichment is unavailable. |
| `listNames` | `string[]` | Yes | All ClickUp lists associated with the task, including the home list and multiple-list locations. |
| `dateOpened` | `number` | Yes | Opened time as a Unix timestamp. |
| `dateUpdated` | `number` | Yes | Last updated time as a Unix timestamp. |
| `dateClosed` | `number \| null` | Yes | Closed time as a Unix timestamp, or `null` when the task is not closed. |
| `clickupUrl` | `string` | Yes | Link to the task in ClickUp. |

The interface deliberately keeps `taskType` extensible. Consumers should use the known mappings for `Request` and `Bug`, but should not assume that those are the only task types returned by ClickUp.

#### Custom Item Identity

`customItemId` supplies a stable machine-readable task-type identity for components such as `TaskTypeIcon`. This avoids forcing compact cards to infer an icon from a display label or to fall back to two-letter initials when ClickUp provides a canonical custom item identifier.

Because the field is nullable, consumers must retain a fallback path for records produced by older integrations or producers that do not supply the custom item metadata.

#### List Association Semantics

`listNames` represents every ClickUp list associated with a task. It includes the home list and any additional locations from ClickUp's multiple-list feature. When no additional locations exist, producers should provide an array containing the home list rather than an empty array.

This gives list and table components a uniform rendering rule:

```mermaid
flowchart TD
    Task["Delivery Task"] --> Locations["ClickUp List Locations"]
    Locations --> Multiple{{"Additional Locations?"}}
    Multiple -->|"Yes"| AllLists["Use Home List and Additional Lists"]
    Multiple -->|"No"| HomeOnly["Use Single-Element Home List Array"]
    AllLists --> Display["Render list names"]
    HomeOnly --> Display
```

### Task Assignee Display

`TaskAssigneeDisplay` is the wire-safe identity used for task assignees.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `number` | Stable ClickUp member identifier and render key. |
| `name` | `string \| null` | Display name, when available. |
| `avatarUrl` | `string \| null` | Avatar URL, when available. |

The interface intentionally excludes email addresses. Delivery and roadmap boards are public-facing surfaces, so the server resolves ClickUp assignees and profiles into only the fields needed by the UI. The resulting objects can be passed directly to an avatar stack.

The nullable `name` and `avatarUrl` fields allow the contract to represent incomplete profile data without inventing placeholder values. Rendering code should tolerate either value being `null`.

### Delivery Response

`DeliveryResponse` is the collection-level wire contract:

| Field | Type | Meaning |
| --- | --- | --- |
| `completed` | `DeliveryItem[]` | Tasks considered completed by the producer. |
| `inProgress` | `DeliveryItem[]` | Tasks that remain active or are otherwise not completed. |

The response uses explicit arrays rather than a generic task list with a client-side status partition. This preserves the grouping chosen by the producer and makes the expected presentation sections clear.

```mermaid
flowchart LR
    Response["DeliveryResponse"] --> Completed["completed: DeliveryItem[]"]
    Response --> Active["inProgress: DeliveryItem[]"]
    Completed --> CompletedView["Completed Section"]
    Active --> ActiveView["In Progress Section"]
```

## Presentation Constants

### Task Type Labels

`TASK_TYPE_LABELS` maps domain task types to user-facing badge labels:

| Task type | Badge label |
| --- | --- |
| `Request` | `ENHANCEMENT` |
| `Bug` | `BUG-FIX` |

The object is declared with `as const`, so both keys and values retain literal types. Consumers can use it as a stable mapping without widening the values to arbitrary strings.

### Task Type Text Colors

`TASK_TYPE_TEXT_COLORS` maps task types to badge text-color classes:

| Task type | Text-color value |
| --- | --- |
| `Request` | Empty string, which selects the default white or grey styling. |
| `Bug` | `text-[var(--ods-attention-red-error)]`, the ODS attention-red error color. |

This mapping separates semantic task classification from component styling. Badge components can select a label and text class from the same task-type key without duplicating the Bug-versus-Request policy.

```mermaid
flowchart TD
    Type["DeliveryItem.taskType"] --> LabelMap["TASK_TYPE_LABELS"]
    Type --> ColorMap["TASK_TYPE_TEXT_COLORS"]
    LabelMap --> Label["Badge Label"]
    ColorMap --> Color["Badge Text Color"]
    Label --> Badge["Task Type Badge"]
    Color --> Badge
```

## Data Flow

A typical delivery request follows this sequence:

1. A producer obtains task records from ClickUp or a cache.
2. Server-side enrichment resolves assignee display identities where that producer supports enrichment.
3. The producer emits `DeliveryItem` records, preserving ClickUp status, type, list, timestamps, and URL fields.
4. The producer groups records into `completed` and `inProgress` arrays.
5. A frontend surface renders each item using the shared contract.
6. Task-type mappings determine badge text and semantic color, while `customItemId` may determine a type-specific icon.

```mermaid
sequenceDiagram
    participant Source as ClickUp or Cache
    participant Producer as Delivery Producer
    participant Contract as Types Delivery
    participant Surface as Delivery Surface
    Source->>Producer: Provide task records
    Producer->>Producer: Resolve safe assignee display data
    Producer->>Contract: Build DeliveryItem records
    Producer->>Contract: Group completed and in-progress items
    Contract-->>Surface: Deliver DeliveryResponse
    Surface->>Contract: Read task, list, time, and assignee fields
    Surface->>Contract: Apply task type labels and colors
    Surface-->>Surface: Render delivery content
```

## Consumer Behavior

### Delivery Lists, Tables, and Sections

These surfaces can consume `DeliveryResponse` directly. They should render the two response arrays as separate collections and use the item fields as follows:

- Use `title` and `description` for task content.
- Use `status` and `statusColor` for lifecycle indicators.
- Use `listNames` for multi-list context.
- Use `dateOpened`, `dateUpdated`, and `dateClosed` for time metadata.
- Use `clickupUrl` for navigation to the source task.
- Use `assignees` when present and render no assignee block when omitted.

### Release Detail Views

Release detail views can use `DeliveryItem` for related delivery work without creating a release-specific task model. The shared shape ensures that task links, status presentation, list context, and task-type badges remain consistent with the main delivery surfaces.

### Compact Chat Cards

Compact cards can use `customItemId` to select a type-specific Lucide icon. They should treat `customItemId` as optional in practice because its declared type permits `null`, and should retain a task-type or initials fallback when no recognized identifier is present.

### Avatar Stacks

`assignees` is already shaped as a display-oriented collection. A consumer can use each `id` as the stable key and pass `name` and `avatarUrl` to its avatar presentation layer. It must not expect an email field because email is intentionally absent from the wire contract.

## Contract Invariants

The following invariants are important for producers and consumers:

- `completed` and `inProgress` are always arrays, including when there are no matching tasks.
- `listNames` should contain at least the home list for a valid delivery item.
- `dateClosed` is `null` for an item that has not closed; it should not be represented by a fabricated timestamp.
- `customItemId` may be `null` even when `taskType` is known.
- `assignees` may be omitted, but an included value should contain only `TaskAssigneeDisplay` fields.
- `name` and `avatarUrl` may be `null` and must not be treated as guaranteed strings.
- Unknown task types remain valid because `taskType` includes a general `string` branch.
- Task-type presentation should use the shared constants for known `Request` and `Bug` values rather than duplicating label or color literals.

## Privacy And Security Considerations

The assignee contract is designed for public-surface safety. A producer must not add email addresses or other private profile attributes to the delivery payload merely because they are available during enrichment. The intended wire identity is limited to:

- A stable numeric member identifier.
- A display name when available.
- An avatar URL when available.

This boundary also reduces accidental leakage when the same delivery response is rendered in roadmaps, release pages, cached activity feeds, or embedded library surfaces.

## Extension Guidance

When adding a new ClickUp task type:

1. Keep `DeliveryItem.taskType` compatible with the existing open string union.
2. Add a label mapping to `TASK_TYPE_LABELS` if the type needs a distinct badge label.
3. Add a color mapping to `TASK_TYPE_TEXT_COLORS` only when it needs non-default styling.
4. Document the ClickUp `customItemId` used by icon-aware consumers.
5. Preserve fallback behavior for consumers that do not recognize the new type.
6. Confirm that the new payload does not introduce private assignee fields.

When adding a new delivery field, update the producer and every affected rendering surface together. The module is a shared wire contract, so a seemingly local change can affect API consumers and reusable frontend components.

## Testing Considerations

Tests for producers should cover:

- Completed and in-progress tasks are placed in the correct response arrays.
- Home-list fallback behavior produces a single-element `listNames` array.
- Multiple-list tasks preserve all associated list names.
- Open tasks use `null` for `dateClosed`.
- Missing assignee enrichment omits `assignees` rather than emitting invalid identities.
- Null names and avatar URLs remain valid and render safely.
- Bug and Request tasks resolve to the expected badge labels and text colors.
- Unknown task types remain renderable through the generic fallback path.
- Null `customItemId` does not prevent a compact card from rendering.

Tests for consumers should verify that the UI does not require email addresses, does not assume every task has an assignee, and does not infer completion solely from an individual status string when the response grouping is available.

## Summary

Types Delivery is the canonical frontend contract for ClickUp delivery work. `DeliveryItem` captures task and presentation metadata, `TaskAssigneeDisplay` provides a privacy-safe avatar identity, and `DeliveryResponse` supplies explicit completed and in-progress collections. The task-type constants keep badge labels and colors consistent across delivery lists, tables, release views, and compact chat cards while leaving the module free of rendering and data-access responsibilities.
