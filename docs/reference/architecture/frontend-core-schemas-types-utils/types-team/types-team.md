# Types Team

The Types Team module defines the frontend data contracts used to represent an organization’s team directory. It models individual team members, the department-oriented sections that contain them, the complete team response, and the optional filters used when retrieving team data.

The module is part of the `openframe-frontend-core` package and is implemented in `openframe-frontend-core/src/types/team.ts`. It contains TypeScript interfaces only: it does not fetch data, transform records, enforce validation, or render UI.

## Module Purpose

Types Team provides a shared vocabulary for team-directory features:

- `TeamMember` describes a person, their employment state, organizational placement, profile information, and public-facing metadata.
- `TeamSection` describes a display group, normally associated with a department, and the members rendered within that group.
- `TeamData` defines the top-level response shape, including the optional founder and ordered sections.
- `GetTeamOptions` defines the supported retrieval filters for active status and department scope.

These contracts separate API or data-layer records from presentation concerns. For example, `TeamMember.department` is a display name, while `TeamMember.department_id` is the foreign-key value used to identify the department.

## Architecture Overview

Types Team is a contract layer rather than a runtime service. A team data provider supplies records matching the interfaces, and UI consumers use the same shapes to render founder information, department sections, and member details.

```mermaid
flowchart LR
    Options["Get Team Options"] --> Provider["Team Data Provider"]
    Provider --> Data["Team Data"]
    Data --> Founder["Founder"]
    Data --> Sections["Team Sections"]
    Sections --> Members["Team Members"]
    Founder --> Directory["Team Directory UI"]
    Members --> Directory
```

The module has no runtime dependency on persistence, transport, authentication, or a specific rendering framework. Its role is to stabilize the boundary between those concerns.

## Contract Inventory

| Contract | Role | Cardinality | Primary Consumers |
| --- | --- | --- | --- |
| `TeamMember` | Person-level team record | One record per member | Founder cards, member cards, directory rows |
| `TeamSection` | Department or fallback grouping | Zero or more sections | Grouped directory and department navigation |
| `TeamData` | Complete team response | One response object | Team page or team API client |
| `GetTeamOptions` | Optional retrieval filters | Zero or one options object | Query hooks, API clients, server requests |

## Team Member Model

`TeamMember` combines identity, contact information, organizational relationships, profile presentation, employment metadata, and audit timestamps.

### Identity And Employment

The required identity fields are:

- `id`: the identifier of the team-member record.
- `employee_id`: the employee identifier associated with the person.
- `first_name` and `last_name`: the person’s core name fields.
- `employment_status`: the current employment-state value.
- `is_public`: whether the member may be shown in public-facing team content.
- `is_manager`: whether the member has manager status.
- `created_at` and `updated_at`: record timestamps.

`full_name` is optional, so consumers that need a guaranteed display name should be prepared to compose one from `first_name` and `last_name` when it is absent.

### Contact And Profile Information

Optional contact fields include `email`, `work_email`, and `phone`. Profile-oriented fields include:

- `profile_image_url` and `profile_image_hash` for avatar retrieval and cache identity.
- `bio` for descriptive content.
- `location` and `location_country` for geographic display.
- `timezone` for regional context.
- `social_links` for provider-to-URL mappings.
- `skills` and `interests` for profile enrichment.

Consumers should treat optional contact and profile fields as absent rather than assuming empty strings. This is especially important for cards that conditionally render contact actions or profile sections.

### Organizational Relationships

The organizational fields are:

- `role` and `title` for the member’s position.
- `department` for the department display name.
- `department_id` for the department foreign key, which may be `null`.
- `team` for an additional team label.
- `manager_id` for the member’s manager relationship.

The distinction between `department` and `department_id` is intentional. The former is presentation data; the latter is the relational identifier. They may not have matching availability in every response.

### Employment Dates And Types

`start_date` and `end_date` are optional string values. `employment_type` is also optional, while `employment_status` is required. The contract does not prescribe date formatting or enumerate allowed employment values, so parsing and display rules belong to the provider or consuming feature.

## Team Section Model

`TeamSection` is the grouped presentation shape used to render members by department or fallback category.

### Stable Group Identity

`key` is the unique bucket key and should be used as the React rendering key. It is stronger than `department_id` for UI identity because unresolved department references and genuinely department-less profiles can both be placed into the same fallback section. The section key represents the actual grouping bucket and is therefore the guaranteed unique value across sections.

`title` is the section heading, while `department` contains the department display name. `department_id` may be `null` when the section does not resolve to a department.

### Ordering And Content

