# Types Department

The Types Department module defines the shared TypeScript vocabulary for organizational departments in OpenFrame's frontend. It provides the canonical department record, the compact embedded reference used by readers, department rows with profile counts, and the supported count populations.

The module contains two indexed core components, `Department` and `DepartmentSummary`. The source file also defines the supporting `DepartmentRef` and `DepartmentCountPopulation` types used to represent embedded records and count filters.

## Module Purpose

The Types Department module is a contract layer rather than a runtime service. It standardizes the shape of department data exchanged between the frontend, the hub's Google Workspace synchronization, PostgREST-backed readers, profile records, and administration views.

The design establishes several important invariants:

- The `departments` table is the source of truth for department vocabulary.
- Google Workspace organization-chart synchronization creates a row when it encounters a new department name.
- A profile refers to a department through `profiles.department_id`; department names are not stored as free text on profiles.
- Consumers should read department rows or embedded `DepartmentRef` values instead of maintaining a local enum.
- Department pickers should show active rows ordered by `display_order`.
- Department badge colors are represented by a palette key, with the row creation process selecting a color.

## Architecture Overview

The module sits at the boundary between persisted organizational data and typed frontend consumers. The hub owns department population and utility behavior, while the frontend-core package exports the stable TypeScript shapes used by directory, administration, profile, and picker surfaces.

```mermaid
flowchart LR
    GoogleSync["Google Workspace Sync"] --> DepartmentTable["departments Table"]
    DepartmentTable --> HubUtils["Department Utilities"]
    DepartmentTable --> PostgREST["PostgREST Readers"]
    Profiles["profiles Table"] --> PostgREST
    PostgREST --> Department["Department Type"]
    PostgREST --> DepartmentRef["DepartmentRef Type"]
    PostgREST --> DepartmentSummary["DepartmentSummary Type"]
    Department --> Frontend["Frontend Consumers"]
    DepartmentRef --> Frontend
    DepartmentSummary --> Admin["Administration Views"]
```

## Type Inventory

| Type | Role | Typical Shape |
| --- | --- | --- |
| `Department` | Full canonical department record | Persisted department row |
| `DepartmentRef` | Compact embedded department reference | Selected fields from an embedded relation |
| `DepartmentSummary` | Department row plus profile count | Administrative list and count response |
| `DepartmentCountPopulation` | Allowlisted count scope | `'directory'` or `'scored'` |

## Department

`Department` is the complete representation of a department row. It mirrors the canonical department vocabulary and carries the fields required for display, hierarchy, ordering, activation, and visual identification.

```typescript
export interface Department {
  id: string;
  name: string;
  slug: string;
  description?: string | null;
  parent_department_id?: string | null;
  display_order: number;
  is_active: boolean;
  color: string | null;
}
```

### Identity Fields

- `id` is the stable department identifier and is used by profile foreign keys.
- `name` is the human-readable department name.
- `slug` is the URL- or lookup-friendly representation of the department name.

The type does not constrain the exact identifier or slug format. Those formats belong to the persistence and synchronization layers.

### Optional Content and Hierarchy

- `description` is optional and may explicitly be `null`, allowing callers to distinguish an omitted field from a persisted empty value when necessary.
- `parent_department_id` is optional and nullable. When populated, it identifies the parent department and supports hierarchical department structures.

The optional syntax reflects that some readers may omit fields, while the nullable syntax reflects database values that are present but empty.

### Ordering and Availability

- `display_order` is required and numeric. Active department pickers use it to provide deterministic ordering.
- `is_active` identifies whether the department is currently available to normal selection surfaces. Inactive rows remain representable for historical or administrative use.

### Badge Color

`color` is nullable because a row may not yet have a usable badge color. When present, it contains a `BADGE_PALETTE` key from the ODS color scheme. The source comments indicate that a color is selected at creation time by `pickBadgePaletteColor`.

The type intentionally models the value as `string | null` rather than duplicating the palette union. This keeps the shared data contract aligned with the persisted row while leaving palette validation and selection to the owning utility layer.

## DepartmentRef

`DepartmentRef` is the compact embedded shape returned when a reader embeds a department relation, such as a `department:departments(…)` PostgREST selection. It is derived from `Department` with `Pick`, which keeps its identity fields synchronized with the canonical type.

```typescript
export type DepartmentRef = Pick<Department, 'id' | 'name' | 'slug'> & {
  display_order?: number;
  color?: string | null;
};
```

The reference always includes:

- `id`
- `name`
- `slug`

It may also include:

- `display_order`, when the embedded query requests ordering metadata
- `color`, when the embedded query requests badge styling information

`DepartmentRef` does not include administrative or hierarchy fields such as `is_active`, `description`, or `parent_department_id`. Consumers should use `Department` when they need the complete row rather than assuming that an embedded reference contains every department attribute.

## DepartmentSummary

`DepartmentSummary` models a row returned by the administrative department count endpoint. It combines identifying and presentation fields with the number of profiles associated with the department.

```typescript
export interface DepartmentSummary {
  id: string;
  name: string;
  slug: string;
  color?: string | null;
  count: number;
}
```

