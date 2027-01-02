# Types Permissions

The Types Permissions module defines the shared TypeScript contracts for policy-based tool authorization in OpenFrame's frontend library. It models approval levels, permission categories, individual command policies, and the callback interface used by the policy-configuration panel.

The module is intentionally presentation-light: categories and policies are data structures, while expansion state, bulk-selection presentation, loading placeholders, and visual rendering remain responsibilities of the consuming panel.

## Module Scope

The Types Permissions module is implemented in `openframe-frontend-core/src/types/permissions.ts` and publishes three primary interfaces:

- `PermissionPolicy` describes one command or tool policy.
- `PermissionCategory` groups related policies and may provide a leading icon.
- `PolicyConfigurationPanelProps` defines the inputs and mutation callbacks for a policy configuration panel.

The file also defines the `ApprovalLevel` union used by policy records and change callbacks. `PermissionPolicy.toolName` reuses the frontend library's `ToolType` type from `./tool.types`, keeping tool identity consistent with the rest of the frontend contracts.

## Architecture Overview

Types Permissions sits at the boundary between authorization data and interactive configuration UI. A host supplies categorized policies and receives explicit callbacks when a single policy or an entire category changes.

```mermaid
flowchart LR
    Host["Feature Host"] -->|"categories and edit state"| Panel["Policy Configuration Panel"]
    Panel -->|"renders"| Category["Permission Category"]
    Category -->|"contains"| Policy["Permission Policy"]
    Policy -->|"uses"| Approval["Approval Level"]
    Panel -->|"single-policy callback"| Host
    Panel -->|"category bulk callback"| Host
    Policy -->|"tool identity"| Tool["Tool Type"]
```

The module does not perform authorization checks, persist changes, fetch policies, or decide which approval level is correct. Those behaviors belong to the host application and the panel implementation.

## Core Type Model

### Approval Level

`ApprovalLevel` is a closed set of four policy outcomes:

| Value | Meaning | Typical UI interpretation |
| --- | --- | --- |
| `ALLOW` | Permit the operation without an additional approval step. | The operation is immediately permitted. |
| `ASK_USER` | Require approval from the end user. | The user is prompted before execution. |
| `ASK_TECHNICIAN` | Require approval from a technician. | A technician must authorize the operation. |
| `DENY` | Reject the operation. | The operation is blocked. |

Because the type is a string-literal union, consumers can use exhaustive handling in TypeScript and avoid accepting arbitrary policy states.

### Permission Policy

`PermissionPolicy` is the atomic policy record:

| Property | Type | Role |
| --- | --- | --- |
| `id` | `string` | Stable identifier used by policy-change callbacks. |
| `name` | `string` | Human-readable policy name. |
| `naturalKey` | `string` | Natural or domain-level identifier for the policy. |
| `commandPattern` | `string` | Pattern describing the command or operation governed by the policy. |
| `toolName` | `ToolType` | Tool associated with the command. |
| `approvalLevel` | `ApprovalLevel` | Current authorization outcome. |

The separation between `id`, `naturalKey`, and `commandPattern` allows the UI to use a stable record identifier while displaying and describing the governed operation independently.

### Permission Category

`PermissionCategory` groups policies that are configured together:

| Property | Type | Role |
| --- | --- | --- |
| `id` | `string` | Category identifier passed to category-level callbacks. |
| `name` | `string` | Display name for the category. |
| `icon` | `ReactNode`, optional | Optional leading icon. The panel may fall back to a shield when absent. |
| `policies` | `PermissionPolicy[]` | Policies belonging to the category. |

The interface contains only category data. Expansion state and bulk-selection display state are explicitly owned by `PolicyConfigurationPanel`, which prevents transient UI state from becoming part of the shared data contract.

### Policy Configuration Panel Props

`PolicyConfigurationPanelProps` describes the panel's public integration surface:

