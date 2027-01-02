# Types Employee

The Types Employee module defines the shared TypeScript contracts for employee data in OpenFrame Frontend Core. It standardizes the person projection used by employee directories, people pickers, person embeds, design-document ownership fields, and profile-oriented views.

The module is intentionally centered on one reusable directory shape. List and embedded views can select the fields they need from `EmployeeDirectoryRow` instead of creating competing representations of the same person.

Source: [employee.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/employee.ts)

## Module Scope

The module exports four interfaces:

- `EmployeeDirectoryRow` is the flexible, shared person projection for list, picker, and embedded contexts.
- `Employee` is the complete employee record returned by employee-directory detail-oriented endpoints.
- `EmployeeResponse` wraps a collection of `Employee` records in a success envelope.
- `EmployeeProfileData` is the reduced profile projection used when a view needs employee identity and role information without the full employee record.

The module also consumes `DepartmentRef` from the department types. `DepartmentRef` is a compact department reference containing the department identifier, name, slug, and optional presentation metadata.

## Architectural Role

Types Employee is a contract layer rather than a service or persistence module. It does not fetch data, validate responses, transform records, or render UI. Its purpose is to keep the shape of employee data consistent across producers and consumers.

```mermaid
flowchart LR
    Api["Employee Directory Endpoints"] --> Row["EmployeeDirectoryRow"]
    Api --> Record["Employee"]
    Record --> Envelope["EmployeeResponse"]
    Row --> Picker["Employee Selector"]
    Row --> Embed["Person Embeds"]
    Row --> Design["Design Document References"]
    Record --> Profile["Employee Profile Views"]
    Profile --> UI["Profile Presentation"]
    Department["DepartmentRef"] --> Row
    Department --> Record
    Department --> Profile
```

## Type Relationships

The interfaces share a common identity and organizational vocabulary, but they serve different levels of detail.

```mermaid
classDiagram
    class EmployeeDirectoryRow {
        +string id
        +string|null full_name
        +string|null email
        +string|null avatar_url
        +string|null job_title
        +string|null department_id
        +DepartmentRef|null department
    }
    class Employee {
        +string id
        +string full_name
        +string|null department_id
        +DepartmentRef|null department
        +string avatar_url
        +string role
        +string job_title
        +string about
        +string location_country
    }
    class EmployeeProfileData {
        +string full_name
        +string|null department_id
        +DepartmentRef|null department
        +string avatar_url
        +string role
        +string job_title
    }
    class EmployeeResponse {
        +boolean success
        +Employee[] data
    }
    class DepartmentRef {
        +string id
        +string name
        +string slug
        +number display_order
        +string|null color
    }

    EmployeeDirectoryRow --> DepartmentRef : optionally embeds
    Employee --> DepartmentRef : embeds
    EmployeeProfileData --> DepartmentRef : embeds
    EmployeeResponse --> Employee : contains
```

## `EmployeeDirectoryRow`

`EmployeeDirectoryRow` is the canonical lightweight person projection. It is designed for payloads where consumers need a stable identity and display name, while other columns may be omitted by the producer.

### Required Fields

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable employee identifier. |
| `full_name` | `string \| null` | Display name. The field is always present, but the value may be unavailable. |

### Optional Fields

| Field | Type | Meaning |
| --- | --- | --- |
| `email` | `string \| null` | Employee email address, when projected. |
| `avatar_url` | `string \| null` | URL for the employee avatar, when available. |
| `job_title` | `string \| null` | Human-readable job title, when projected. |
| `department_id` | `string \| null` | Foreign key for the employee's department. |
| `department` | `DepartmentRef \| null` | Embedded compact department object. |

The optional property markers mean that a list payload may omit the fields entirely. The nullable types separately communicate that a field may be included with no value. Consumers should therefore handle both cases: an absent property and a present property whose value is `null`.

The `department_id` and `department` fields represent two forms of the same relationship. The identifier supports filtering, comparison, and mutation-oriented workflows; the embedded reference supports display without a second lookup.

## `Employee`

`Employee` represents the fuller employee record. Unlike `EmployeeDirectoryRow`, its principal profile fields are required, making it appropriate for detail views and complete directory responses.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable employee identifier. |
| `full_name` | `string` | Required display name. |
| `department_id` | `string \| null` | Foreign key to the department relationship. |
| `department` | `DepartmentRef \| null` | Embedded department reference, or `null` when no department is assigned. |
| `avatar_url` | `string` | Avatar URL. |
| `role` | `string` | Employee role. |
| `job_title` | `string` | Employee job title. |
| `about` | `string` | Employee biography or descriptive text. |
| `location_country` | `string` | Optional country associated with the employee's location. |

`location_country` is the only optional property on the full record. When present, it is a string; unlike several directory fields, it is not explicitly nullable.

## `EmployeeResponse`

`EmployeeResponse` defines the collection envelope used for employee-directory results:

| Field | Type | Meaning |
| --- | --- | --- |
| `success` | `boolean` | Indicates whether the request was successful according to the response contract. |
| `data` | `Employee[]` | Array of complete employee records. |

The envelope deliberately contains `Employee[]`, not `EmployeeDirectoryRow[]`. A consumer receiving this response can rely on the complete-record contract, while a narrower UI can project the fields it needs locally.

## `EmployeeProfileData`

`EmployeeProfileData` is a focused profile projection. It contains the identity, organizational relationship, avatar, role, and job title needed to render a compact employee profile.

