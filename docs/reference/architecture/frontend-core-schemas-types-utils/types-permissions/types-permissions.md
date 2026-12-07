# Types Permissions

The Types Permissions module defines the shared TypeScript contracts for configuring tool-execution permissions in the OpenFrame frontend. It models approval policies, groups policies into categories, and describes the callbacks and presentation options required by a policy-configuration panel.

The module is data-oriented: it does not evaluate commands, persist policy changes, or render the panel itself. Instead, it gives host components a consistent contract for supplying policy data and receiving user-driven approval-level changes.

## Module Location

The implementation is in `openframe-frontend-core/src/types/permissions.ts` and is published as part of the `@flamingo-stack/openframe-frontend-core` package. The module contains three exported interfaces and one supporting string-literal type:

- `ApprovalLevel` — the allowed decision states for a policy.
- `PermissionPolicy` — one executable-tool permission rule.
- `PermissionCategory` — a named group of related policies.
- `PolicyConfigurationPanelProps` — the integration contract for a policy editor or viewer.

## Architectural Role

Types Permissions sits between permission data supplied by an application and the UI component that displays or edits that data. The host owns policy state and persistence, while the panel receives a snapshot and reports user intent through typed callbacks.

```mermaid
flowchart LR
    Host["Host Application"] -->|"categories and edit mode"| Contracts["Types Permissions Contracts"]
    Contracts -->|"PolicyConfigurationPanelProps"| Panel["Policy Configuration Panel"]
    Panel -->|"single policy change"| Host
    Panel -->|"category bulk change"| Host
    Host -->|"updated policy snapshot"| Contracts
    ToolTypes["Tool Type Definitions"] -->|"toolName constraint"| Policy["Permission Policy"]
    Contracts --> Policy
```

This separation keeps presentation concerns out of the policy model. For example, `PermissionCategory` contains an optional icon, but it does not contain expansion state or bulk-selection state; those states belong to the panel implementation.

## Core Data Model

### Approval Level

`ApprovalLevel` is a closed union of four values:

| Value | Meaning |
| --- | --- |
| `ALLOW` | Permit the matching tool action without an additional approval step. |
| `ASK_USER` | Require approval from the end user. |
| `ASK_TECHNICIAN` | Require approval from a technician. |
| `DENY` | Reject the matching tool action. |

The type is intentionally represented as string literals. This makes the values straightforward to serialize while preventing callers from sending unsupported states at compile time.

### Permission Policy

A `PermissionPolicy` describes one rule in the permission catalog.

| Property | Type | Purpose |
| --- | --- | --- |
| `id` | `string` | Stable identifier used by UI callbacks and state updates. |
| `name` | `string` | Human-readable policy name. |
| `naturalKey` | `string` | Domain-level key suitable for identifying a policy independently of its display name. |
| `commandPattern` | `string` | Pattern describing the command or action matched by the policy. |
| `toolName` | `ToolType` | Tool family to which the policy applies. |
| `approvalLevel` | `ApprovalLevel` | Current decision applied to matching actions. |

The `id` is the identity used by `onPolicyPermissionChange`. `naturalKey` is a separate domain identifier and should not be assumed to be interchangeable with `id`.

```mermaid
classDiagram
    class PermissionPolicy {
        +string id
        +string name
        +string naturalKey
        +string commandPattern
        +ToolType toolName
        +ApprovalLevel approvalLevel
    }

    class PermissionCategory {
        +string id
        +string name
        +ReactNode icon
        +PermissionPolicy[] policies
    }

    PermissionCategory "1" --> "many" PermissionPolicy : groups
    PermissionPolicy --> ToolType : identifies tool
    PermissionPolicy --> ApprovalLevel : uses
```

### Permission Category

A `PermissionCategory` groups related policies for display and bulk operations.

- `id` identifies the category in `onCategoryPermissionChange`.
- `name` is the category label shown to users.
- `icon` is optional presentation data. The panel may use a shield fallback when no icon is provided.
- `policies` contains the category's individual policy rules.

The category is deliberately a pure data structure. Expansion state and bulk-selection display state are owned by `PolicyConfigurationPanel` rather than persisted in this type.

### Policy Configuration Panel Props

