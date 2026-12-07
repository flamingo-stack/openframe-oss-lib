# Types Department

The Types Department module defines the canonical TypeScript vocabulary for organizational departments in OpenFrame's frontend core. It describes the persisted department record, the smaller embedded reference returned with related records, department rows returned by the administrative count endpoint, and the supported populations for department counts.

The module is intentionally type-only. It does not fetch data, validate department names, choose colors, or maintain department state. Those behaviors belong to the data and synchronization layers that consume these contracts.

## Module Scope

The source file is `openframe-frontend-core/src/types/department.ts`. It contains the following public contracts:

- `Department`: the complete department row.
- `DepartmentRef`: a compact embedded department shape for readers of related records.
- `DepartmentSummary`: a department row augmented with a profile count.
- `DepartmentCountPopulation`: the allowlisted population names accepted by the count endpoint.

The source comments identify `lib/data/department-utils.ts` as the hub owner for department operations. The types module remains independent of that implementation so that API clients, UI components, and data-access code can share the same shapes.

## Architectural Role

Departments are modeled as first-class records rather than free-text profile fields. The organizational department vocabulary is populated from Google Workspace by the hub's Google synchronization process. When synchronization encounters a new department name, it creates a department row. Profiles then refer to that row through `profiles.department_id`.

This design gives consumers one vocabulary for display, filtering, administration, and embedded API responses:

```mermaid
flowchart LR
    GoogleSync["Google Workspace Sync"] --> DepartmentTable["Departments Table"]
    DepartmentTable --> DepartmentType["Department Contract"]
    ProfileRows["Profile Rows"] --> DepartmentTable
    DepartmentType --> AdminApi["Department Count API"]
    DepartmentType --> EmbeddedReaders["Embedded Record Readers"]
    DepartmentType --> Pickers["Active Department Pickers"]
```

There is no free-text department column or application enum described by this module. Consumers should read the department row or an embedded `DepartmentRef`, and department pickers should use active rows ordered by `display_order`.

## Type Relationships

The four exported contracts form a small hierarchy of progressively specialized views:

```mermaid
flowchart TD
    Department["Department: complete persisted row"] --> DepartmentRef["DepartmentRef: embedded reader shape"]
    Department["Department: complete persisted row"] --> DepartmentSummary["DepartmentSummary: row plus profile count"]
    DepartmentCountPopulation["DepartmentCountPopulation: count population union"] --> DepartmentSummary["DepartmentSummary: row plus profile count"]
```

`DepartmentRef` is derived from selected `Department` fields, while `DepartmentSummary` repeats the identity fields and adds `count`. `DepartmentCountPopulation` does not describe a row; it constrains the population selector used to calculate that count.

## Department

`Department` represents the complete persisted department record:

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

### Field Semantics

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable identifier for the department row. It is also the value referenced by `profiles.department_id`. |
| `name` | `string` | Human-readable department name and the vocabulary value synchronized from the organization source. |
| `slug` | `string` | URL-safe or lookup-oriented identifier for the department. The type does not enforce a slug format. |
| `description` | `string \| null \| undefined` | Optional explanatory text. The optional property allows callers to omit it; `null` represents an explicitly empty persisted value. |
| `parent_department_id` | `string \| null \| undefined` | Optional self-reference for department hierarchy. Omission and `null` both represent the absence of a parent at the type level. |
| `display_order` | `number` | Ordering value used when active departments are presented in pickers or lists. |
| `is_active` | `boolean` | Whether the department is currently available to active department consumers. |
| `color` | `string \| null` | Badge color represented by a `BADGE_PALETTE` key. The source comment states that a color is selected when a row is created; `null` remains valid. |

### Persistence And Selection Rules

The interface documents several important domain rules through its surrounding source comments:

1. Department records are the source of truth for department names.
2. Profiles reference departments by ID rather than storing a free-text department value.
3. New department names can be created by Google Workspace synchronization.
4. Active department lists are ordered by `display_order`.
5. The type does not guarantee uniqueness, slug normalization, parent existence, or ordering constraints. Those invariants must be enforced by persistence or domain code.

## Department Reference

`DepartmentRef` is the compact shape returned when a related record embeds a department through the `department:departments(…)` PostgREST relationship:

```typescript
export type DepartmentRef = Pick<Department, 'id' | 'name' | 'slug'> & {
  display_order?: number;
  color?: string | null;
};
```

It always carries the department identity and display name fields selected from `Department`:

- `id`
- `name`
- `slug`

It may also carry `display_order` and `color`. These properties are optional because an embedded query can select a minimal relationship shape or include the additional presentation metadata. `DepartmentRef` deliberately excludes administrative and hierarchy fields such as `description`, `parent_department_id`, and `is_active`.

### Embedded Read Flow

```mermaid
sequenceDiagram
    participant Reader as "Related Record Reader"
    participant Api as "PostgREST API"
    participant Departments as "Departments Relation"
    Reader->>Api: "Request record with department embed"
    Api->>Departments: "Select id, name, slug and optional display fields"
    Departments-->>Api: "Embedded department row"
    Api-->>Reader: "Record containing DepartmentRef-compatible data"
```

