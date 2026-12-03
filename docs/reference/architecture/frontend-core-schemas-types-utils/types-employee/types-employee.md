# Types Employee

The Types Employee module defines the shared TypeScript contracts for employee directory data, employee profiles, and employee-oriented API responses. It is a type-only module: it does not fetch data, validate payloads, or render user-interface elements. Instead, it provides a common vocabulary for directory endpoints, people pickers, person embeds, profile views, and design-document references.

The module is implemented in `openframe-frontend-core/src/types/employee.ts` and exports four public interfaces:

- `EmployeeDirectoryRow` — a flexible, projection-friendly employee row.
- `Employee` — the complete employee representation used by employee-facing data flows.
- `EmployeeResponse` — the collection response envelope.
- `EmployeeProfileData` — the subset needed to render an employee profile.

## Module Role

Types Employee sits in the frontend schemas and types layer. Its central design decision is to define `EmployeeDirectoryRow` as the shared person projection rather than requiring each consumer to create a separate employee shape. Consumers can use the complete row directly or derive narrower views with TypeScript utility types such as `Pick`.

```mermaid
flowchart LR
    DataSource["Employee Directory Data"] --> DirectoryContract["EmployeeDirectoryRow"]
    DataSource --> EmployeeContract["Employee"]
    DirectoryContract --> Picker["People Picker"]
    DirectoryContract --> Embed["Person Embed"]
    EmployeeContract --> Profile["Employee Profile"]
    EmployeeContract --> Envelope["EmployeeResponse"]
    Profile --> ProfileContract["EmployeeProfileData"]
    DepartmentContract["DepartmentRef"] --> DirectoryContract
    DepartmentContract --> EmployeeContract
    DepartmentContract --> ProfileContract
```

The module is intentionally independent of transport and UI implementation details. It models the data boundary while allowing each consumer to choose the contract appropriate to its view.

## Type Architecture

```mermaid
classDiagram
    class EmployeeDirectoryRow {
        +string id
        +string | null full_name
        +string | null email
        +string | null avatar_url
        +string | null job_title
        +string | null department_id
        +DepartmentRef | null department
    }

    class Employee {
        +string id
        +string full_name
        +string | null department_id
        +DepartmentRef | null department
        +string avatar_url
        +string role
        +string job_title
        +string about
        +string location_country
    }

    class EmployeeResponse {
        +boolean success
        +Employee[] data
    }

    class EmployeeProfileData {
        +string full_name
        +string | null department_id
        +DepartmentRef | null department
        +string avatar_url
        +string role
        +string job_title
    }

    class DepartmentRef {
        +string id
        +string name
        +string slug
        +number display_order
        +string | null color
    }

    EmployeeDirectoryRow --> DepartmentRef : embeds optional reference
    Employee --> DepartmentRef : embeds required nullable reference
    EmployeeProfileData --> DepartmentRef : embeds required nullable reference
    EmployeeResponse o-- Employee : contains
```

`DepartmentRef` is imported from the sibling department type definitions. The available reference shape is a projection of a department's `id`, `name`, and `slug`, with optional `display_order` and nullable `color` metadata.

## EmployeeDirectoryRow

`EmployeeDirectoryRow` is the canonical lightweight person projection. It is designed for list and lookup payloads where the server may return fewer columns than it returns for a detail view.

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Stable employee identifier. |
| `full_name` | `string \| null` | Yes | Display name when available; explicitly nullable. |
| `email` | `string \| null` | No | Optional contact address. The property may be absent, or present with a null value. |
| `avatar_url` | `string \| null` | No | Optional avatar location. |
| `job_title` | `string \| null` | No | Optional position title. |
| `department_id` | `string \| null` | No | Optional foreign key to the single departments table. |
| `department` | `DepartmentRef \| null` | No | Optional embedded department projection. |

### Projection Semantics

The type distinguishes between a missing property and a property whose value is `null`:

