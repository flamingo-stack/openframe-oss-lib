# Changelog Sections Manager

The Changelog Sections Manager is a client-side React component in the OpenFrame frontend core library. It presents a unified changelog editor with four independently managed sections: features added, bugs fixed, improvements, and breaking changes.

The component is intentionally focused on composition and layout. It receives each section's entries and change handlers from its parent, then delegates item-level editing and expansion behavior to the imported `ChangelogManager` component.

Source: [Changelog Sections Manager implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/changelog-sections-manager.tsx)

## Purpose and Scope

Changelog Sections Manager provides a consistent editing surface for release notes. It is responsible for:

- Grouping four changelog categories under one `Changelog` heading.
- Rendering one `ChangelogManager` instance per category.
- Passing the current entries to the corresponding child manager.
- Routing child updates to category-specific callbacks supplied by the parent.
- Applying the shared card, border, spacing, and typography styles.
- Propagating the `expandAll` state to every category manager.

It does not own changelog data, persist changes, enrich entries, validate release content, or communicate with an API. Those concerns remain with the parent component and the lower-level `ChangelogManager` implementation.

## Architecture Overview

```mermaid
flowchart TD
    Parent["Release Editor Parent"] --> Props["ChangelogSectionsManagerProps"]
    Props --> Sections["Changelog Sections Manager"]
    Sections --> Features["Changelog Manager: Features Added"]
    Sections --> Bugs["Changelog Manager: Bugs Fixed"]
    Sections --> Improvements["Changelog Manager: Improvements"]
    Sections --> Breaking["Changelog Manager: Breaking Changes"]
    Features --> FeaturesChange["onFeaturesAddedChange"]
    Bugs --> BugsChange["onBugsFixedChange"]
    Improvements --> ImprovementsChange["onImprovementsChange"]
    Breaking --> BreakingChange["onBreakingChangesChange"]
    FeaturesChange --> Parent
    BugsChange --> Parent
    ImprovementsChange --> Parent
    BreakingChange --> Parent
```

The parent owns the state. Changelog Sections Manager acts as a controlled orchestration layer, while each Changelog Manager handles the interaction for one category.

## Component Structure

The component renders a single outer container with the following structure:

1. A card-like wrapper with vertical spacing, rounded corners, a border, and padding.
2. A `Changelog` heading using the OpenFrame design-system typography and color tokens.
3. A Features Added manager.
4. A Bugs Fixed manager.
5. An Improvements manager.
6. A Breaking Changes manager.

Each category receives the same control pattern:

| Category | Title | Entry source | Change callback |
| --- | --- | --- | --- |
| Features Added | `Features Added` | `featuresAdded` | `onFeaturesAddedChange` |
| Bugs Fixed | `Bugs Fixed` | `bugsFixed` | `onBugsFixedChange` |
| Improvements | `Improvements` | `improvements` | `onImprovementsChange` |
| Breaking Changes | `Breaking Changes` | `breakingChanges` | `onBreakingChangesChange` |

## Public API

The public API is the `ChangelogSectionsManagerProps` interface and the exported `ChangelogSectionsManager` function component.

### Required Properties

| Property | Type | Description |
| --- | --- | --- |
| `featuresAdded` | `ChangelogEntry[]` | Current entries describing newly added features. |
| `bugsFixed` | `ChangelogEntry[]` | Current entries describing resolved defects. |
| `improvements` | `ChangelogEntry[]` | Current entries describing enhancements that are not new features or fixes. |
| `breakingChanges` | `ChangelogEntry[]` | Current entries describing changes that may require consumer action. |
| `onFeaturesAddedChange` | `(entries: ChangelogEntry[]) => void` | Receives the updated Features Added collection. |
| `onBugsFixedChange` | `(entries: ChangelogEntry[]) => void` | Receives the updated Bugs Fixed collection. |
| `onImprovementsChange` | `(entries: ChangelogEntry[]) => void` | Receives the updated Improvements collection. |
| `onBreakingChangesChange` | `(entries: ChangelogEntry[]) => void` | Receives the updated Breaking Changes collection. |

### Optional Properties

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `className` | `string` | `''` | Additional utility classes appended to the outer container. |
| `expandAll` | `boolean` | `false` | Requests that all category managers expand their items. This is useful after AI enrichment populates or updates entries. |

## Data Ownership and Update Flow

Changelog Sections Manager follows a controlled-component pattern. It never modifies an input array directly. Instead, a child Changelog Manager emits a new collection through the callback associated with its category, allowing the parent to update state and pass the resulting values back down.

```mermaid
sequenceDiagram
    participant Parent as Release Editor Parent
    participant Sections as Changelog Sections Manager
    participant Manager as Category Changelog Manager

    Parent->>Sections: Render entries and change callbacks
    Sections->>Manager: Pass category entries and expandAll
    Manager->>Manager: Edit or reorder category entries
    Manager-->>Sections: Invoke category change callback
    Sections-->>Parent: Forward updated ChangelogEntry collection
    Parent->>Sections: Re-render with updated state
```

This design keeps the component predictable and makes it compatible with form state libraries, local React state, draft release workflows, and AI-assisted enrichment flows.

## Expansion Behavior