`PolicyConfigurationPanelProps` defines the boundary between the shared contracts and a panel implementation.

| Property | Type | Required | Purpose |
| --- | --- | --- | --- |
| `categories` | `PermissionCategory[]` | Yes | Policy groups rendered by the panel. |
| `editMode` | `boolean` | Yes | Indicates whether the panel should support editing. |
| `onPolicyPermissionChange` | `(categoryId, policyId, level) => void` | Yes | Receives a change to one policy. |
| `onCategoryPermissionChange` | `(categoryId, level) => void` | Yes | Receives a bulk change for every policy in a category. |
| `loading` | `boolean` | No | Indicates that policies are still being read. |
| `skeletonCount` | `number` | No | Number of collapsed loading rows when no categories are available. |
| `className` | `string` | No | Optional styling hook for the panel root. |

The callback signatures make the update scope explicit. A single-policy event includes both category and policy identifiers, while a category event includes only the category identifier because it applies to all policies in that category.

## Component Interaction

```mermaid
sequenceDiagram
    participant Host as Host Application
    participant Panel as Policy Configuration Panel
    participant Store as Policy State or API Adapter

    Host->>Panel: Pass categories, editMode, and loading state
    Panel->>Panel: Render category rows and policy controls
    Panel-->>Host: onPolicyPermissionChange(categoryId, policyId, level)
    Host->>Store: Validate and persist one policy update
    Store-->>Host: Return updated policy data
    Host->>Panel: Pass refreshed categories
    Panel-->>Host: onCategoryPermissionChange(categoryId, level)
    Host->>Store: Apply level to every policy in category
    Store-->>Host: Return refreshed category data
    Host->>Panel: Pass refreshed categories
```

The callbacks are notifications, not persistence implementations. A host can update local state, call an API, enqueue a command, or combine those approaches. The contract does not prescribe error handling or optimistic-update behavior.

## Data And Event Flow

A typical update flow uses the identifiers in the following order:

```mermaid
flowchart TD
    Input["Policy Configuration Input"] --> Category["Permission Category"]
    Category --> Policy["Permission Policy"]
    Policy --> Decision["Approval Level"]
    Decision --> Single["Single Policy Callback"]
    Decision --> Bulk["Category Callback"]
    Single --> HostState["Host-Owned State"]
    Bulk --> HostState
    HostState --> Refresh["Updated Category Snapshot"]
    Refresh --> Input
```

### Single Policy Changes

When a user changes one policy, the panel should invoke:

```typescript
onPolicyPermissionChange(categoryId, policyId, level)
```

The host can locate the category by `categoryId`, locate the policy by `policyId`, and replace only that policy's `approvalLevel` with `level`.

### Category-Level Changes

When a user applies one approval level to a category, the panel should invoke:

```typescript
onCategoryPermissionChange(categoryId, level)
```

The host is responsible for applying `level` to every policy in the identified category. This design avoids sending a large policy array through the callback and keeps the bulk operation atomic from the panel's perspective.

## Loading Behavior

The optional loading fields describe a predictable skeleton state:

1. When `loading` is true, categories are drawn collapsed.
2. A category name is shown as real text when the host has supplied it; otherwise, the panel shows a placeholder bar.
3. The category configuration count is shown as a placeholder bar.
4. When the host supplies no categories, `skeletonCount` controls how many collapsed rows are drawn.
5. If `skeletonCount` is omitted, the panel uses its `POLICY_CONFIGURATION_PANEL_SKELETON_CATEGORIES` default.

The type does not expose a skeleton constant or loading-item model. It only exposes the input needed by the panel to select its loading presentation.

## Edit Mode And Presentation Boundaries

`editMode` is a presentation capability flag. The contract does not define how a panel looks in read-only mode, but it allows the implementation to distinguish between viewing policy values and exposing controls that can trigger callbacks.

The following concerns remain outside the module's data contracts:

- Authorization to enter edit mode.
- Server-side enforcement of a policy.
- Validation of `commandPattern` syntax.
- Persistence, retries, and conflict resolution.
- Notification of success or failure after a callback.
- Expansion state for categories.
- Derived counts or bulk-selection indicators.

These boundaries are important because a UI callback should not be treated as proof that a permission change was accepted by the backend.

## Integration Guidelines