- Required `full_name` is always present in the object but may have no value.
- Optional properties may be omitted by a narrower directory projection.
- An included optional property may still be `null` when the source has no value.
- `department_id` and `department` are modeled independently, so a payload can include the foreign key without embedding the department row, or embed the row without relying on a non-null relationship.

This makes the type suitable for both compact directory lists and richer person embeds without duplicating field declarations.

## Employee

`Employee` represents the complete employee data shape used by employee-oriented flows. Unlike `EmployeeDirectoryRow`, its profile-oriented fields are required, although several values can still be empty strings or nullable relationships according to the upstream payload contract.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable employee identifier. |
| `full_name` | `string` | Employee's full display name. |
| `department_id` | `string \| null` | Foreign key to the departments table, when assigned. |
| `department` | `DepartmentRef \| null` | Embedded department reference, when available. |
| `avatar_url` | `string` | Avatar location. |
| `role` | `string` | Employee role. |
| `job_title` | `string` | Employee job title. |
| `about` | `string` | Employee biography or descriptive text. |
| `location_country` | `string` | Optional country of location. |

The required status of `avatar_url`, `role`, `job_title`, and `about` means consumers can access these properties without optional chaining. The type does not, however, enforce non-empty content at compile time.

## EmployeeProfileData

`EmployeeProfileData` is the profile-view projection. It includes identity, department, avatar, role, and job-title information while omitting `id`, `about`, and `location_country` from the full `Employee` shape.

| Field | Type | Meaning |
| --- | --- | --- |
| `full_name` | `string` | Profile display name. |
| `department_id` | `string \| null` | Associated department identifier, when available. |
| `department` | `DepartmentRef \| null` | Associated department summary, when available. |
| `avatar_url` | `string` | Profile avatar location. |
| `role` | `string` | Employee role. |
| `job_title` | `string` | Employee job title. |

This type should be treated as a deliberate view-model contract rather than as a complete employee record. Code that needs the employee identifier, biography, or country should use `Employee` or another explicitly defined contract instead of assuming those fields exist here.

## EmployeeResponse

`EmployeeResponse` wraps a collection of complete `Employee` objects:

| Field | Type | Meaning |
| --- | --- | --- |
| `success` | `boolean` | Indicates whether the operation completed successfully according to the response contract. |
| `data` | `Employee[]` | Employee records returned by the operation. |

The envelope does not define pagination, error details, totals, or cursors. Consumers must not infer those fields from this type. If a future endpoint needs pagination or richer error metadata, it should introduce a separate response contract rather than extending this shape implicitly.

## Data Flow

```mermaid
flowchart TD
    Source["Employee Directory Source"] --> Row["EmployeeDirectoryRow"]
    Row --> Normalize["Consumer Selects Needed Fields"]
    Normalize --> Picker["People Picker"]
    Normalize --> Embed["Person Embed"]
    Source --> Full["Employee"]
    Full --> Response["EmployeeResponse"]
    Response --> ProfileProjection["EmployeeProfileData Projection"]
    ProfileProjection --> ProfileView["Employee Profile View"]
    Department["Department Reference"] --> Row
    Department --> Full
    Department --> ProfileProjection
```

The contracts describe data movement, not a prescribed implementation. A directory consumer can use `EmployeeDirectoryRow` directly, while a profile consumer can receive `EmployeeProfileData` or derive the equivalent view from `Employee`.

## Component Interaction

```mermaid
sequenceDiagram
    participant Directory as Employee Directory
    participant Contract as Types Employee
    participant Picker as People Picker
    participant Profile as Profile Consumer
    Directory->>Contract: Provides employee-shaped payload
    Contract-->>Picker: Supplies EmployeeDirectoryRow contract
    Picker-->>Directory: Displays selectable person fields
    Directory-->>Profile: Supplies complete employee data
    Contract-->>Profile: Exposes Employee or EmployeeProfileData
    Profile-->>Contract: Reads department reference when present
```

