# Types Entity Author

The Types Entity Author module defines the shared TypeScript models used to represent content authors across OpenFrame frontend surfaces. It separates three related concerns: hydrated author data attached to content records, curated social links, and the public author-page view model rendered by author detail experiences.

The module contains three exported interfaces:

- `EntityAuthor` — the normalized author shape used on content rows, bylines, metadata grids, and author-page links.
- `AuthorSocialLink` — one ordered social identity associated with an author profile.
- `AuthorProfile` — the complete public author-page view model consumed by the author detail experience.

## Module Scope

Types Entity Author is a contract-only module. It does not fetch data, transform records, render components, or enforce authorization. Its value is consistency: author data from different content and directory sources can converge on the same shapes before being passed to presentation components.

The source module is `openframe-frontend-core/src/types/entity-author.ts` in the published `@flamingo-stack/openframe-frontend-core` package.

## Architecture Overview

The module sits between content hydration or author-directory data and frontend presentation. Content-oriented payloads use `EntityAuthor`; profile pages use `AuthorProfile`; social-profile rows use `AuthorSocialLink`.

```mermaid
flowchart LR
    ContentSources["Content Sources"] --> AuthorHydration["Author Hydration"]
    AuthorHydration --> EntityAuthor["EntityAuthor"]
    AuthorDirectory["Author Directory"] --> AuthorProfile["AuthorProfile"]
    AuthorProfile --> AuthorDetail["Author Detail View"]
    AuthorSocialLink["AuthorSocialLink"] --> AuthorProfile
    EntityAuthor --> ContentViews["Bylines and Metadata Views"]
    AuthorSocialLink --> SocialRow["Social Icon Row"]
```

### Contract Boundaries

| Contract | Primary role | Shape style | Typical consumer |
| --- | --- | --- | --- |
| `EntityAuthor` | Represents an author embedded in content or detail-row data | snake_case field names aligned with hydrated payloads | Bylines, metadata grids, author links |
| `AuthorSocialLink` | Represents one curated social account | Small normalized record | Social-link rows on author pages |
| `AuthorProfile` | Represents a public author page | camelCase view-model fields | Author detail view |

The distinction between `EntityAuthor` and `AuthorProfile` is intentional. `EntityAuthor` is compact and can be partially populated, while `AuthorProfile` is a page-level model with required identity, profile, and social-link fields.

## `EntityAuthor`

`EntityAuthor` is the shared hydrated author shape attached to content detail rows. The source comments identify product releases, onboarding guides, metadata-grid author cells, bylines, and author-page links as its intended surfaces.

```typescript
export interface EntityAuthor {
  id?: string;
  full_name: string | null;
  avatar_url: string | null;
  job_title?: string | null;
  about?: string | null;
  slug?: string;
  email?: string | null;
}
```

### Field Reference

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | No | Internal or directory identifier when the source provides one. |
| `full_name` | `string \| null` | Yes | Display name. The property is always present, but the value may be unavailable. |
| `avatar_url` | `string \| null` | Yes | Avatar location. The property is always present, but an avatar may not exist. |
| `job_title` | `string \| null` | No | Author role or title. |
| `about` | `string \| null` | No | Biography text used by article-author bylines and similar detail-page sections. |
| `slug` | `string` | No | Public author-page slug. Its presence indicates that a public author route can be linked from the payload. |
| `email` | `string \| null` | No | Server or administrative email field. Public data access layers are expected to omit it. |

### Required Versus Optional Values

The interface uses two different forms of absence:

- A required nullable field, such as `full_name`, means consumers can rely on the property existing but must handle a missing value.
- An optional field, such as `slug` or `about`, means the producing payload may omit the property entirely. Consumers should handle both an absent property and a present `null` value where the type permits `null`.

This distinction is particularly important for public and administrative payloads. `email` is explicitly marked as server/admin-only, while `slug` is only present when the public-author eligibility gate succeeds.

## `AuthorSocialLink`

`AuthorSocialLink` models a curated social account attached to an author profile. The source comments describe these links as coming from the `profile_social_links` host junction and being ordered by `display_order`.