| Property | Type | Required | Role |
| --- | --- | --- | --- |
| `categories` | `PermissionCategory[]` | Yes | Categories and policies to display. |
| `editMode` | `boolean` | Yes | Indicates whether the panel should expose editing behavior. |
| `onPolicyPermissionChange` | `(categoryId, policyId, level) => void` | Yes | Receives a single-policy approval-level change. |
| `onCategoryPermissionChange` | `(categoryId, level) => void` | Yes | Receives a bulk approval-level change for one category. |
| `loading` | `boolean`, optional | No | Indicates that policy data is still being read. |
| `skeletonCount` | `number`, optional | No | Number of collapsed loading rows when no categories are supplied. |
| `className` | `string`, optional | No | Styling hook for the panel container. |

The callback signatures deliberately include both the category identifier and policy identifier where needed. This lets a host update normalized or nested state without requiring the panel to own persistence or state management.

## Data Relationships

The relationships between the contracts are hierarchical:

```mermaid
classDiagram
    class PermissionCategory {
        +string id
        +string name
        +ReactNode icon
        +PermissionPolicy[] policies
    }
    class PermissionPolicy {
        +string id
        +string name
        +string naturalKey
        +string commandPattern
        +ToolType toolName
        +ApprovalLevel approvalLevel
    }
    class PolicyConfigurationPanelProps {
        +PermissionCategory[] categories
        +boolean editMode
        +boolean loading
        +number skeletonCount
        +string className
        +onPolicyPermissionChange()
        +onCategoryPermissionChange()
    }
    PermissionCategory "1" o-- "many" PermissionPolicy
    PolicyConfigurationPanelProps "1" --> "many" PermissionCategory
    PermissionPolicy --> ApprovalLevel
```

A category owns a collection of policies, while panel props own the collection of categories and the operations that can change policy state. `ApprovalLevel` is a shared value type rather than an entity with its own lifecycle.

## Interaction Flow

### Single-Policy Change

When an operator changes one policy, the panel should identify both the containing category and the selected policy, then emit the new approval level through `onPolicyPermissionChange`.

```mermaid
sequenceDiagram
    participant Host as Feature Host
    participant Panel as Policy Panel
    participant Policy as Permission Policy

    Host->>Panel: Provide categories and editMode
    Panel->>Policy: Display current approvalLevel
    Panel->>Panel: User selects a new ApprovalLevel
    Panel-->>Host: onPolicyPermissionChange(categoryId, policyId, level)
    Host->>Host: Update source state or persist change
    Host-->>Panel: Provide updated categories
```

The callback is an event boundary. The panel does not receive a setter, repository, or persistence client, so the host remains responsible for deciding whether changes are optimistic, validated, batched, or persisted immediately.

### Category Bulk Change

A category-level action applies one approval level to all policies in the selected category:

```mermaid
flowchart TD
    Start["Operator chooses a category action"] --> Check{"Is edit mode enabled?"}
    Check -->|"No"| ReadOnly["Keep policy configuration read-only"]
    Check -->|"Yes"| Select["Select an Approval Level"]
    Select --> Emit["Emit categoryId and level"]
    Emit --> Host["Host updates category policies"]
    Host --> Refresh["Panel receives refreshed categories"]
```

The callback communicates the intended category operation; it does not prescribe how the host applies that operation to individual policies.

## Loading Behavior

The `loading` and `skeletonCount` props support a stable loading presentation while policy data is being read.

- With categories available, the panel can draw each category in a collapsed loading state while retaining the category name supplied by the host.
- Without categories, the panel can draw `skeletonCount` placeholder rows.
- When `skeletonCount` is omitted, the panel uses its internal `POLICY_CONFIGURATION_PANEL_SKELETON_CATEGORIES` default.
- The type contract does not define the numeric default; that implementation detail belongs to the panel.

```mermaid
stateDiagram-v2
    [*] --> Loading
    Loading --> LoadingWithCategories: categories supplied
    Loading --> LoadingWithoutCategories: no categories supplied
    LoadingWithCategories --> Ready: policy data available
    LoadingWithoutCategories --> Ready: policy data available
    Ready --> Editing: editMode enabled
    Ready --> ReadOnly: editMode disabled
    Editing --> Ready: editMode disabled
```

