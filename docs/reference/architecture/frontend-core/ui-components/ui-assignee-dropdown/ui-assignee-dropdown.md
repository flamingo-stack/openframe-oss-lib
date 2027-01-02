# Ui Assignee Dropdown

The Ui Assignee Dropdown module provides a reusable React control for displaying and changing the user assigned to a ticket or other host-owned work item. It is part of the `frontend-core` library's UI component set and deliberately receives its data and callbacks from the host application.

The module supports two presentation modes:

- **Default**: displays the current assignee as an avatar, name, and edit action, or an `Assign User` action when no assignee exists.
- **Compact**: displays an avatar or add-user button suitable for dense surfaces such as cards and boards, with a searchable dropdown when the trigger is not intercepted.

The implementation is located in [`assignee-dropdown.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/assignee-dropdown.tsx).

## Module Responsibilities

Ui Assignee Dropdown owns presentation and interaction behavior for assignee selection:

- Represents available users through a small, UI-oriented option shape.
- Displays avatars, fallback labels, and deleted-user state.
- Supports local option filtering through the underlying picker components.
- Supports host-provided server-side search through `onSearchChange`.
- Reports assignments through `onAssign`, including `null` when the current assignee is removed.
- Provides default and compact layouts without embedding ticket, API, permission, or product-specific business rules.
- Preserves the current assignee's display information even when server search results do not contain that user.

The host application remains responsible for loading options, debouncing server queries, applying authorization and business rules, persisting the assignment, and deciding how assignment errors are handled.

## Architecture Overview

Ui Assignee Dropdown is a small composition layer over the library's generic `Autocomplete` and `SearchableSelect` controls. The exported component chooses a visual branch, while each branch adapts the shared assignee data to the picker it uses.

```mermaid
flowchart TD
    Host["Host Application"] -->|"props and callbacks"| AssigneeDropdown["AssigneeDropdown"]
    AssigneeDropdown -->|"variant default"| DefaultView["Default Assignee Dropdown"]
    AssigneeDropdown -->|"variant compact"| CompactView["Compact Assignee Dropdown"]
    DefaultView --> Autocomplete["Autocomplete"]
    CompactView --> SearchableSelect["Searchable Select"]
    DefaultView --> AvatarParts["Avatar and Deleted User UI"]
    CompactView --> AvatarParts
    Autocomplete -->|"onAssign"| Host
    SearchableSelect -->|"onAssign"| Host
    Host -->|"options and loading state"| Autocomplete
    Host -->|"options and loading state"| SearchableSelect
```

### Package Context

The module belongs to the `frontend-core` published library and is grouped under the UI components area. Its direct implementation dependencies are:

- `Autocomplete`, used by the default editing state.
- `SearchableSelect`, used by the compact dropdown state.
- `Button`, used for edit, assign, and compact triggers.
- `SquareAvatar`, used for active users and option rows.
- `DeletedUserAvatar`, used when an account is marked deleted.
- `UserIcon`, `UserPlusIcon`, and `PenEditIcon`, used to communicate assign, add, and edit actions.
- `cn`, used to merge caller-provided and component layout classes.

These dependencies are imported from the same frontend component library. Their detailed behavior is intentionally delegated to those components rather than duplicated here.

## Public Types

### Ticket Assignee Option

`TicketAssigneeOption` describes one selectable user:

| Property | Type | Required | Description |
|---|---|---:|---|
| `value` | `string` | Yes | Stable user identifier passed back by the picker. |
| `label` | `string` | Yes | User-facing display name. |
| `imageUrl` | `string` | No | Avatar source URL. |

### Assignee Dropdown Props

`AssigneeDropdownProps` configures the component:

| Property | Type | Required | Description |
|---|---|---:|---|
| `currentAssignee` | object or `undefined` | No | Current user with `id`, `name`, optional `avatarSrc`, and optional `deleted`. |
| `options` | `TicketAssigneeOption[]` | Yes | Available users for selection. |
| `isLoading` | `boolean` | No | Indicates that the host is loading or refreshing user options. |
| `isPending` | `boolean` | No | Exposed in the public type for pending assignment state; the current implementation does not read it. |
| `onAssign` | `(userId: string \| null) => void` | Yes | Receives the selected user ID, or `null` when the assignment is cleared. |
| `variant` | `'default' \| 'compact'` | No | Selects the default or compact presentation. Defaults to the default branch. |
| `className` | `string` | No | Additional classes applied to the relevant outer or trigger element. |
| `onTriggerClick` | `() => void` | No | Compact-only trigger interception callback. When present, the compact trigger invokes this callback instead of opening the picker. |
| `onSearchChange` | `(query: string) => void` | No | Host callback for server-side search. The caller owns debouncing and data fetching. |

The `currentAssignee` object has the following shape:

| Property | Type | Description |
|---|---|---|
| `id` | `string` | Stable identifier for the selected user. |
| `name` | `string` | Display name and fallback text. |
| `avatarSrc` | `string` | Optional avatar source URL. |
| `deleted` | `boolean` | Marks deleted or self-deleted accounts for red placeholder and text styling. |

## Default Variant

The default variant is optimized for a ticket detail or form-like layout. It has two states:

1. **Unassigned**: renders a link-style `Assign User` button with a user icon and an `Assigned` caption.
2. **Assigned**: renders the user's avatar, a link-style edit button with a pen icon, the user name, and an `Assigned` caption.
3. **Editing**: renders `Autocomplete` with the current value, user search placeholder, loading state, avatar adornment, and custom option rendering.

Selecting an option calls `onAssign` and immediately exits editing mode. The component does not persist the result itself.

```mermaid
stateDiagram-v2
    [*] --> Unassigned
    [*] --> Assigned
    Unassigned --> Editing: "click Assign User"
    Assigned --> Editing: "click name or edit icon"
    Editing --> Assigned: "select user"
    Editing --> Unassigned: "assign null"
```

### Default Option Rendering

Each autocomplete option is rendered with:

- A round `SquareAvatar` using `imageUrl` and `label` as fallback data.
- A truncated label with the full label available as a title.
- A flexible row layout that keeps the avatar visible while allowing long names to truncate.

When a server-search callback is supplied and a current assignee exists, the current user is passed as `selectedOptions`. This prevents the field from displaying a raw ID when the current user is absent from the latest server response.

## Compact Variant

The compact variant is optimized for dense UI surfaces. It builds picker rows with round small avatars and orders the current assignee first when that user is present in `options`.

Its trigger behaves as follows:

- With an assignee, it renders the current user's avatar and an accessible `Change assignee` label.
- Without an assignee, it renders a user-plus icon and an accessible `Assign user` label.
- Without `onTriggerClick`, the trigger is supplied to `SearchableSelect` and opens the searchable picker.
- With `onTriggerClick`, the component renders only the plain trigger button and calls the host callback instead of opening a dropdown.

The intercepted trigger prevents the default event and stops propagation. This is important when the compact control is placed inside a clickable board card or link-like surface.

### Compact Selection Semantics

Selecting the already-selected user is treated as an unassign action:

```mermaid
flowchart TD
    Open["Open Compact Picker"] --> Pick["Select User"]
    Pick --> Same["Selected ID equals current ID?"]
    Same -->|"Yes"| Clear["Call onAssign(null)"]
    Same -->|"No"| Assign["Call onAssign(user ID)"]
    Clear --> Close["Picker closes or resets search"]
    Assign --> Close
```

This toggle behavior exists only in the compact selection handler. The host should treat `null` as an explicit request to clear the assignment.

## Search Behavior

Ui Assignee Dropdown supports two search modes, determined by whether `onSearchChange` is supplied.

### Local Option Mode

When `onSearchChange` is absent, the underlying picker receives the supplied `options` and is responsible for its normal local filtering behavior. The dropdown remains a controlled view of `currentAssignee` through the `value` passed to the picker.

### Server Search Mode

When `onSearchChange` is present:

1. The picker reports its raw query on each keystroke.
2. The host may debounce the query and request a new option page.
3. The host replaces `options` with the server response.
4. The current assignee remains renderable from `currentAssignee`, even if it is not in the current response.
5. When the picker resets, closes, or clears its query after a pick, it reports an empty string so the host can restore its unfiltered first page.
6. While `isLoading` is true, the picker keeps the previous rows visible according to the underlying picker behavior.

```mermaid
sequenceDiagram
    participant User
    participant Picker as "Picker"
    participant Host as "Host Search Adapter"
    participant Service as "User Search Service"
    User->>Picker: "Type query"
    Picker->>Host: "onSearchChange(query)"
    Host->>Service: "Fetch matching users"
    Service-->>Host: "Return option rows"
    Host-->>Picker: "Render updated options"
    Picker-->>User: "Show rows and loading state"
    User->>Picker: "Close or select"
    Picker->>Host: "onSearchChange('')"
    Host->>Service: "Restore first page"
```

The component does not debounce, fetch, cache, or merge server results. Those policies belong to the caller.

## Deleted Assignee Handling

A deleted current assignee is still displayed rather than silently removed from the UI. When `currentAssignee.deleted` is true:

- `DeletedUserAvatar` replaces the normal avatar.
- The accessible label identifies the entry as a deleted user and uses the name or ID.
- The default assigned view renders the name in the error color.
- The assignment remains selectable and editable through the same host callback path.

This allows historical or currently invalid assignments to remain understandable while the host decides whether reassignment is required.

## Interaction Contract

The component is controlled by the host in the following sense:

- The host owns `currentAssignee`.
- The host owns the available `options`.
- The component reports user intent through `onAssign`.
- The host updates `currentAssignee` after applying its persistence and business rules.
- The component reflects the new value on the next render.

```mermaid
flowchart LR
    State["Host Assignment State"] -->|"currentAssignee"| View["Ui Assignee Dropdown"]
    Options["Host Option State"] -->|"options and isLoading"| View
    View -->|"onAssign(user ID or null)"| Update["Host Update Handler"]
    Update --> Persist["Host Persistence and Policy"]
    Persist --> State
    Query["User Query"] -->|"onSearchChange"| Search["Host Search Handler"]
    Search --> Options
```

No success, failure, permission, or optimistic-update policy is implied by the component itself. The `isPending` field is part of the public props contract but is not currently consumed by the implementation, so callers should not assume it disables interaction or changes visual state.

## Accessibility And Resilience

The implementation includes several accessibility and layout safeguards:

- Compact triggers expose explicit labels for changing or assigning a user.
- Deleted-user avatars expose an accessible deleted-user label.
- Avatar `alt` text and fallback labels are derived from the user display name.
- Long user names truncate in constrained layouts while preserving a title for inspection.
- Compact intercepted triggers prevent accidental navigation and event bubbling from parent card surfaces.
- Current-assignee rendering does not depend on the current search result containing that user.
- The default picker uses an avatar adornment to preserve context while editing.

The underlying picker components remain responsible for keyboard navigation, popup behavior, focus management, and their own option-list semantics.

## Integration Guidance

A host integrating the component should:

1. Provide stable user IDs in both `currentAssignee.id` and each option's `value`.
2. Keep `currentAssignee.name` and `avatarSrc` synchronized with the selected user when the assignment succeeds.
3. Implement `onAssign` as the boundary for authorization, persistence, error handling, and cache updates.
4. Pass `isLoading` while options are being fetched or refreshed.
5. Use `onSearchChange` only when the host owns server-side filtering, and debounce requests in the host.
6. Handle the empty search query by restoring the initial unfiltered result set.
7. Use `onTriggerClick` for a compact confirmation or takeover flow when the trigger must not open the normal picker.
8. Treat `null` as an explicit unassignment request.
9. Preserve deleted current assignees in the displayed state until the host intentionally changes the assignment.

## Data And Control Flow Summary

The complete lifecycle is intentionally one-directional: input state enters through props, the component renders the appropriate view, and user actions leave through callbacks.

```mermaid
flowchart TD
    Input["Current Assignee and Options"] --> Branch["Choose Default or Compact Variant"]
    Branch --> Render["Render Avatar, Button, or Picker"]
    Render --> Interaction["User Opens, Searches, or Selects"]
    Interaction --> SearchEvent["Optional Search Callback"]
    Interaction --> AssignEvent["Assignment Callback"]
    SearchEvent --> HostSearch["Host Loads and Replaces Options"]
    AssignEvent --> HostAssign["Host Persists or Rejects Change"]
    HostSearch --> Input
    HostAssign --> Input
```

## Maintenance Considerations

Changes to this module should preserve the distinction between reusable UI behavior and host-owned business logic. In particular:

- Keep data fetching and product-specific rules outside the component.
- Preserve the `string | null` assignment contract.
- Keep server-search behavior compatible with an empty-query reset.
- Avoid assuming that the current assignee appears in every option response.
- Maintain the compact trigger interception behavior for nested clickable surfaces.
- Update accessible labels when changing trigger semantics or deleted-user presentation.
- Revisit the unused `isPending` prop deliberately before changing the public contract, because consumers may already pass it.