The module is used at compile time. The arrows represent contract boundaries between producers and consumers; Types Employee itself does not perform the request or transform the response.

## Process Flow for Choosing a Contract

```mermaid
flowchart TD
    Start["Need Employee Data"] --> Detail{{"Need Complete Employee Record?"}}
    Detail -->|"Yes"| Complete["Use Employee"]
    Detail -->|"No"| Directory{{"Need Flexible Directory Projection?"}}
    Directory -->|"Yes"| RowType["Use EmployeeDirectoryRow"]
    Directory -->|"No"| Profile{{"Need Profile View Fields Only?"}}
    Profile -->|"Yes"| ProfileType["Use EmployeeProfileData"]
    Profile -->|"No"| Define["Define a New Explicit Projection"]
    Complete --> Envelope{{"Returning a Collection Response?"}}
    Envelope -->|"Yes"| ResponseType["Wrap with EmployeeResponse"]
    Envelope -->|"No"| Direct["Return the Employee Contract"]
```

When adding a new consumer, prefer the narrowest existing type that accurately describes its boundary. Do not use `EmployeeResponse` for a single employee, and do not treat `EmployeeProfileData` as a replacement for the complete `Employee` record.

## Nullability and Optionality

The module uses both optional properties and nullable values to represent different wire-level states:

- **Optional property**: the producer may omit the field from a projection.
- **Nullable property**: the producer includes the field but has no value for it.
- **Required property with a nullable type**: the producer is expected to include the field, while the relationship or value may be absent.

The most important example is department data. `EmployeeDirectoryRow` permits both `department_id` and `department` to be omitted, while `Employee` and `EmployeeProfileData` require both properties to exist but permit null values. Consumers should check the value, not only the property presence, before rendering department details.

## Usage Guidance

Use the contracts as compile-time boundaries:

```typescript
import type {
  Employee,
  EmployeeDirectoryRow,
  EmployeeProfileData,
  EmployeeResponse,
} from './employee';

function displayDirectoryName(employee: EmployeeDirectoryRow): string {
  return employee.full_name ?? 'Unnamed employee';
}

function getEmployeeNames(response: EmployeeResponse): string[] {
  return response.data.map((employee: Employee) => employee.full_name);
}

function profileLabel(profile: EmployeeProfileData): string {
  return profile.department?.name
    ? `${profile.full_name} — ${profile.department.name}`
    : profile.full_name;
}
```

The example demonstrates the intended access patterns: tolerate nullable names in directory rows, treat `EmployeeResponse.data` as a collection of complete employees, and guard nullable department references before reading nested values.

## Extension Guidelines

When changing Types Employee:

1. Preserve `EmployeeDirectoryRow` as the shared directory projection unless the wire payload itself changes.
2. Add a field to the shared row only when it is meaningful across directory, picker, and embed consumers.
3. Keep detail-only fields on `Employee` rather than making the directory projection unnecessarily wide.
4. Preserve the distinction between omitted and nullable values when matching API behavior.
5. Reuse `DepartmentRef` for embedded department data instead of redefining department fields locally.
6. Introduce a new named projection when a consumer needs a materially different view; avoid making unrelated fields optional on `Employee`.
7. Treat changes to exported interfaces as public contract changes because downstream frontend packages may compile against them.

## Public API Summary

| Export | Kind | Primary Use |
| --- | --- | --- |
| `EmployeeDirectoryRow` | Interface | Directory lists, people pickers, person embeds, and lightweight references. |
| `Employee` | Interface | Complete employee records. |
| `EmployeeResponse` | Interface | Collection response envelope for employee records. |
| `EmployeeProfileData` | Interface | Employee profile view data. |

## Source Scope

This documentation covers the four exported interfaces in `openframe-frontend-core/src/types/employee.ts` and the imported `DepartmentRef` contract used by those interfaces. It does not define endpoint routes, runtime validation, persistence behavior, or UI components; those concerns belong to the producers and consumers of these shared types.
