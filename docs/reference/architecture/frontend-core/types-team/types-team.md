# Types Team

The Types Team module defines the shared TypeScript contracts for representing team members, department-oriented team sections, complete team payloads, and team retrieval options in OpenFrame Frontend Core. It is a data-contract module: it describes the shape of data exchanged between team-facing data access, presentation, and embedding layers without implementing fetching, grouping, sorting, or rendering behavior.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. Its four exported interfaces establish a boundary between team data providers and consumers that display people, organizational structure, and optional team filters.

## Module Scope

Types Team is located at `openframe-frontend-core/src/types/team.ts` and exports:

- `TeamMember`, the canonical person record used in team views.
- `TeamSection`, a department-oriented presentation bucket containing members.
- `TeamData`, the complete team response shape.
- `GetTeamOptions`, the optional query configuration for retrieving team data.

The module contains no runtime functions, classes, constants, network clients, validation logic, or UI components. Any behavior described by these interfaces must be implemented by their consumers.

## Architecture Overview

Types Team sits between a team data source and user-facing team views. The contracts separate individual member data from the grouped representation used by a page or embed, while `GetTeamOptions` represents the inputs that a retrieval layer may accept.

```mermaid
flowchart LR
    Consumer["Team View or Embed"] -->|"reads"| TeamData["TeamData"]
    TeamData --> Founder["founder: TeamMember or null"]
    TeamData --> Sections["sections: TeamSection[]"]
    Sections --> Members["members: TeamMember[]"]
    Retrieval["Team Retrieval Layer"] -->|"accepts"| Options["GetTeamOptions"]
    Retrieval -->|"returns"| TeamData
```

The module does not prescribe how the retrieval layer obtains data or how a consumer renders it. It only provides stable compile-time contracts for those boundaries.

## Contract Relationships

The contracts form a small hierarchy:

1. `TeamMember` is the base entity.
2. `TeamSection` groups zero or more `TeamMember` values and adds department and ordering metadata.
3. `TeamData` combines an optional founder with the ordered collection of `TeamSection` values.
4. `GetTeamOptions` is independent of the response hierarchy and describes optional retrieval filters.

```mermaid
classDiagram
    class TeamMember {
        +string id
        +string employee_id
        +string first_name
        +string last_name
        +string employment_status
        +boolean is_public
        +boolean is_manager
        +string created_at
        +string updated_at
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
    class TeamData {
        +TeamMember founder
        +TeamSection[] sections
    }
    class GetTeamOptions {
        +boolean includeInactive
        +string departmentId
    }
    TeamSection "1" o-- "0..*" TeamMember : contains
    TeamData "1" o-- "0..1" TeamMember : founder
    TeamData "1" o-- "0..*" TeamSection : sections
```

`department_id` is nullable in `TeamSection` because a section may represent a fallback or unresolved department grouping. In contrast, `TeamSection.key` is the unique bucket identifier intended for React list keys.

## Team Member Contract

`TeamMember` represents a person and combines identity, contact, organizational, employment, visibility, and audit fields.

### Required Member Fields

The following fields are always present according to the TypeScript contract:

| Field | Type | Meaning |
|---|---|---|
| `id` | `string` | Primary identifier for the team member record. |
| `employee_id` | `string` | Employee-facing or source-system identifier. |
| `first_name` | `string` | First name. |
| `last_name` | `string` | Last name. |
| `employment_status` | `string` | Current employment status value. The allowed vocabulary is not declared in this module. |
| `is_public` | `boolean` | Whether the member is intended to be publicly visible. |
| `is_manager` | `boolean` | Whether the member is marked as a manager. |
| `created_at` | `string` | Record creation timestamp. The timestamp format is not constrained here. |
| `updated_at` | `string` | Last update timestamp. The timestamp format is not constrained here. |

### Optional Member Fields

The remaining properties are optional because team records may be incomplete, privacy-filtered, or sourced from different profile shapes:

