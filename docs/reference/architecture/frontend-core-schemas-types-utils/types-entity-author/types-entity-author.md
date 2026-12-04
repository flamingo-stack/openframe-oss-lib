# Types Entity Author

The Types Entity Author module defines the shared TypeScript contracts for author information used across OpenFrame content surfaces. It separates a hydrated, relationship-oriented author record from the public author-page view model and represents curated social links attached to an author profile.

The module is located at `openframe-frontend-core/src/types/entity-author.ts` and exports three interfaces:

- `EntityAuthor` — the shared author shape attached to content detail rows and author-aware metadata.
- `AuthorSocialLink` — one ordered social link associated with an author profile.
- `AuthorProfile` — the normalized public author-page model rendered by author detail views.

These interfaces are type declarations only. The module does not fetch data, validate payloads at runtime, hydrate records, or build URLs.

## Module Role

Types Entity Author acts as a boundary between author data supplied by server-side or content-oriented data access layers and UI components that display authors. It supports two related representations:

1. **Hydrated content author data** — `EntityAuthor` is compact enough to be attached to detail rows, bylines, metadata grids, and author links.
2. **Public author-page data** — `AuthorProfile` contains the fields needed to render a complete author page, including biography, company, expertise, and ordered social links.

The distinction lets content records use nullable or optional fields when the available payload is partial, while author pages use a complete, presentation-oriented contract.

## Architecture Overview

```mermaid
flowchart LR
    ContentRecord["Content Detail Record"] --> Hydration["Author Hydration or Entity Join"]
    Hydration --> EntityAuthor["EntityAuthor"]
    EntityAuthor --> Byline["Article Author Byline"]
    EntityAuthor --> Metadata["Metadata Grid Author Cell"]
    EntityAuthor --> AuthorHref["Public Author Link"]
    AuthorDirectory["Author Directory or Public Author DAL"] --> AuthorProfile["AuthorProfile"]
    SocialSource["Curated Profile Social Links"] --> AuthorSocialLink["AuthorSocialLink"]
    AuthorSocialLink --> AuthorProfile
    AuthorProfile --> DetailView["Author Detail View"]
    AuthorProfile --> SocialRow["Social Icon Row"]
```

The two primary shapes are complementary rather than interchangeable. `EntityAuthor` is suitable for embedding author information in another content response. `AuthorProfile` is the complete view model for an author detail route. `AuthorSocialLink` is nested within `AuthorProfile` and preserves the order supplied by the profile relationship.

## Core Type Contracts

### EntityAuthor

`EntityAuthor` represents a hydrated author associated with a content item or another entity. It is designed for reuse across product releases, onboarding guides, and other detail surfaces that need consistent author presentation.

| Field | Type | Required | Purpose |
| --- | --- | --- | --- |
| `id` | `string` | No | Author or profile identifier when the source payload exposes one. |
| `full_name` | `string \| null` | Yes | Display name. The value may be `null` when the source profile has no usable name. |
| `avatar_url` | `string \| null` | Yes | Avatar image URL, or `null` when no avatar is available. |
| `job_title` | `string \| null` | No | Author role or job title when available. |
| `about` | `string \| null` | No | Biography text used by author bylines and other detail-page author presentations. |
| `slug` | `string` | No | Public author-page slug. Its presence indicates that a public author route may be available. |
| `email` | `string \| null` | No | Email address for server or administrative payloads. Public data access layers are expected to omit this field. |

The required `full_name` and `avatar_url` properties intentionally remain nullable. Consumers must handle an author with no display name or avatar instead of assuming either value is populated. The optional `id`, `job_title`, `about`, and `slug` properties support partial hydration and payloads produced for different visibility levels.

`email` is explicitly treated as a sensitive, server-side or administrative field. Public consumers should not add it to browser-facing payloads merely because the interface permits it.

### AuthorSocialLink

`AuthorSocialLink` represents one curated social profile link associated with an author. The interface is intentionally small so it can be used by a social-link row without coupling the type to a particular social network implementation.

| Field | Type | Required | Purpose |
| --- | --- | --- | --- |
| `platform` | `string` | Yes | Platform key consumed by social-icon presentation logic, such as `linkedin` or `x`. |
| `url` | `string` | Yes | Destination URL for the social profile. |
| `username` | `string \| null` | No | Optional human-readable handle or username for display. |

Social links are expected to be supplied in display order. The type does not enforce a platform allowlist, URL format, uniqueness constraint, or ordering rule at runtime; those policies belong to the producing data layer and the consuming UI.

### AuthorProfile

`AuthorProfile` is the public author-page view model. It uses camelCase property names and requires the identity and routing fields needed to render an author detail page.

| Field | Type | Required | Purpose |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Stable author or profile identifier. |
| `slug` | `string` | Yes | Public route segment for the author page. |
| `fullName` | `string` | Yes | Display name shown on the author page. |
| `avatarUrl` | `string \| null` | Yes | Avatar URL, or `null` when no avatar exists. |
| `about` | `string \| null` | Yes | Biography text, or `null` when no biography is available. |
| `jobTitle` | `string \| null` | Yes | Job title, or `null` when not provided. |
| `company` | `string \| null` | Yes | Company name, or `null` when not provided. |
| `knowsAbout` | `string[]` | Yes | Topics or areas of expertise associated with the author. An author with no topics uses an empty array. |
| `socialLinks` | `AuthorSocialLink[]` | Yes | Ordered curated social links for the author page. An author with no links uses an empty array. |