Loading is a rendering concern. It does not change the shape of `PermissionCategory` or `PermissionPolicy` and does not introduce partial policy records.

## Integration Contract

A host integrating the panel typically follows this responsibility split:

| Responsibility | Types Permissions contract | Host or panel implementation |
| --- | --- | --- |
| Describe categories and policies | `PermissionCategory`, `PermissionPolicy` | Host constructs or fetches data. |
| Represent approval outcomes | `ApprovalLevel` | Both sides consume the constrained values. |
| Render policy configuration | `PolicyConfigurationPanelProps` | Panel implementation. |
| Decide whether editing is allowed | `editMode` | Host supplies the mode. |
| React to a policy change | `onPolicyPermissionChange` | Host validates, updates, or persists. |
| Apply a category-wide change | `onCategoryPermissionChange` | Host performs the bulk update. |
| Render loading placeholders | `loading`, `skeletonCount` | Panel controls presentation. |
| Style the panel | `className` | Host supplies styling context. |

This separation keeps the shared types reusable across different panel implementations and host state-management strategies.

## Usage Pattern

The following example shows the shape of a host-side integration. It is illustrative and does not prescribe a state-management library or persistence mechanism.

```typescript
import type {
  PermissionCategory,
  PolicyConfigurationPanelProps,
} from './types/permissions';

const categories: PermissionCategory[] = [
  {
    id: 'device-operations',
    name: 'Device Operations',
    policies: [
      {
        id: 'restart-device',
        name: 'Restart Device',
        naturalKey: 'device.restart',
        commandPattern: 'device.restart',
        toolName: deviceTool,
        approvalLevel: 'ASK_TECHNICIAN',
      },
    ],
  },
];

const panelProps: PolicyConfigurationPanelProps = {
  categories,
  editMode: true,
  onPolicyPermissionChange: (categoryId, policyId, level) => {
    updatePolicy(categoryId, policyId, level);
  },
  onCategoryPermissionChange: (categoryId, level) => {
    updateCategoryPolicies(categoryId, level);
  },
};
```

In production code, `deviceTool` must be a valid value from the imported `ToolType`, and `updatePolicy` and `updateCategoryPolicies` are host-defined operations.

## Design Considerations

### Stable Identifiers

Use `PermissionPolicy.id` for callback targeting. `naturalKey` and `commandPattern` describe domain identity and behavior, but the callback contract explicitly identifies the policy by `id`.

### Immutable Updates

The interfaces do not require mutation. Hosts should generally create updated category and policy values and pass them back to the panel, which makes the data flow predictable for React rendering.

### Edit Mode

`editMode` is a presentation and interaction boundary, not an authorization decision. Disabling editing should prevent configuration changes in the panel, but the host and backend remain responsible for enforcing permissions.

### Optional Icons

`icon` accepts `ReactNode`, allowing callers to provide an existing icon component, an accessible wrapper, or another renderable node. Consumers should preserve the documented shield fallback when no icon is supplied.

### Loading and Empty Data

A loading panel may receive an empty category list. The optional `skeletonCount` exists specifically to make that state deterministic without fabricating `PermissionCategory` or `PermissionPolicy` values.

## Boundaries and Non-Responsibilities

Types Permissions does not define:

- Backend authorization semantics or enforcement.
- The persistence format for policies.
- API requests, caching, or synchronization.
- The implementation of `PolicyConfigurationPanel`.
- The set of available tools beyond the imported `ToolType` contract.
- Validation rules for `commandPattern` or `naturalKey`.
- Accessibility behavior for icons or rendered controls.

These boundaries are important because the module is a shared type layer, not an authorization engine.

## Source Reference

The verified implementation is available in [`permissions.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/permissions.ts).

The module is distributed as part of the `@flamingo-stack/openframe-frontend-core` package. Its contracts can therefore be consumed by frontend applications without coupling those applications to the panel's internal rendering or state-management implementation.