### Build A Policy Snapshot

Provide stable identifiers and preserve the current approval level in each policy. Keep display names separate from `naturalKey` values so renaming a label does not silently change domain identity.

```typescript
const categories: PermissionCategory[] = [
  {
    id: 'device-management',
    name: 'Device Management',
    policies: [
      {
        id: 'restart-device',
        name: 'Restart Device',
        naturalKey: 'device.restart',
        commandPattern: 'device.restart(*)',
        toolName: restartTool,
        approvalLevel: 'ASK_TECHNICIAN',
      },
    ],
  },
];
```

The concrete `restartTool` value must be a member of the imported `ToolType` definition. The permissions module does not widen that constraint to arbitrary strings.

### Apply A Single Update

Use both identifiers supplied by the callback and update only the targeted policy. Do not use the policy display name as the lookup key unless the application has separately guaranteed its uniqueness.

```typescript
const handlePolicyPermissionChange = (
  categoryId: string,
  policyId: string,
  level: ApprovalLevel,
) => {
  updateCategory(categoryId, (category) => ({
    ...category,
    policies: category.policies.map((policy) =>
      policy.id === policyId
        ? { ...policy, approvalLevel: level }
        : policy,
    ),
  }));
};
```

### Apply A Bulk Update

Apply the received level to every policy in the identified category, then persist or submit the resulting category according to the host application's state-management strategy.

```typescript
const handleCategoryPermissionChange = (
  categoryId: string,
  level: ApprovalLevel,
) => {
  updateCategory(categoryId, (category) => ({
    ...category,
    policies: category.policies.map((policy) => ({
      ...policy,
      approvalLevel: level,
    })),
  }));
};
```

### Handle Loading Explicitly

Pass `loading: true` while the policy snapshot is incomplete. If categories are not yet available, provide `skeletonCount` when the host needs a row count different from the panel default. Once data is available, pass the real categories and set `loading` to false.

## Validation And Safety Considerations

The frontend model communicates intended approval levels, but security enforcement must occur at the execution boundary. A backend or tool runner should independently verify at least the following:

- The caller is authorized to modify the requested category or policy.
- The policy identifier belongs to the stated category.
- The requested approval level is one of the four supported values.
- The command matches the intended `commandPattern` semantics.
- The selected `toolName` is valid for the executing tool.
- A `DENY` decision cannot be bypassed by a client-side state change.

Treat `commandPattern` as data requiring domain-specific validation. This module specifies its transport shape but does not define whether the pattern is a glob, regular expression, command template, or another matching language.

## Dependency And Publication Context

The module depends on two type-only imports:

- `ReactNode` from React, for the optional category icon.
- `ToolType` from the sibling `tool.types` definition, for the policy's tool-family constraint.

Because the imports are type-only, they do not add runtime initialization work to the permissions module. The contracts are distributed with `@flamingo-stack/openframe-frontend-core` version `0.0.108` in the published artifact inventory for this repository.

```mermaid
flowchart LR
    React["React Type Definitions"] -->|"ReactNode"| Permissions["Types Permissions"]
    ToolModule["Tool Type Definitions"] -->|"ToolType"| Permissions
    Permissions -->|"Permission Contracts"| Frontend["Frontend Consumers"]
    Frontend -->|"callbacks and state"| Services["Application State or API Layer"]
```

## Operational Checklist

When integrating a policy configuration panel, verify that:

- Every category has a stable `id`.
- Every policy has a stable `id` unique within its category.
- `naturalKey` is treated as a domain key rather than a display label.
- Every `toolName` is a valid `ToolType` value.
- Callback handlers use the supplied category and policy identifiers.
- Bulk changes update all policies in the selected category.
- `loading` is true until the host has a usable policy snapshot.
- Server-side authorization and enforcement do not rely solely on frontend state.
- Read-only and edit behavior are consistent with `editMode`.

## Summary

Types Permissions is the shared contract layer for tool approval configuration. `PermissionPolicy` defines an individual rule, `PermissionCategory` groups rules for presentation and bulk actions, and `PolicyConfigurationPanelProps` defines how a panel receives state and emits user intent. The module intentionally leaves persistence, enforcement, and presentation state to its consumers, allowing the same contracts to support different frontend screens and host application architectures.