- `full_name` provides a precomputed display name.
- `email`, `work_email`, and `phone` provide contact channels.
- `role` and `title` describe the member's organizational responsibilities.
- `department` is a presentational department name.
- `department_id` is the department foreign key and may be `null`.
- `team` identifies a more specific team label when available.
- `manager_id` references the member's manager.
- `profile_image_url` and `profile_image_hash` support profile-image display and cache identity.
- `bio` and `location` provide profile content.
- `location_country` supplies a country-level location value.
- `start_date` and `end_date` represent employment dates.
- `employment_type` provides an employment classification.
- `timezone` identifies the member's working timezone.
- `social_links` stores named social destinations as string pairs.
- `skills` and `interests` store list-oriented profile metadata.

The interface does not define validation rules for dates, email addresses, phone numbers, URLs, employment statuses, or social-link keys. Consumers that require those guarantees must validate or normalize data at their own boundary.

## Team Section Contract

`TeamSection` is the presentation-oriented grouping contract. It carries both the grouping identity and the information needed to render a section header and its members.

| Field | Type | Meaning |
|---|---|---|
| `key` | `string` | Unique bucket key intended for React rendering and section identity. |
| `title` | `string` | Section title for display. |
| `department` | `string` | Department display name. |
| `department_id` | `string \| null` | Department foreign key, or `null` when no resolved department identifier exists. |
| `display_order` | `number` | Ordering value associated with `departments.display_order`. |
| `description` | `string` | Section description for presentation. |
| `members` | `TeamMember[]` | Members assigned to the section. |

The comments in the source establish two important invariants:

- `key`, rather than `department_id`, is the value guaranteed to be unique across sections.
- Sections are sorted using `display_order`; consumers should not rely on department-name sentinels to establish order.

A section can therefore have a meaningful `key` even when `department_id` is `null`, such as when unresolved and department-less profiles share a fallback section.

## Team Data Contract

`TeamData` is the aggregate response shape:

| Field | Type | Meaning |
|---|---|---|
| `founder` | `TeamMember \| null` | The founder profile when one is available, otherwise `null`. |
| `sections` | `TeamSection[]` | The department-oriented sections containing team members. |

The nullable founder field makes the absence of a founder an explicit, valid result rather than an exceptional state. The `sections` field is always an array at the type level, so consumers can render an empty state without handling `undefined`.

```mermaid
flowchart TD
    Response["TeamData response"] --> FounderCheck{{"Founder available?"}}
    FounderCheck -->|"Yes"| FounderView["Render founder TeamMember"]
    FounderCheck -->|"No"| NoFounder["Render without founder"]
    Response --> SectionList["Iterate sections"]
    SectionList --> Order["Use display_order for ordering"]
    Order --> SectionView["Render title, description, and members"]
    SectionView --> MemberView["Render TeamMember fields"]
```

## Retrieval Options

`GetTeamOptions` contains two optional filters:

| Field | Type | Meaning |
|---|---|---|
| `includeInactive` | `boolean` | Requests whether inactive members should be included. |
| `departmentId` | `string` | Restricts retrieval to a department identifier. |

Because both fields are optional, an empty object is a valid options value. The interface does not specify default behavior when either option is omitted, nor does it define how the two filters interact. Those semantics belong to the retrieval implementation.

```typescript
const options: GetTeamOptions = {
  includeInactive: false,
  departmentId: "department-id",
};
```

## Typical Data Flow

The expected use of the contracts is a type flow from retrieval inputs to an aggregate response and then to presentation-level sections.

```mermaid
sequenceDiagram
    participant View as Team View
    participant Loader as Team Retrieval Layer
    participant Source as Team Data Source
    View->>Loader: Request team with GetTeamOptions
    Loader->>Source: Apply optional activity and department filters
    Source-->>Loader: Member records
    Loader-->>View: TeamData with founder and sections
    View->>View: Use section key for stable rendering identity
    View->>View: Use display_order for section order
    View->>View: Render member profile and visibility fields
```

The sequence describes the contract boundary rather than a mandated implementation. The source file itself does not define a loader, data source, HTTP route, GraphQL operation, or grouping algorithm.

## Grouping And Ordering Semantics

The source comments document the most significant behavior expected by consumers:

1. Profiles are represented in `TeamSection.members` after grouping.
2. `department` is the display label, while `department_id` is the foreign-key value.
3. A missing or unresolved department identifier does not make `key` unique by itself.
4. `key` is the stable bucket identity used for React keys.
5. `display_order` supplies section ordering.
6. Department names must not be treated as ordering sentinels.

These rules matter when transforming raw member records into a `TeamData` value. A consumer that reconstructs sections should preserve the distinction between display labels, foreign keys, and rendering keys.

## Privacy And Presentation Considerations

Several fields indicate that the model supports public-facing and internal-facing presentations:

- `is_public` provides an explicit visibility signal.
- Contact details such as `email`, `work_email`, and `phone` are optional.
- Profile text, social links, location, and employment dates are also optional.
- `profile_image_url` may be absent even when a profile exists.

The types do not enforce redaction or authorization. A consumer should apply the appropriate visibility policy before exposing optional personal or contact information. The presence of a field in `TeamMember` should not be interpreted as permission to display it.

## Consumer Guidance

### Rendering A Team

A team consumer should:

1. Treat `founder: null` as a normal no-founder state.
2. Iterate `sections` as the response's grouped presentation model.
3. Use `section.key` as the stable identity for section rendering.
4. Order sections by `display_order` when ordering is needed.
5. Use `department` and `title` for visible labels rather than exposing identifiers.
6. Handle empty `members` arrays without assuming a non-empty department.
7. Respect `is_public` and any application-specific privacy policy before rendering optional profile data.

### Handling Member Names

`first_name` and `last_name` are required, while `full_name` is optional. A consumer can prefer `full_name` when present and otherwise compose a display name from the required name fields. The module does not provide a name-formatting helper, so locale-specific formatting remains a consumer concern.

### Handling Dates And Statuses

Date and status fields are strings without declared formats or enumerated values. Consumers should avoid assuming a particular timestamp parser or status vocabulary unless that behavior is defined by the upstream data contract.

## Example Aggregate Value

The following example shows the relationship between the exported interfaces. It is illustrative only; the module does not provide factory functions or defaults.

```typescript
const team: TeamData = {
  founder: {
    id: "member-1",
    employee_id: "employee-1",
    first_name: "Avery",
    last_name: "Morgan",
    employment_status: "active",
    is_public: true,
    is_manager: true,
    created_at: "2025-01-15T09:00:00Z",
    updated_at: "2025-02-01T09:00:00Z",
  },
  sections: [
    {
      key: "engineering",
      title: "Engineering",
      department: "Engineering",
      department_id: "department-engineering",
      display_order: 10,
      description: "Builds and maintains the product platform.",
      members: [],
    },
  ],
};
```

## Boundaries And Non-Goals

Types Team deliberately does not define:

- How team data is fetched or cached.
- Which API, database, or event source supplies member records.
- How inactive members are identified beyond the `includeInactive` request option.
- The allowed values for employment status or employment type.
- Timestamp, date, URL, email, or phone validation.
- Authorization, redaction, or public-profile enforcement.
- Section construction, deduplication, or sorting implementation.
- React components, hooks, routes, or page layout.

Keeping these concerns outside the type module allows multiple consumers to share the same contracts while retaining control over transport, policy, and presentation behavior.

## Maintenance Considerations

Changes to these interfaces can affect every consumer of `@flamingo-stack/openframe-frontend-core`. In particular:

- Renaming required fields is a breaking contract change.
- Changing optional fields to required fields increases the burden on every producer.
- Removing `key` or changing its uniqueness semantics can break React list rendering.
- Changing `display_order` semantics can alter the visible organization of team sections.
- Narrowing string fields into undocumented literal unions can reject existing integrations.
- Adding personal-data fields should be reviewed alongside visibility and redaction behavior.

When extending the model, preserve the distinction between canonical identifiers, display values, and rendering keys. Document any new invariants in the interface comments so producers and consumers can apply them consistently.

## Summary

Types Team is the shared compile-time vocabulary for team profiles and department-grouped team data. `TeamMember` models people, `TeamSection` models ordered presentation buckets, `TeamData` models the complete response, and `GetTeamOptions` models optional retrieval filters. The module supplies structure and documented invariants, while data access, privacy policy, transformation, and rendering remain the responsibility of consuming layers.
