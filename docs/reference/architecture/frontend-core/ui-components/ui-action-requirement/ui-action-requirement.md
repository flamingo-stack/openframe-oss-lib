# Ui Action Requirement

The Ui Action Requirement module provides a small, host-driven policy layer for frontend actions. It does not determine whether a person has permission, a subscription plan, or the required record state. Instead, the host supplies that decision as an `ActionRequirement`, and the module converts an unmet decision into a consistent disabled-action presentation.

The module is part of the `@flamingo-stack/openframe-frontend-core` package and is implemented in [`action-requirement.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/action-requirement.ts). The package is published by OpenFrame OSS Library as `@flamingo-stack/openframe-frontend-core`.

## Purpose And Scope

Ui Action Requirement standardizes how actions communicate that they cannot currently be used:

- A met requirement leaves the action unchanged.
- An unmet requirement disables the action.
- The unmet reason replaces the action description so the user sees what must change.
- A parent requirement propagates to submenu items and secondary icon actions.
- The first unmet requirement wins when multiple requirements are evaluated.
- Requirement evaluation remains outside the library, allowing each host application to use its own authorization, plan, or record-state model.

The module is presentation-oriented. It does not call an authorization service, inspect user state, mutate the original object, or execute the action.

## Architecture Overview

The implementation has two layers: a requirement value object and pure transformation helpers. Consumers construct action data, attach optional requirements, and pass the data through the helper or a higher-level menu component.

```mermaid
flowchart LR
    Host["Host Application"] --> Decision["Host Requirement Decision"]
    Decision --> Requirement["ActionRequirement"]
    Requirement --> Resolver["unmetRequirement"]
    Resolver --> Transformer["applyItemRequirement"]
    Transformer --> Menu["Action Or Menu Renderer"]
    Menu --> User["Disabled State And Reason"]
```

### Module Boundaries

| Boundary | Responsibility |
| --- | --- |
| Host application | Determines whether a person may run an action and provides a user-facing reason when not. |
| `ActionRequirement` | Carries the `met` decision and the explanatory `reason`. |
| `unmetRequirement` | Finds the nearest unmet requirement in evaluation order. |
| `applyItemRequirement` | Applies the selected requirement to a menu item and recursively propagates it. |
| UI renderer | Draws the resulting item. Rendering and interaction behavior belong to the consuming component. |

The module is located under the frontend core UI components. The broader frontend core package contains related action and menu primitives, but Ui Action Requirement only owns requirement representation and application.

## Core Types And Functions

### `ActionRequirement`

`ActionRequirement` is a public interface with two fields:

| Field | Type | Meaning |
| --- | --- | --- |
| `met` | `boolean` | Whether the person may run the action. |
| `reason` | `string` | A short, actionable explanation shown only when `met` is `false`. |

A host should provide reasons that identify the missing condition, such as `Needs Manage on Devices`. The reason is presentation content, not an exception or diagnostic payload.

### `RequirableItem`

`RequirableItem` is the internal structural contract accepted by `applyItemRequirement`. An item may contain:

| Field | Type | Purpose |
| --- | --- | --- |
| `disabled` | `boolean` | Existing disabled state that can be overridden to enforce an unmet requirement. |
| `description` | `string` | Supporting text shown for the item when no unmet requirement replaces it. |
| `requires` | `ActionRequirement` | The item's own requirement. |
| `submenu` | `RequirableItem[]` | Nested rows that inherit an unmet parent requirement. |
| `iconAction` | `{ disabled?: boolean }` | A second target, such as a split-button or Mingo action, that must be disabled with the primary action. |

The interface is not exported as a standalone public type in the source file, but its shape explains the generic input accepted by `applyItemRequirement`.

### `unmetRequirement`

```typescript
function unmetRequirement(
  ...requirements: Array<ActionRequirement | undefined>
): ActionRequirement | undefined
```

The function scans requirements from left to right and returns the first non-null requirement whose `met` value is `false`. It returns `undefined` when no requirement is provided or all provided requirements are met.

The ordering is significant. `applyItemRequirement` passes an item's own requirement first and an inherited requirement second, so a local unmet reason takes precedence over an inherited one.

### `applyItemRequirement`

```typescript
function applyItemRequirement<T extends RequirableItem>(
  item: T,
  inherited?: ActionRequirement
): T
```

The function applies the effective requirement to an item while preserving the item's type and unrelated fields.

Its behavior is:

1. Evaluate the item's `requires` value before the optional `inherited` value.
2. Recursively process every submenu child, passing the effective unmet requirement as the child's inherited requirement.
3. If a requirement is unmet, return a shallow copy with `disabled: true`.
4. Replace `description` with the unmet requirement's `reason`.
5. If an `iconAction` exists, return a copied `iconAction` with `disabled: true`.
6. Preserve the original item when no change is necessary.
7. If only descendants changed, return a shallow copy containing the updated submenu.

This copy-on-change behavior avoids mutating caller-owned menu definitions and preserves object identity for items that require no transformation.

## Requirement Resolution And Inheritance

Requirement resolution is nearest-first. A child can have its own requirement, while a parent can impose an inherited requirement on an entire submenu.

```mermaid
flowchart TD
    Start["Menu Item"] --> Local["Evaluate Item Requirement"]
    Local --> Parent["Evaluate Inherited Requirement"]
    Parent --> Decision{{"Any Requirement Unmet?"}}
    Decision -->|"No"| Preserve["Preserve Item"]
    Decision -->|"Yes"| Disable["Disable Item"]
    Disable --> Reason["Use Unmet Reason As Description"]
    Disable --> Icon["Disable Secondary Icon Action"]
    Local --> Children["Process Submenu Children"]
    Children --> Inherit["Pass Effective Unmet Requirement"]
```

For example, if a group requires an elevated permission and a child requires a different permission, the child requirement is evaluated first. If the child requirement is met but the group requirement is not, the group reason is applied to the child. If both are unmet, the child's reason is used.

## Transformation Examples

### Met Requirement

A met requirement produces the original item, including its existing description, enabled state, submenu reference, and secondary action.

```typescript
const item = {
  label: 'Edit device',
  description: 'Change device settings',
  requires: { met: true, reason: 'Needs Manage on Devices' },
};

const result = applyItemRequirement(item);
// result is the same item object
```

### Unmet Requirement

An unmet requirement produces a copied item with a disabled state and an actionable explanation.

```typescript
const item = {
  label: 'Edit device',
  description: 'Change device settings',
  requires: { met: false, reason: 'Needs Manage on Devices' },
};

const result = applyItemRequirement(item);
// result.disabled === true
// result.description === 'Needs Manage on Devices'
```

The original `description` is intentionally replaced. A disabled action cannot be used, so the unmet reason is more useful than its normal description.

### Nested Menu And Split Action

```typescript
const item = {
  label: 'Device actions',
  requires: { met: false, reason: 'Needs Manage on Devices' },
  iconAction: { disabled: false },
  submenu: [
    { label: 'Restart device' },
    { label: 'Rename device', requires: { met: true, reason: '' } },
  ],
};

const result = applyItemRequirement(item);
// The parent and both submenu items are disabled.
// The parent description and each child description use the parent reason.
// The secondary icon action is also disabled.
```

A disabled menu row cannot reliably receive pointer events, and phones do not provide hover. For that reason, the module places the reason in the row's secondary line rather than relying on a tooltip for menu items. Button renderers may expose the same reason through a tooltip when their interaction model supports it.

## End-To-End Data Flow

The host owns policy evaluation. Ui Action Requirement only adapts the result for presentation.

```mermaid
sequenceDiagram
    participant Host as Host Application
    participant Resolver as Requirement Resolver
    participant Transformer as Item Transformer
    participant Renderer as UI Renderer
    Host->>Host: Evaluate permission, plan, or record state
    Host->>Resolver: Provide local and inherited requirements
    Resolver-->>Transformer: Return first unmet requirement
    Transformer->>Transformer: Recursively transform submenu items
    Transformer-->>Renderer: Return enabled or disabled item data
    Renderer-->>Host: Draw action and reason
```

## Integration Points

The code graph identifies the following integration patterns:

- `ActionsMenu` calls `applyItemRequirement`, making the helper suitable for menu-wide requirement processing.
- The page action requirement utilities call `unmetRequirement` when adapting requirements for page-level actions.
- Frontend consumers use `ActionRequirement` in customer access, knowledge-base menus, and Mingo action tests.
- Frontend application code calls `unmetRequirement` from customer email, ticket assignment, ticket composition, ticket details, and requirement tooltip flows.
- The module has a focused test file at `openframe-frontend-core/src/components/ui/__tests__/action-requirement.test.tsx`.

These integrations indicate that the module is a shared contract between feature-level policy decisions and reusable UI controls. The host remains responsible for choosing the requirement and wording its reason.

## State And Invariants

The implementation maintains several useful invariants:

- An item with no unmet local or inherited requirement is not disabled by this module.
- An unmet requirement always sets the item's `disabled` field to `true`.
- An unmet requirement always replaces the item's `description` with its reason.
- A parent unmet requirement reaches every descendant in its submenu unless a nearer child requirement is also unmet.
- A secondary `iconAction` cannot remain enabled when its owning item is disabled by an unmet requirement.
- Existing fields are retained through object spread, except for fields intentionally overridden by requirement application.
- Inputs are not mutated.
- Requirement evaluation is deterministic for the same item tree and requirement values.

## Usage Guidance

### Provide Actionable Reasons

Use concise text that tells the person what access or state is missing. Prefer `Needs Manage on Devices` over a generic `Not allowed`.

### Attach Requirements Consistently

A host can attach a requirement to every action, including actions that are normally available. When `met` is `true`, the action is rendered as though no requirement had been supplied.

### Treat The Result As Menu Data

Call `applyItemRequirement` before passing menu data to a renderer. Do not assume that disabling only the top-level item is sufficient, because submenu rows and secondary targets also need to reflect the effective requirement.

### Keep Policy Outside The Library

Do not add permission lookups or product-plan logic to this module. Such logic belongs to the host application or its access layer. This separation keeps the helper reusable across features and avoids coupling UI rendering to a specific authorization backend.

## Testing Considerations

Tests should cover the transformation contract rather than a particular policy provider:

1. No requirement leaves an item unchanged.
2. A met requirement leaves an item unchanged.
3. An unmet requirement disables the item and replaces its description.
4. Local unmet requirements take precedence over inherited unmet requirements.
5. A met local requirement does not cancel an unmet inherited requirement.
6. Unmet requirements propagate through multiple submenu levels.
7. An `iconAction` is disabled with its owning item.
8. Existing unrelated fields remain intact.
9. Unchanged items preserve their object identity.
10. The input tree is not mutated.

The focused test file is part of the same frontend core package and should be updated when the transformation contract changes.

## Package And Ownership

Ui Action Requirement is distributed within the `@flamingo-stack/openframe-frontend-core` npm artifact published by OpenFrame OSS Library. The library publishes version `0.0.108` according to the repository ecosystem record. The OpenFrame OSS Frontend consumes the frontend core artifact, so changes to the exported interface or transformation behavior should be treated as cross-repository API changes.

The source is maintained in the OpenFrame OSS Library repository:

- [Ui Action Requirement source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/action-requirement.ts)
- [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib)

## Summary

Ui Action Requirement is a pure, host-driven adapter between authorization decisions and action presentation. `ActionRequirement` describes the decision, `unmetRequirement` resolves precedence, and `applyItemRequirement` applies the result across menu hierarchies and secondary action targets. The result is predictable disabled-state behavior with an explanation that remains visible in desktop and mobile interaction models.
