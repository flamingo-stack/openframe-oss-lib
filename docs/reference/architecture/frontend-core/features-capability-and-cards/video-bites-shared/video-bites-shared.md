# Video Bites Shared

The Video Bites Shared module is a server-safe TypeScript leaf for the video-bites surface in `openframe-frontend-core`. It centralizes the public section title, author-to-profile adaptation, program-item fallback logic, and the two ordering policies used by video-bites consumers.

The module intentionally has no React imports and does not opt into client rendering. It is published as the `@flamingo-stack/openframe-frontend-core/components/features/video-bites-shared` subpath so server-side data-access code can reuse the same rules without importing the client-only video strip or player graph.

[View the source file](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-bites-shared.ts)

## Responsibilities

Video Bites Shared provides four related responsibilities:

- Defines the canonical `Key Moments` section title.
- Converts repository author records into the display profile expected by the video-bites hover overlay.
- Resolves a program item's display profile from its internal author first and its first provider-synced host second.
- Supplies null-safe comparators for ordinary recency and featured recency.

The module is a policy boundary rather than a visual component. Rendering remains with client-side consumers such as the video-bites strip, while server-side consumers can apply identical mapping and ordering behavior.

## Architectural Role

The module sits between content data and video-bites presentation. It depends on the shared `VideoTeaser` type from the video-processing types and exposes plain data structures and pure functions to both server and client code.

```mermaid
flowchart LR
    ContentData["Author, host, and video teaser data"] --> SharedRules["Video Bites Shared"]
    SharedRules --> ProfileData["VideoBiteStripProfile"]
    SharedRules --> OrderedBites["Ordered VideoTeaser arrays"]
    ProfileData --> ClientStrip["Client video-bites strip"]
    OrderedBites --> ServerDal["Featured or hub data access"]
    OrderedBites --> AdminEditor["Hub admin editor"]
```

### Server-Safe Design

The implementation contains no React imports, hooks, JSX, or client directive. This allows a server-side featured-video-bites data-access layer to import the adapter and comparators without pulling client-only modules into a server bundle.

Client components and feature barrels may re-export these definitions, but the shared module remains the single source of truth. Consumers should import the published subpath when they need these rules without the broader feature graph.

## Public API

### `DEFAULT_VIDEO_BITES_TITLE`

`DEFAULT_VIDEO_BITES_TITLE` is the canonical section title:

```typescript
export const DEFAULT_VIDEO_BITES_TITLE = 'Key Moments';
```

Use this constant wherever the unified bites section title is displayed or generated. Duplicating the string in a consumer risks inconsistent labels if the product wording changes.

### `VideoBiteStripProfile`

`VideoBiteStripProfile` is the display-oriented author shape consumed by the strip's hover overlay:

```typescript
interface VideoBiteStripProfile {
  name: string;
  avatarUrl?: string | null;
  subtitle?: string | null;
}
```

The shape is intentionally compatible with the overlay's `UserDisplay` input. `name` is required because a profile without a display name is not useful to the overlay; avatar and subtitle values are optional and nullable because source records may omit them.

### `toStripProfile`

`toStripProfile` adapts a repository-wide author or profile row into `VideoBiteStripProfile`.

```typescript
function toStripProfile(
  p?: {
    full_name?: string | null;
    avatar_url?: string | null;
    job_title?: string | null;
  } | null,
  fallbackSubtitle?: string | null,
): VideoBiteStripProfile | null
```

Behavior:

1. If the input is absent or `full_name` is empty or null, the function returns `null`.
2. Otherwise, `full_name` becomes `name`.
3. `avatar_url` becomes `avatarUrl`, preserving a missing value as `null`.
4. `job_title` becomes `subtitle` when present.
5. `fallbackSubtitle` is used only when `job_title` is absent.
6. If neither subtitle source exists, `subtitle` is `null`.

Returning `null` instead of `{ name: '' }` is intentional. It lets callers use explicit fallback chains such as `profile ?? fallback` and safely handles partially populated author stubs.

### `ProgramAuthorRef`

`ProgramAuthorRef` is the client-safe subset of an author record hydrated onto program items:

```typescript
interface ProgramAuthorRef {
  id?: string | null;
  full_name?: string | null;
  avatar_url?: string | null;
  job_title?: string | null;
}
```

The type excludes email and other private author data because this shape can be serialized into public payloads. The optional fields reflect partially hydrated records and nullable database values.

### `programItemToStripProfile`

`programItemToStripProfile` resolves the overlay profile for a program item.

```typescript
function programItemToStripProfile(item: {
  author?: ProgramAuthorRef | null;
  hosts?: ReadonlyArray<{
    name?: string | null;
    avatar_url?: string | null;
  }> | null;
}): VideoBiteStripProfile | null
```

Resolution order:

1. Adapt `item.author` with `toStripProfile`.
2. If the author has a usable name, return that profile.
3. Otherwise inspect the first provider-synced host in `item.hosts`.
4. Adapt that host as a profile without a subtitle.
5. Return `null` if neither source contains a usable name.

The internal author wins over the provider host. This preserves the repository's canonical author identity while retaining a useful fallback for podcast episodes and webinars whose provider data contains speakers or hosts.

### `sortBitesByCreatedAtDesc`

`sortBitesByCreatedAtDesc` orders `VideoTeaser` values by `created_at`, newest first.

```typescript
function sortBitesByCreatedAtDesc(a: VideoTeaser, b: VideoTeaser): number
```

Missing dates sort last:

- Both dates missing: preserve their relative order by returning `0`.
- Only `a.created_at` missing: place `a` after `b`.
- Only `b.created_at` missing: place `b` after `a`.
- Both dates present: compare their parsed timestamps in descending order.

Use it on a copied array when the input must remain unchanged:

```typescript
const newestFirst = [...bites].sort(sortBitesByCreatedAtDesc);
```

The comparator is shared by the strip, hub admin editor, and hub featured data-access path for ordinary created-time ordering.

### `sortBitesByFeaturedAtDesc`

`sortBitesByFeaturedAtDesc` orders featured bites by `featured_at`, newest feature action first.

```typescript
function sortBitesByFeaturedAtDesc(a: VideoTeaser, b: VideoTeaser): number
```

Missing feature timestamps sort last. Unlike created-time ordering, this comparator deliberately has no fallback to `created_at`. Featured surfaces must rank by the timestamp written when an administrator features the bite; otherwise an older bite can be displaced by newer content before a surface cap is applied, making the feature action appear ineffective.

## Data Flow

```mermaid
flowchart TD
    Program["Program item"] --> AuthorCheck{"Internal author has a name?"}
    AuthorCheck -->|"Yes"| AuthorAdapter["toStripProfile(author)"]
    AuthorCheck -->|"No"| HostCheck{"First host has a name?"}
    HostCheck -->|"Yes"| HostAdapter["toStripProfile(host)"]
    HostCheck -->|"No"| NoProfile["Return null"]
    AuthorAdapter --> Profile["VideoBiteStripProfile"]
    HostAdapter --> Profile
```

The adapter deliberately normalizes both source paths into the same output shape. Consumers do not need to know whether the displayed person came from the internal profile relationship or a provider-synced host record.

## Ordering Policies

The module defines two distinct ordering policies because “newest” has different meanings in different surfaces.

```mermaid
flowchart TD
    Bites["Video teaser collection"] --> Surface{"Target surface"}
    Surface -->|"General or admin recency"| CreatedSort["sortBitesByCreatedAtDesc"]
    Surface -->|"Featured aggregation or featured strip"| FeaturedSort["sortBitesByFeaturedAtDesc"]
    CreatedSort --> CreatedResult["Newest content first, missing dates last"]
    FeaturedSort --> FeaturedResult["Newest feature action first, missing stamps last"]
```

### Created-Time Ordering

Created-time ordering answers: “Which bites were published most recently?” It is appropriate for general lists and administrative views where content age is the ranking criterion.

### Featured-Time Ordering

Featured-time ordering answers: “Which bites were most recently selected for prominence?” It is required for featured aggregations and their strips. A feature timestamp is the explicit editorial signal and must not be replaced with content creation time.

## Component Interaction

```mermaid
sequenceDiagram
    participant Source as "Content source"
    participant Shared as "Video Bites Shared"
    participant DAL as "Server data access"
    participant Strip as "Video-bites strip"
    Source->>DAL: "Load teasers and author or host data"
    DAL->>Shared: "Map profiles and apply featured ordering"
    Shared-->>DAL: "Profiles and ordered teasers"
    DAL->>Strip: "Provide serialized video-bites data"
    Strip->>Shared: "Reuse profile adapter and display ordering"
    Shared-->>Strip: "Consistent overlay profiles and list order"
```

The sequence illustrates why the module must remain free of client-only dependencies: the same pure rules are used before serialization on the server and during client-side composition without defining a second mapping or sorting implementation.

## Usage Guidance

### Prefer the Shared Adapter

Use `toStripProfile` for every author-to-overlay conversion. Do not manually map `full_name`, `avatar_url`, and `job_title` in a consumer. Centralizing the mapping preserves subtitle precedence and the null-on-missing-name contract.

### Preserve Fallback Semantics

Treat a `null` result as “no usable profile.” Do not convert it into an empty profile. This enables callers to select a different fallback, such as a generic visual treatment or another source's profile.

### Select the Comparator by Meaning

Choose the comparator based on the surface's product semantics:

- Use `sortBitesByCreatedAtDesc` for publication recency.
- Use `sortBitesByFeaturedAtDesc` for editorial or featured recency.

Do not rank featured surfaces by `created_at`, and do not add a created-time fallback to featured ordering.

### Avoid In-Place Mutation When Needed

JavaScript's `sort` mutates its input array. If the source collection is shared, derived from immutable state, or reused by another consumer, sort a shallow copy as shown below:

```typescript
const ordered = [...videoBites].sort(sortBitesByFeaturedAtDesc);
```

## Edge Cases

| Input condition | Result |
| --- | --- |
| Missing author object | Author mapping returns `null`; program mapping checks hosts |
| Author with null or empty `full_name` | Author mapping returns `null` |
| Author with no avatar | Profile has `avatarUrl: null` |
| Author with no job title and no fallback subtitle | Profile has `subtitle: null` |
| Empty host list | Program mapping returns `null` if the author also fails |
| First host has no name | Program mapping returns `null`; it does not search later hosts |
| Both created dates missing | Created-time comparator returns `0` |
| One created date missing | Missing date sorts last |
| Both featured dates missing | Featured-time comparator returns `0` |
| One featured date missing | Missing feature stamp sorts last |

## Maintenance Considerations

- Keep this module as a leaf: adding React or client-only imports would undermine server-side reuse.
- Preserve one definition for each public title, adapter, profile type, and comparator.
- Treat `VideoBiteStripProfile` as a serialized display contract; avoid adding private author fields.
- When changing profile precedence or ordering semantics, update all server and client consumers together because this module is their shared policy boundary.
- Validate any changes against program items with missing author data, provider-only hosts, missing timestamps, and stale records from an incomplete deployment.

## Summary

Video Bites Shared is the normalization and ranking layer for the video-bites feature. It keeps the server bundle safe, provides a single author-profile mapping contract, preserves an internal-author-first fallback strategy, and distinguishes publication recency from editorial feature recency. Client strips, administrative views, and server-side featured data access can therefore present the same content consistently without importing or duplicating presentation code.