The `expandAll` property is shared across all four child managers. When it is `true`, every category receives the same value. This allows a parent to reveal all entries after an operation such as AI enrichment without implementing four separate expansion controls.

The component does not synchronize or toggle the value internally. The parent controls the lifecycle of `expandAll`, including when it changes back to `false`.

```mermaid
flowchart TD
    Trigger["AI Enrichment Completes"] --> ParentState["Parent Sets expandAll to true"]
    ParentState --> Sections["Changelog Sections Manager"]
    Sections --> Features["Expand Features Added"]
    Sections --> Bugs["Expand Bugs Fixed"]
    Sections --> Improvements["Expand Improvements"]
    Sections --> Breaking["Expand Breaking Changes"]
```

## Rendering and Styling

The outer element combines fixed layout styles with the caller-provided class name:

- `space-y-6` separates the heading and category managers vertically.
- `rounded-lg` rounds the container corners.
- `border border-ods-border` applies the design-system border treatment.
- `bg-ods-card` supplies the card background.
- `p-6` provides internal spacing.
- The optional `className` is appended last, allowing callers to add or override utility classes according to the project's styling conventions.

The heading uses `text-ods-text-primary text-h5`, which keeps the component aligned with the OpenFrame design system rather than hard-coding a visual style.

## Dependency Relationships

```mermaid
flowchart LR
    ReleaseEntry["ChangelogEntry Type"] --> Props["ChangelogSectionsManagerProps"]
    Props --> Component["Changelog Sections Manager"]
    Child["ChangelogManager"] --> Component
    Component --> FeatureManager["Features Added Manager"]
    Component --> BugManager["Bugs Fixed Manager"]
    Component --> ImprovementManager["Improvements Manager"]
    Component --> BreakingManager["Breaking Changes Manager"]
```

The component has two direct code dependencies:

- `ChangelogEntry`, imported as a type from the product-release types module, defines the entry shape used by all four arrays and callbacks.
- `ChangelogManager`, imported from the neighboring changelog manager feature, supplies the category-level editing behavior.

The supplied module tree identifies Changelog Management as a related feature under the same feature area. Changelog Sections Manager adds the multi-section composition layer, while the lower-level manager remains responsible for the behavior of an individual section.

## Lifecycle and Interaction States

| State | Behavior |
| --- | --- |
| Initial render | The component renders all four sections using the arrays provided by the parent. |
| User edits a category | The corresponding child manager calls only its category-specific callback. |
| Parent accepts an update | The parent re-renders the component with the updated array. |
| `expandAll` is `false` | Child managers receive the default collapsed or manager-controlled behavior. |
| `expandAll` is `true` | All child managers receive the expansion request. |
| `className` is omitted | The component uses only its built-in layout and design-system classes. |
| `className` is provided | The custom classes are appended to the outer container. |
| A category is empty | The empty array is passed through unchanged to that category manager; empty-state behavior is delegated to the child manager. |

## Design Characteristics

### Controlled State

The component is stateless with respect to changelog content. This avoids duplicated state and ensures that the parent remains the single source of truth for the release draft.

### Category Isolation

Each category has its own array and callback. A change in Bugs Fixed cannot accidentally update Features Added unless the parent deliberately wires the callbacks incorrectly.

### Uniform Child Configuration

All category managers receive `expandAll`. This creates consistent behavior across sections and keeps the composition code easy to extend or review.

### Presentation Composition

The component centralizes the layout and category titles without duplicating item-editing logic. Changes to individual entry behavior belong in Changelog Manager; changes to section composition belong here.

## Extension Guidelines

When adding another changelog category:

1. Add a `ChangelogEntry[]` property to `ChangelogSectionsManagerProps`.
2. Add a category-specific change callback.
3. Destructure both values in `ChangelogSectionsManager`.
4. Render another `ChangelogManager` with a user-facing title.
5. Pass through `expandAll`.
6. Update parent form state and any release serialization that supplies the new category.

When changing the entry model, update the shared `ChangelogEntry` definition and verify the lower-level Changelog Manager remains compatible. Do not add persistence or API calls to this component; keep those responsibilities at the parent or service boundary.

## Testing Considerations

Tests for Changelog Sections Manager should focus on composition and prop wiring rather than duplicating the child manager's behavior. Useful checks include:

- The `Changelog` heading is rendered.
- All four category titles are rendered.
- Each category receives its matching entries array.
- Each category receives its matching callback.
- `expandAll` is passed consistently to every category manager.
- The default `className` does not introduce an unexpected value.
- A supplied `className` is present on the outer container.
- Empty category arrays are forwarded without being replaced or mutated.

The parent integration should additionally verify that callback updates are stored and re-rendered as the corresponding category state.

## Operational Boundaries

Changelog Sections Manager has no direct network, storage, authentication, or event-bus responsibilities. It is a reusable frontend composition component. Runtime behavior depends on the parent-provided data and the imported Changelog Manager, so consumers should provide stable callbacks and correctly shaped `ChangelogEntry` values.

## Summary

Changelog Sections Manager provides the release editor's four-part changelog surface. Its architecture is deliberately small: it composes four category managers, forwards controlled data and callbacks, applies shared presentation, and broadcasts the `expandAll` command. This separation keeps release state in the parent, item behavior in Changelog Manager, and section composition in one predictable, reusable component.