A reader should use `DepartmentRef` when it only needs department identity or display metadata. It should use `Department` when administrative fields, hierarchy, lifecycle state, or the full persisted record are required.

## Department Summary

`DepartmentSummary` represents a department row returned by the administrative count endpoint:

```typescript
export interface DepartmentSummary {
  id: string;
  name: string;
  slug: string;
  color?: string | null;
  count: number;
}
```

The shape combines department identity with the number of profiles assigned to the department. Unlike `Department`, it does not expose `description`, `parent_department_id`, `display_order`, or `is_active`. `color` is optional to accommodate count responses that omit presentation metadata.

The source associates this shape with `GET /api/admin/departments?counts=…`. The endpoint's count population is represented by `DepartmentCountPopulation`.

## Department Count Population

`DepartmentCountPopulation` is a string-literal union:

```typescript
export type DepartmentCountPopulation = 'directory' | 'scored';
```

The supported values are:

- `directory`: the directory population.
- `scored`: the scored population.

The source notes that the runtime allowlist named `DEPARTMENT_COUNT_POPULATIONS` in `lib/data/department-constants.ts` must remain synchronized with this union. This is a cross-layer contract: adding or removing a literal requires updating both the TypeScript type and the runtime allowlist.

## Count Request And Response Flow

The count operation uses the population selector to produce `DepartmentSummary` rows:

```mermaid
flowchart TD
    AdminClient["Admin Client"] --> Population["directory or scored"]
    Population --> CountEndpoint["GET /api/admin/departments?counts=..."]
    CountEndpoint --> PopulationFilter["Select the requested profile population"]
    PopulationFilter --> Grouping["Group profiles by department"]
    Grouping --> SummaryRows["DepartmentSummary rows"]
    SummaryRows --> AdminClient["Admin Client"]
```

The types enforce the vocabulary at compile time, but they do not perform runtime validation. Request parsing, rejection of unsupported values, and count calculation remain responsibilities of the endpoint implementation.

## Consumer Guidance

### Choosing A Contract

Use the smallest contract that matches the consumer's responsibility:

| Consumer need | Recommended contract |
| --- | --- |
| Full department administration or persistence | `Department` |
| Related record display or lightweight lookup | `DepartmentRef` |
| Department list with profile totals | `DepartmentSummary` |
| Selecting a count population | `DepartmentCountPopulation` |

### Rendering A Department Picker

A picker should generally:

1. Read department rows from the canonical department source.
2. Filter to rows where `is_active` is `true`.
3. Order rows by `display_order`.
4. Use `id` as the selected value and `name` as the visible label.
5. Use `color` only as presentation metadata, not as an identifier.

### Handling Optional Values

Callers should distinguish required fields from optional or nullable fields:

- `description` and `parent_department_id` may be absent or explicitly `null` on `Department`.
- `color` is always present on `Department` but may be `null`; it is optional on `DepartmentRef` and `DepartmentSummary`.
- `display_order` is required on `Department` but optional on `DepartmentRef`.

Avoid assuming that an embedded reference contains lifecycle or hierarchy information. Those fields are intentionally outside `DepartmentRef`.

## Invariants And Integration Boundaries

The types expose data contracts but do not encode all domain invariants. Implementations should preserve the following boundaries:

- **Synchronization boundary:** Google Workspace synchronization creates or discovers department vocabulary values.
- **Persistence boundary:** the department table stores IDs, names, slugs, hierarchy, ordering, active state, and color.
- **Profile boundary:** profiles point to departments through `department_id`.
- **Presentation boundary:** active rows and `display_order` drive department pickers.
- **API boundary:** embedded relationship responses use `DepartmentRef`, while count responses use `DepartmentSummary`.
- **Runtime allowlist boundary:** `DEPARTMENT_COUNT_POPULATIONS` must match `DepartmentCountPopulation`.

These boundaries make it possible to evolve storage and endpoint implementations without introducing separate, conflicting department vocabularies in frontend consumers.

## Change Considerations

Changes to this module can affect API clients, profile displays, administration screens, and synchronization code. In particular:

- Renaming `id`, `name`, or `slug` changes the identity contract used by all department readers.
- Changing optionality or nullability can break strict TypeScript consumers and response mappers.
- Removing a `DepartmentCountPopulation` literal requires coordinated runtime and API changes.
- Adding a department field does not automatically make it available in `DepartmentRef` or `DepartmentSummary`; those projections are intentionally narrower.
- Changing the meaning of `is_active` or `display_order` can alter picker behavior without changing any component API.

The safest extension pattern is to preserve the complete `Department` shape, then explicitly decide whether each new field belongs in the embedded or summary projection.

## Summary

The Types Department module is the shared frontend contract for department identity, presentation, hierarchy, lifecycle, and profile-count responses. `Department` models the canonical row, `DepartmentRef` models lightweight embedded reads, `DepartmentSummary` models administrative count results, and `DepartmentCountPopulation` constrains supported count populations. Together they keep department data relational and consistent across synchronization, API, and UI layers.