The summary includes:

- The stable `id`, display `name`, and `slug`.
- An optional nullable `color` for administrative badge rendering.
- A required numeric `count` representing profiles in the selected population.

Unlike `Department`, the summary does not expose hierarchy, description, or active-state fields. It should therefore be treated as a reporting shape, not as a replacement for the canonical department record.

## Department Count Population

`DepartmentCountPopulation` is a closed union for the populations supported by department count queries:

```typescript
type DepartmentCountPopulation = 'directory' | 'scored';
```

The source contract requires this union to remain synchronized with the runtime `DEPARTMENT_COUNT_POPULATIONS` allowlist in the hub's department constants. Adding a value requires updating both the TypeScript union and the runtime allowlist; changing only one creates a mismatch between compile-time callers and runtime validation.

The two supported values represent count scopes rather than department types:

- `directory` selects the directory population.
- `scored` selects the scored population.

## Data Flow

The following flow shows how the type shapes correspond to different read paths.

```mermaid
flowchart TD
    Sync["Google Workspace Sync"] --> Row["Department Row"]
    Row --> Full["Department"]
    Row --> Embed["DepartmentRef"]
    Profiles["Profile Department Foreign Keys"] --> Counts["Profile Counts"]
    Full --> Picker["Active Department Picker"]
    Embed --> Reader["Profile or Embedded Reader"]
    Counts --> Summary["DepartmentSummary"]
    Summary --> Population["Count Population"]
    Population --> AdminList["Administrative Department List"]
```

### Full-Record Read

A full department read uses `Department` when the consumer needs lifecycle, hierarchy, description, ordering, or complete presentation metadata. This is the appropriate shape for administration and data-management workflows.

### Embedded Read

A relation embed uses `DepartmentRef` when another record needs a lightweight department identity and display reference. The optional fields allow different embedded queries to request only the metadata they need.

### Count Read

An administrative count response uses `DepartmentSummary`. The response is grouped around department identity and profile totals, with `DepartmentCountPopulation` defining the permitted population selector.

## Component Interaction

```mermaid
sequenceDiagram
    participant Sync as Google Workspace Sync
    participant Store as Departments Store
    participant Reader as Typed Reader
    participant Picker as Department Picker
    participant Admin as Admin Count View

    Sync->>Store: Observe department name
    Store-->>Sync: Create or reuse canonical row
    Reader->>Store: Read full row or embedded relation
    Store-->>Reader: Department or DepartmentRef data
    Reader-->>Picker: Provide active rows ordered by display_order
    Admin->>Store: Request count for an allowed population
    Store-->>Admin: DepartmentSummary rows
```

## Consumer Guidance

### Choosing a Type

Use `Department` when:

- A screen or service needs the canonical persisted row.
- Hierarchy or activation state affects behavior.
- A department is being created, updated, or administrated.
- The consumer needs `description`, `parent_department_id`, or `is_active`.

Use `DepartmentRef` when:

- A related record embeds only department identity and display data.
- The consumer should avoid assuming that all department columns were selected.
- A profile or list item needs a compact department label, slug, or badge color.

Use `DepartmentSummary` when:

- Rendering department counts in an administrative view.
- Displaying a count scoped to `directory` or `scored`.
- The consumer needs aggregate information rather than the full department row.

### Filtering and Ordering

Normal selection surfaces should filter to `is_active === true` and order by `display_order`. The type makes both fields available on `Department`, but the policy belongs to the consuming query or department utility rather than to the interface itself.

### Nullability and Missing Fields

Callers should handle both omitted and explicit `null` values:

- `description` and `parent_department_id` may be absent or `null` on a full record.
- `color` is always present on `Department` but may be `null`.
- `color` and `display_order` may be absent on `DepartmentRef`.
- `color` may be absent or `null` on `DepartmentSummary`.

This is especially important when rendering badges, constructing hierarchy trees, or merging partial embedded responses.

## Invariants and Maintenance Rules

1. Keep department vocabulary data-driven. Do not introduce a frontend enum for department names.
2. Preserve `profiles.department_id` as the relationship boundary rather than adding a free-text department field to profile-facing types.
3. Keep `DepartmentRef` derived from `Department` so identity fields cannot drift between full and embedded representations.
4. Keep `DepartmentCountPopulation` synchronized with the hub runtime allowlist.
5. Treat `DepartmentSummary.count` as population-specific; do not compare counts from different populations without retaining the selected scope.
6. Preserve nullable color handling because a missing badge color is a valid persisted state.
7. Use active rows for selection controls while retaining inactive rows in administrative and historical contexts.

## Package Context

The Types Department module is part of the frontend-core portion of the OpenFrame OSS Library. The library publishes the `@flamingo-stack/openframe-frontend-core` npm artifact, and this module contributes reusable contracts to frontend applications that consume that package.

The module has no runtime behavior, network client, persistence implementation, or React component of its own. Runtime synchronization, query construction, color selection, and count calculation remain responsibilities of the hub and its data-access utilities. This module documents the shapes those layers exchange.

## Source Location

The implementation is located at:

```text
openframe-frontend-core/src/types/department.ts
```