| Field | Type | Meaning |
| --- | --- | --- |
| `full_name` | `string` | Employee display name. |
| `department_id` | `string \| null` | Department identifier. |
| `department` | `DepartmentRef \| null` | Embedded department reference. |
| `avatar_url` | `string` | Avatar URL. |
| `role` | `string` | Employee role. |
| `job_title` | `string` | Employee job title. |

This interface intentionally omits the full record's `id`, `about`, and `location_country`. It should be used when the profile surface already receives identity context elsewhere or does not need those fields.

## Data Flow

A typical employee-directory flow starts with a response containing complete employee records. Consumers then select a suitable projection for each surface.

```mermaid
flowchart TD
    Request["Directory Request"] --> Response["EmployeeResponse"]
    Response --> Success{"success is true?"}
    Success -->|"Yes"| Records["Employee[]"]
    Success -->|"No"| Error["Handle Request Failure"]
    Records --> Directory["Directory Row Projection"]
    Records --> Profile["EmployeeProfileData Projection"]
    Records --> Detail["Employee Detail View"]
    Directory --> Picker["People Picker or Embed"]
    Profile --> ProfileView["Profile Summary"]
```

## Component Interaction

The module supports several consumers without requiring each consumer to define a local employee model.

```mermaid
sequenceDiagram
    participant Directory as Employee Directory
    participant Contract as Types Employee
    participant Picker as People Picker
    participant Embed as Person Embed
    participant Profile as Profile View

    Directory->>Contract: Provide Employee or EmployeeDirectoryRow data
    Contract-->>Picker: Stable id and display fields
    Contract-->>Embed: Stable person projection
    Contract-->>Profile: Profile identity and organization fields
    Picker-->>Directory: Selected employee id
    Embed-->>Directory: Referenced employee identity
```

## Projection Strategy

The design favors narrowing one canonical shape over redeclaring similar fields:

1. Use `EmployeeDirectoryRow` when the producer may return only identity and a subset of directory columns.
2. Use `Employee` when the response represents a complete employee record.
3. Use `EmployeeProfileData` when a profile surface needs only presentation and organizational fields.
4. Use `Pick<EmployeeDirectoryRow, ...>` for a narrower reader that is compatible with directory payloads.

This approach reduces drift between employee selectors, embedded people, design-document references, and profile views. It also makes the optionality of list payloads explicit at the boundary where it matters.

## Nullability and Presence Rules

There are two distinct forms of absence in this module:

- **Optional property:** A producer may omit the property entirely. This applies to most fields on `EmployeeDirectoryRow` and to `location_country` on `Employee`.
- **Nullable value:** A producer may include the property with the value `null`. This applies to names, contact fields, department identifiers, and department references as declared by each interface.

Consumers should avoid assuming that an optional directory field exists merely because the employee record normally contains it. A robust rendering path should provide a fallback for missing names, avatars, job titles, and departments.

## Department Association

Employee records store department information in both normalized and embedded forms:

- `department_id` is the foreign-key representation.
- `department` is the embedded `DepartmentRef` representation.

The embedded reference contains the compact department identity needed for display and navigation. The relationship may be absent, so both `department_id` and `department` can be `null` in the full and profile projections. Directory rows additionally allow those properties to be omitted.

```mermaid
flowchart LR
    EmployeeData["Employee Data"] --> DepartmentId["department_id"]
    EmployeeData --> DepartmentObject["department"]
    DepartmentId --> Relation["Relationship and Filtering"]
    DepartmentObject --> Presentation["Department Display"]
    Relation --> DepartmentTable["Departments"]
    Presentation --> DepartmentRef["DepartmentRef"]
```

## Process Flow for a People Picker

The shared row contract supports a picker without requiring the picker to understand the complete employee record.

```mermaid
flowchart TD
    Start["Load Employee Candidates"] --> Rows["Receive EmployeeDirectoryRow Items"]
    Rows --> Identity["Read id and full_name"]
    Identity --> OptionalFields["Read Optional Email, Avatar, Job Title, and Department"]
    OptionalFields --> Render["Render Candidate"]
    Render --> Select["Return Selected Employee id"]
    Select --> Consumer["Consumer Resolves Follow-up Action"]
```

## Compatibility Considerations

When changing these interfaces, consider all consumers that may share the published frontend-core package:

- Adding an optional property is generally compatible with existing readers.
- Making an optional property required can break list and embedded payload producers.
- Removing a property can break selectors, profile views, or design-document embeds.
- Changing a nullable field to a non-nullable field can invalidate existing API responses.
- Renaming `department_id` or `department` changes the public relationship contract.
- Changing `EmployeeResponse.data` from `Employee[]` to a narrower row type would weaken the collection contract and may break detail consumers.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. Because the package is consumed by OpenFrame applications, interface changes should be treated as cross-surface API changes and reviewed for downstream compatibility.

## Summary

Types Employee provides a small, consistent vocabulary for employee identity and profile data:

- `EmployeeDirectoryRow` is the flexible canonical projection for people-oriented lists and embeds.
- `Employee` is the complete employee record.
- `EmployeeResponse` is the success-and-data collection envelope.
- `EmployeeProfileData` is the compact profile projection.
- `DepartmentRef` connects employees to displayable department metadata without duplicating department definitions.

Together, these contracts keep employee data consistent across directory, picker, embed, design-document, and profile experiences while preserving the distinction between complete records and sparse list payloads.