`display_order` represents the ordering value supplied by `departments.display_order`. Sections should be sorted by this numeric value rather than by special department-name sentinels. `description` provides section-level explanatory content, and `members` contains the `TeamMember` records assigned to that bucket.

A section can therefore represent all of the following cases:

1. A resolved department with a valid department identifier.
2. A department-less member group.
3. A fallback group containing profiles whose department references could not be resolved.

## Top-Level Team Data

`TeamData` is the aggregate response shape:

- `founder` is either one `TeamMember` or `null`.
- `sections` is an array of `TeamSection` objects.

The nullable founder field makes the absence of a founder explicit. Consumers should handle `null` without treating it as an error or assuming that the first section member is the founder.

```mermaid
flowchart TD
    TeamData["Team Data"] --> Founder["Founder: Team Member or null"]
    TeamData --> SectionList["Sections: Team Section array"]
    SectionList --> Section["Team Section"]
    Section --> SectionIdentity["Key, title, department"]
    Section --> Ordering["Display order"]
    Section --> SectionMembers["Members: Team Member array"]
```

## Retrieval Options

`GetTeamOptions` supports two optional filters:

| Option | Type | Meaning |
| --- | --- | --- |
| `includeInactive` | `boolean` | Controls whether inactive members may be included. When omitted, the provider chooses its default behavior. |
| `departmentId` | `string` | Restricts retrieval to a department identifier. |

The interface does not define defaults, pagination, sorting, or an error shape. Those concerns belong to the API client or query layer that consumes these options.

## Data Flow

A typical team-directory flow is represented below. The exact transport and provider implementation are outside this module.

```mermaid
sequenceDiagram
    participant UI as Team Directory UI
    participant Client as Team Data Client
    participant Source as Team Data Source
    UI->>Client: Request team data with optional filters
    Client->>Source: Apply includeInactive and departmentId
    Source-->>Client: Return TeamData-shaped response
    Client-->>UI: Provide founder and grouped sections
    UI->>UI: Render members using stable section keys
```

## Component Relationships

The contracts form a small aggregate rather than independent models:

```mermaid
classDiagram
    class GetTeamOptions {
        +boolean includeInactive
        +string departmentId
    }
    class TeamData {
        +TeamMember founder
        +TeamSection[] sections
    }
    class TeamSection {
        +string key
        +string title
        +string department
        +string department_id
        +number display_order
        +string description
        +TeamMember[] members
    }
    class TeamMember {
        +string id
        +string employee_id
        +string first_name
        +string last_name
        +string employment_status
        +boolean is_public
        +boolean is_manager
    }
    GetTeamOptions ..> TeamData : retrieves
    TeamData *-- TeamSection : contains
    TeamData o-- TeamMember : optional founder
    TeamSection *-- TeamMember : groups
```

## Consumer Responsibilities

Consumers of Types Team should follow these rules:

1. Use `TeamSection.key` for list or React keys; do not substitute `department_id`.
2. Treat `founder` as nullable.
3. Check `is_public` before exposing a member in a public-facing directory when the data source has not already applied that policy.
4. Treat optional contact, profile, organizational, and employment fields as genuinely optional.
5. Use `department_id` for filtering and identity, and `department` for display.
6. Sort sections using `display_order` when the provider has not already returned them in display order.
7. Avoid inferring inactive status from missing `end_date`; use the provider’s employment-status semantics.
8. Preserve `social_links` as a string-keyed map because the contract does not restrict provider names.

## Validation And Error Boundaries

Types Team supplies compile-time structure only. It does not validate:

- Whether identifiers are non-empty.
- Whether timestamps or dates use a particular format.
- Whether `department` agrees with `department_id`.
- Whether `manager_id` points to another returned member.
- Whether `employment_status` or `employment_type` belongs to a known set.
- Whether profile URLs or social-link values are safe to render.

Runtime validation, normalization, authorization, and sanitization should be performed at the data-source or API boundary before values reach presentation components.

## Extension Guidance

When extending the module, preserve the distinction between required identity fields and optional enrichment fields. Add fields to the narrowest applicable contract:

- Person attributes belong on `TeamMember`.
- Grouping or department presentation attributes belong on `TeamSection`.
- Response-wide metadata belongs on `TeamData`.
- Query controls belong on `GetTeamOptions`.

Changes to required fields can affect every team-directory consumer. Changes to optional fields are generally safer, but consumers should still be checked for assumptions about serialization, filtering, and public visibility.

## Summary

Types Team is the shared TypeScript contract for team-directory data in `openframe-frontend-core`. It models a nullable founder, ordered department-oriented sections, detailed team members, and two retrieval filters. The module intentionally remains free of runtime behavior, leaving transport, grouping, validation, authorization, and rendering to the layers that consume these types.