Unlike `EntityAuthor`, `AuthorProfile` uses camelCase names and requires all structural fields. Nullable values represent valid absence of optional profile content; they do not indicate that the property itself may be omitted.

## Representation Boundaries

The module contains an intentional naming and completeness boundary:

| Concern | `EntityAuthor` | `AuthorProfile` |
| --- | --- | --- |
| Primary use | Embedded author data on content or entity records | Full public author page |
| Naming convention | `snake_case` for hydrated content fields | `camelCase` for view-model fields |
| Identity and route | Optional `id` and `slug` | Required `id` and `slug` |
| Biography and role | Optional properties with nullable values | Required nullable properties |
| Email | May appear only on server or admin payloads | Not represented |
| Social links | Not included | Required ordered `socialLinks` collection |
| Expertise topics | Not included | Required `knowsAbout` collection |

There is no conversion function in this module. A data access layer, adapter, or page-level loader must map one representation to another when a content author needs to become an author-page model. That mapping should explicitly handle naming changes, missing values, public-slug eligibility, and removal of sensitive fields.

## Data Flow

```mermaid
flowchart TD
    Source["Profile and Content Data"] --> Gate["Visibility and Payload Selection"]
    Gate --> Hydrated["EntityAuthor Payload"]
    Hydrated --> ContentUI["Byline, Metadata, and Author Link"]
    Gate --> PublicRecord["Public Author Record"]
    PublicRecord --> ProfileMap["AuthorProfile Mapping"]
    SocialRows["Ordered Social Link Rows"] --> LinkMap["AuthorSocialLink Mapping"]
    LinkMap --> ProfileMap
    ProfileMap --> AuthorPage["Author Detail Page"]
    ProfileMap --> SocialPresentation["Social Link Presentation"]
```

A typical flow is:

1. A content or profile source supplies author and profile fields.
2. A server-side or data-access boundary applies visibility rules, including whether a public slug is available.
3. Content detail responses expose the compact `EntityAuthor` shape.
4. Public author-page loaders construct `AuthorProfile` and map social relationship rows to `AuthorSocialLink` values.
5. UI components render names, avatars, biographies, links, expertise, and social destinations without depending on the original persistence schema.

## Component Interaction

```mermaid
sequenceDiagram
    participant Content as Content Detail Loader
    participant Hydrator as Author Hydration Layer
    participant Row as Content Author Row
    participant Profile as Public Author Loader
    participant View as Author Detail View
    Content->>Hydrator: Resolve author for a detail record
    Hydrator-->>Row: Attach EntityAuthor
    Row-->>View: Render byline and author link
    Profile->>Profile: Map public profile and ordered social rows
    Profile-->>View: Provide AuthorProfile
    View->>View: Render profile fields and AuthorSocialLink entries
```

The sequence shows that `EntityAuthor` is attached to another record, while `AuthorProfile` is delivered as the primary model for a public author view. The type module itself participates only at compile time; the loaders and views perform the runtime work.

## Usage Guidance

### Choosing a Type

Use `EntityAuthor` when author data is nested inside another response or when the consumer needs only author identity, presentation metadata, biography, or a public link. Use `AuthorProfile` when rendering the dedicated author page. Use `AuthorSocialLink` for individual social entries or when defining a collection that will become `AuthorProfile.socialLinks`.

### Handling Missing Values

- Render a fallback when `full_name` or `avatar_url` is `null` on `EntityAuthor`.
- Treat an absent `slug` as an indication that a public author link may not be available.
- Do not expose `email` to public clients; its optional presence exists for server or administrative responses.
- Treat `null` profile fields in `AuthorProfile` as intentional empty states.
- Render empty states for empty `knowsAbout` and `socialLinks` arrays.

### Preserving Ordering

The `AuthorProfile.socialLinks` documentation states that links are ordered by display order. Consumers should render the array in the received order and should not alphabetize or reorder it unless product requirements explicitly call for a different presentation.

### Keeping Public and Internal Shapes Separate

Avoid using `AuthorProfile` as a direct substitute for `EntityAuthor`. The types differ in field naming, requiredness, and visibility. In particular, public author-page data should not inherit the server-only `email` field, and an embedded content author should not be forced to provide the complete author-page shape.

## Validation and Runtime Responsibilities

Because the module exports interfaces, TypeScript removes these contracts at runtime. The following responsibilities remain outside this module:

- Checking that URLs are valid and safe to render.
- Restricting `platform` to supported social networks.
- Determining whether a profile is public or eligible for a public author slug.
- Ordering social links by their persisted display order.
- Omitting sensitive fields from public responses.
- Converting database naming conventions to public view-model naming conventions.
- Supplying fallback values for missing names, avatars, biographies, or job titles.

Runtime schemas or boundary validation should be applied where untrusted API, database, or external integration data enters the application.

## Maintenance Considerations

Changes to these interfaces can affect every content surface that renders an author. Before changing a field:

1. Identify whether the field is used by embedded content rows, public author pages, or both.
2. Preserve the visibility distinction around `email` and `slug`.
3. Consider backward compatibility for consumers that receive partial `EntityAuthor` payloads.
4. Keep `AuthorProfile` complete enough for author detail rendering without requiring persistence-layer fields.
5. Update adapters and runtime validation whenever a field is renamed, becomes nullable, or changes collection semantics.

The module has no child modules and no runtime dependencies. Its integration surface is the set of consumers that import the three exported interfaces from `entity-author.ts`.