```typescript
export interface AuthorSocialLink {
  platform: string;
  url: string;
  username?: string | null;
}
```

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `platform` | `string` | Yes | Platform key used by social-icon presentation, such as `linkedin` or `x`. |
| `url` | `string` | Yes | Destination URL for the social profile. |
| `username` | `string \| null` | No | Optional display handle or username. |

The interface intentionally keeps `platform` open-ended rather than restricting it to a local union. This allows the profile data layer to carry additional platform keys without changing the shared contract. Presentation code is responsible for deciding whether a platform key has a supported icon or fallback behavior.

## `AuthorProfile`

`AuthorProfile` is the public author-page view model. It is described as the model rendered by the author detail experience and is designed for embedders to construct from whichever author directory they use.

```typescript
export interface AuthorProfile {
  id: string;
  slug: string;
  fullName: string;
  avatarUrl: string | null;
  about: string | null;
  jobTitle: string | null;
  company: string | null;
  knowsAbout: string[];
  socialLinks: AuthorSocialLink[];
}
```

### Field Reference

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable author identifier. |
| `slug` | `string` | Public URL segment for the author page. |
| `fullName` | `string` | Required display name for the profile page. |
| `avatarUrl` | `string \| null` | Avatar location, or `null` when no avatar is available. |
| `about` | `string \| null` | Biography text, or `null` when no biography is available. |
| `jobTitle` | `string \| null` | Author role or title, or `null` when not supplied. |
| `company` | `string \| null` | Associated company, or `null` when not supplied. |
| `knowsAbout` | `string[]` | Topics or areas of expertise. The collection is always present and may be empty. |
| `socialLinks` | `AuthorSocialLink[]` | Curated social links in display order. The collection is always present and may be empty. |

Unlike `EntityAuthor`, all identity and page-routing fields required by the public author view are non-optional. A conversion layer should therefore validate or supply `id`, `slug`, and `fullName` before constructing an `AuthorProfile`.

## Data Flow

The normal flow begins with a content or directory payload, continues through a hydration or mapping step, and ends at a byline, metadata cell, author link, or profile page.

```mermaid
flowchart TD
    SourcePayload["Content or Directory Payload"] --> Normalize["Normalize Author Fields"]
    Normalize --> EntityContract["EntityAuthor Contract"]
    EntityContract --> DetailSurface["Content Detail Surface"]
    EntityContract --> PublicGate{{"Public Author Eligible?"}}
    PublicGate -->|"No"| EmbeddedOnly["Embedded Author Data"]
    PublicGate -->|"Yes"| ProfileMapping["Build AuthorProfile"]
    ProfileMapping --> SocialLinks["Attach Ordered Social Links"]
    SocialLinks --> ProfileSurface["Public Author Page"]
```

### Public Author Eligibility

The module comments document a public-author gate based on real profile records. The type itself does not implement that gate; it records its result through field availability:

- `EntityAuthor.slug` is optional because a public author-page slug is only supplied when the gate passes.
- `AuthorProfile.slug` is required because a profile page cannot be represented without its public route segment.
- `EntityAuthor.email` is optional and intended only for server/admin payloads, preventing the public model from requiring or exposing it.

## Component Interaction

```mermaid
sequenceDiagram
    participant Hub as Content Hub
    participant Hydrator as Author Hydrator
    participant Record as Content Record
    participant View as Frontend View
    participant Profile as Author Detail View

    Hub->>Hydrator: Supply content and profile data
    Hydrator->>Record: Attach EntityAuthor
    Record->>View: Render author name, avatar, and metadata
    View->>Profile: Follow slug when a public author page exists
    Profile->>Profile: Render AuthorProfile and ordered socialLinks
```

The types establish the boundaries in this interaction but do not prescribe transport, persistence, routing, or rendering implementations.

## Naming And Mapping Conventions

The two author models use different naming conventions because they represent different boundaries:

- `EntityAuthor` uses `full_name`, `avatar_url`, and `job_title`, matching the hydrated content and profile data shape described by the source comments.
- `AuthorProfile` uses `fullName`, `avatarUrl`, and `jobTitle`, matching a frontend page view model.
- `AuthorSocialLink` is shared by both boundaries and uses neutral names because it is already a frontend-facing nested model.

A mapping from an embedded author to a public profile should be explicit rather than relying on structural assignment. For example, `full_name` must be mapped to `fullName`, and `avatar_url` must be mapped to `avatarUrl`.

```typescript
function toAuthorProfile(
  author: EntityAuthor,
  socialLinks: AuthorSocialLink[],
  company: string | null,
  knowsAbout: string[],
): AuthorProfile | null {
  if (!author.id || !author.slug || !author.full_name) {
    return null;
  }

  return {
    id: author.id,
    slug: author.slug,
    fullName: author.full_name,
    avatarUrl: author.avatar_url,
    about: author.about ?? null,
    jobTitle: author.job_title ?? null,
    company,
    knowsAbout,
    socialLinks,
  };
}
```

This example illustrates the contract boundary only. The module itself exports interfaces, not this conversion function.

## Usage Guidance

### Rendering An Embedded Author

When rendering a content record, treat `full_name` and `avatar_url` as present properties that can still contain `null`. Use `slug` only when it is available, and do not assume that every embedded author has a public profile page.

### Rendering A Public Author Profile

When rendering an `AuthorProfile`:

1. Use `fullName` as the required heading or byline name.
2. Render an avatar fallback when `avatarUrl` is `null`.
3. Render biography and job title conditionally because both can be `null`.
4. Treat `knowsAbout` as an already-normalized list and handle an empty list.
5. Preserve the order of `socialLinks` when rendering social identities.

### Handling Social Links

Use `platform` as the presentation key and `url` as the navigation destination. The optional `username` can provide visible link text, but a missing username should not prevent the link from rendering.

### Protecting Server-Only Data

Do not copy `EntityAuthor.email` into public author-page models. The source contract explicitly identifies the field as server/admin-only and notes that public data access layers strip it.

## Invariants And Edge Cases

- `EntityAuthor.full_name` and `EntityAuthor.avatar_url` are required properties but nullable values.
- `EntityAuthor.slug` is not guaranteed; content can have an author without a public author page.
- `EntityAuthor.email` may be available in privileged responses but should not be treated as public profile data.
- `AuthorProfile.slug` is required, so profile construction should occur only after public-author eligibility has been established.
- `AuthorProfile.socialLinks` is always an array. An author with no curated links should use an empty array rather than `null`.
- `AuthorProfile.knowsAbout` is always an array and may be empty.
- Social-link ordering is meaningful and should not be lost during mapping or sorting.
- The interfaces do not validate URL schemes, platform names, slug formats, or biography content. Those checks belong to the producing or consuming layer.

## Testing Considerations

Tests around this module should focus on contract boundaries rather than implementation behavior:

- Verify that an embedded author with a missing `slug` renders without an author-page link.
- Verify that nullable names and avatars produce the intended fallback behavior.
- Verify that server/admin `email` data is not exposed by public profile mapping.
- Verify that snake_case embedded fields map correctly to camelCase profile fields.
- Verify that social links retain their source order.
- Verify that empty `knowsAbout` and `socialLinks` arrays are accepted.
- Verify that profile construction rejects records missing required `id`, `slug`, or `fullName` data.

## Relationship To The Frontend Library

Types Entity Author is part of the frontend-core type surface. Consumers should import the exported interfaces from the package entry points configured by their application rather than duplicating author shapes locally. Keeping these contracts centralized prevents drift between content bylines, metadata grids, author links, and public author pages.

## Summary

Types Entity Author provides a small but cross-cutting author contract layer:

- `EntityAuthor` standardizes hydrated author data attached to content.
- `AuthorSocialLink` standardizes ordered social-profile links.
- `AuthorProfile` defines the complete public author-page view model.

The module intentionally leaves fetching, authorization, validation, mapping, and rendering to surrounding layers. Its primary architectural role is to make author data predictable across content detail surfaces and public profile experiences.
