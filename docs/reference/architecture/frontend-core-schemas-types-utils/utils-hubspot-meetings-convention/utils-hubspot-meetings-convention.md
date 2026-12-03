# Utils Hubspot Meetings Convention

The Utils Hubspot Meetings Convention module is the server-safe, framework-independent policy layer for interpreting HubSpot meeting-link names. It turns a human-editable link name into directory metadata, determines whether a link is eligible for a booking-page directory, and produces the normalized audience key used for grouping.

The convention deliberately assigns no meaning to HubSpot URL slugs. Slugs are treated as opaque, immutable URL identities. All directory semantics are carried by the link name:

```text
Title | Short description | Audience Label
```

A name with a usable audience segment opts into the directory. A name without one remains reachable through its native deep-link path but is not listed in the booking-page directory.

## Module Scope

The module contains pure string rules and constants. It has no React dependency, no HubSpot API dependency, no network access, and no persistence. That makes it suitable for shared use in route validation, server-side data access, directory construction, and client-side booking-page rendering.

The module exposes five policy primitives and one public result shape:

| Primitive | Responsibility |
| --- | --- |
| `SCHEDULING_SLUG_SHAPE` | Defines the accepted shape of a normalized path slug. |
| `MAX_MONTH_OFFSET` | Limits availability-month navigation to offsets from zero through eleven. |
| `normalizeSchedulingSlug` | Trims and lowercases a slug for consistent map keys and lookups. |
| `isValidSchedulingSlug` | Validates a slug after applying the module’s normalization rule. |
| `parseSchedulingLinkName` | Converts a HubSpot link name into title, description, and audience metadata. |
| `isListedSchedulingName` | Determines whether the name opts into the booking directory. |
| `schedulingAudienceKey` | Converts an audience label into the stable grouping key. |

## Architecture Overview

The module is intentionally a small policy boundary. Inputs enter as either a slug or a link name, pass through deterministic normalization and validation, and produce values consumed by booking-page infrastructure.

```mermaid
flowchart LR
    NameInput["HubSpot Link Name"] --> Parser["parseSchedulingLinkName"]
    Parser --> Parsed["Parsed Link Metadata"]
    Parsed --> Listing["isListedSchedulingName"]
    Parsed --> Grouping["schedulingAudienceKey"]
    Listing --> Directory["Booking Directory Eligibility"]
    Grouping --> DirectoryGroups["Audience Groups"]
    SlugInput["Deep-Link Slug"] --> Normalize["normalizeSchedulingSlug"]
    Normalize --> SlugValidation["isValidSchedulingSlug"]
    SlugValidation --> Lookup["Path Lookup Safety"]
```

The directory and deep-link paths are separate concerns. Audience metadata controls discoverability, while slug validation protects path resolution. A slug never determines whether a link is listed or how it is grouped.

## Naming Convention

A link name is interpreted as a pipe-delimited sequence:

```text
Title | Description | Audience Label
```

The first three logical segments have these meanings:

1. **Title** is the first segment and becomes the primary display title.
2. **Description** is the second segment and becomes supporting copy when non-empty.
3. **Audience Label** is the third and later content and acts as the directory opt-in marker and display label.

The parser splits on every pipe. The first segment is the title, the second is the description, and all remaining segments are joined back together with pipes as the audience label. This preserves additional pipes in the audience portion instead of silently discarding them.

```mermaid
flowchart TD
    RawName["Raw Link Name"] --> Split["Split on Pipe Characters"]
    Split --> First["First Segment becomes Title"]
    Split --> Second["Second Segment becomes Description"]
    Split --> Remaining["Remaining Segments become Audience Label"]
    First --> TrimTitle["Trim Whitespace"]
    Second --> NullDescription["Empty Description becomes null"]
    Remaining --> NullAudience["Empty Audience becomes null"]
    TrimTitle --> Result["ParsedSchedulingLinkName"]
    NullDescription --> Result
    NullAudience --> Result
```

### Parsing Rules

`parseSchedulingLinkName` applies the following rules:

- A name with no pipe is returned as a trimmed title with `description: null` and `audienceLabel: null`.
- The title is trimmed. If the first segment is empty, the trimmed original name is used as a fallback title.
- The description is trimmed. An empty description becomes `null`.
- If a third segment exists, all segments from the third onward are joined with `|`, trimmed, and returned as the audience label.
- An absent or empty audience segment becomes `null`.
- The parser does not slugify, validate, or otherwise interpret the title or description.

### Parsing Examples

| Input | Title | Description | Audience Label |
| --- | --- | --- | --- |
| `Book a demo` | `Book a demo` | `null` | `null` |
| `Book a demo \| Product overview` | `Book a demo` | `Product overview` | `null` |
| `Book a demo \| Product overview \| Prospect Investors` | `Book a demo` | `Product overview` | `Prospect Investors` |
| `Book a demo \| \| OpenFrame Users` | `Book a demo` | `null` | `OpenFrame Users` |
| `Book a demo \| Product \| Prospect \| Investors` | `Book a demo` | `Product` | `Prospect \| Investors` |
| ` \| Details` | `Details` | `Details` | `null` |

The pipe characters in the table are escaped for Markdown readability. The parser itself receives ordinary string values and splits them on the literal `|` character.

## Directory Listing Policy

A meeting link is listed when its audience label produces a non-empty audience key. The listing predicate does not implement a second rule; it parses the name and delegates to `schedulingAudienceKey`.

This delegation is important because it guarantees that listing and grouping cannot disagree. If the grouping key is `null`, the link is unlisted. If the grouping key is non-null, the link is eligible for the directory.

```mermaid
flowchart TD
    LinkName["Meeting Link Name"] --> ParseName["Parse Link Name"]
    ParseName --> Audience["Read Audience Label"]
    Audience --> Key["Create Audience Key"]
    Key --> HasKey{{"Non-empty Key?"}}
    HasKey -->|"Yes"| Listed["Listed in Booking Directory"]
    HasKey -->|"No"| Unlisted["Not Listed"]
    Unlisted --> DeepLink["Still Bookable through Native Deep Link"]
```

An unlisted link is not disabled or deleted. It simply does not appear in the directory generated from audience groups. This supports private, legacy, or intentionally direct-only booking links while retaining normal path-based booking behavior.

## Audience Grouping

`schedulingAudienceKey` creates a stable, URL-like key from an audience label:

1. Convert the label to lowercase.
2. Replace every run of non-ASCII-alphanumeric characters with a hyphen.
3. Remove leading and trailing hyphens.
4. Return the resulting key, or `null` if no characters remain.

For example, `Prospect Investors` becomes `prospect-investors`. Different labels that normalize to the same key share a group. The grouping key is derived from the editable audience label, never from the opaque HubSpot slug.

```mermaid
flowchart LR
    Label["Audience Label"] --> Lower["Lowercase"]
    Lower --> Replace["Replace Non-alphanumeric Runs with Hyphens"]
    Replace --> Trim["Trim Leading and Trailing Hyphens"]
    Trim --> KeyResult["Audience Group Key or null"]
```

### Audience-Key Examples

| Audience Label | Result |
| --- | --- |
| `Prospect Investors` | `prospect-investors` |
| `OpenFrame Users` | `openframe-users` |
| `  Internal / Partners  ` | `internal-partners` |
| `!!!` | `null` |
| `   ` | `null` |
| `A_B` | `a-b` |

Because the implementation uses the ASCII range `a-z` and `0-9`, non-ASCII letters are treated as separators rather than preserved in the key. Callers should choose audience labels that produce readable ASCII keys when those keys are exposed in routes, URLs, or identifiers.

## Slug Safety Rules

The slug utilities serve path-resolution safety only. They do not encode the meeting-link naming convention.

`normalizeSchedulingSlug` is the single normalization rule for map keys and lookups. It trims surrounding whitespace and lowercases the entire slug. It does not remove internal whitespace, collapse separators, or replace unsupported characters.

`isValidSchedulingSlug` normalizes the input and then checks it against `SCHEDULING_SLUG_SHAPE`:

```text
^[a-z0-9-]+(/[a-z0-9-]+)*$
```

The accepted form is one or more lowercase kebab-like segments separated by `/`. Examples include `demo`, `sales-demo`, and `team/demo`. Empty segments, query strings, uppercase characters after normalization concerns, spaces, underscores, and punctuation outside letters, digits, and hyphens are rejected by the shape guard.

```mermaid
flowchart TD
    InputSlug["Slug Input"] --> TrimLower["Trim and Lowercase"]
    TrimLower --> ShapeCheck["Match Slash-separated Kebab Segments"]
    ShapeCheck --> Valid{{"Shape Valid?"}}
    Valid -->|"Yes"| Safe["Safe for Path Lookup"]
    Valid -->|"No"| Reject["Reject as Invalid Deep-link Input"]
```

Slug validity must not be used as a directory-listing check. A valid slug can refer to an unlisted link, and an audience label can make a link listable without changing the slug.

## Availability Paging Boundary

`MAX_MONTH_OFFSET` is `11`. It defines the upper bound for availability-month paging used by the surrounding booking experience, including widget navigation, route validation, and data-access-layer clamping.

The module does not itself clamp or reject a month offset. It provides the shared limit so callers can apply the same boundary consistently. Consumers should treat zero as the current month offset and eleven as the final permitted offset unless their surrounding contract explicitly defines a different lower bound.

## Component Interaction

The principal interaction is a pure-function pipeline. Parsing is performed once when a name needs structured metadata. Listing calls the same parser and then derives the audience key. Grouping callers can use the audience label directly when they need the key without changing the original display label.

```mermaid
sequenceDiagram
    participant Directory as Booking Directory
    participant Convention as Utils Hubspot Meetings Convention
    participant Name as Link Name
    Directory->>Convention: parseSchedulingLinkName(name)
    Convention-->>Directory: title, description, audienceLabel
    Directory->>Convention: isListedSchedulingName(name)
    Convention->>Convention: schedulingAudienceKey(audienceLabel)
    Convention-->>Directory: listed or unlisted
    Directory->>Convention: schedulingAudienceKey(audienceLabel)
    Convention-->>Directory: audience group key or null
```

The functions have no mutable state, so repeated calls with the same input return the same result. Callers do not need to coordinate initialization or inject a HubSpot client.

## End-to-End Processing Flow

The following flow shows how a booking page can use both conventions without conflating them:

```mermaid
flowchart TD
    FetchLinks["Fetch Meeting Links"] --> EachLink["Process Each Link"]
    EachLink --> Parse["Parse Editable Name"]
    Parse --> ListingCheck["Check Audience Key"]
    ListingCheck --> ListedDecision{{"Audience Key Exists?"}}
    ListedDecision -->|"Yes"| AddDirectory["Add Display Metadata to Directory Group"]
    ListedDecision -->|"No"| KeepDirect["Keep Available for Direct Deep-link"]
    EachLink --> SlugNormalize["Normalize Link Slug"]
    SlugNormalize --> SlugCheck["Validate Slug Shape"]
    SlugCheck --> RouteDecision{{"Valid Path Input?"}}
    RouteDecision -->|"Yes"| Resolve["Resolve Link by Normalized Slug"]
    RouteDecision -->|"No"| RouteError["Reject Unsafe Path Input"]
    AddDirectory --> Render["Render Booking Directory"]
    Resolve --> Booking["Open Booking Experience"]
    KeepDirect --> Booking
```

This separation supports two access modes:

- **Directory discovery:** requires a non-empty audience key.
- **Direct booking:** requires a valid path slug and can work even when the link is unlisted.

## API Reference

### `ParsedSchedulingLinkName`

The public interface returned by `parseSchedulingLinkName` contains three fields:

| Field | Type | Meaning |
| --- | --- | --- |
| `title` | `string` | Trimmed display title, with the original trimmed name as an empty-title fallback. |
| `description` | `string \| null` | Trimmed second segment, or `null` when absent or empty. |
| `audienceLabel` | `string \| null` | Trimmed third-and-later segment, or `null` when absent or empty. |

### `normalizeSchedulingSlug(slug)`

Returns `slug.trim().toLowerCase()`.

Use this function before storing or retrieving slug-keyed records. It is intentionally minimal and does not validate the result.

### `isValidSchedulingSlug(slug)`

Normalizes the input and returns whether it matches the full scheduling-slug shape. Use it at path or route boundaries before performing a lookup.

### `parseSchedulingLinkName(name)`

Parses a name using the title, description, and audience convention. It returns a `ParsedSchedulingLinkName` object and does not determine listing eligibility on its own.

### `isListedSchedulingName(name)`

Returns `true` when the audience segment slugifies to a non-empty key. Returns `false` for names without an audience segment or with an audience segment containing no ASCII letters or digits after normalization.

### `schedulingAudienceKey(label)`

Returns a lowercase, hyphen-separated grouping key or `null` when the normalized label is empty. The function is suitable for grouping links that share an intended audience.

### `SCHEDULING_SLUG_SHAPE`

A regular expression for one or more lowercase kebab-like segments separated by slashes. It is used by `isValidSchedulingSlug` after slug normalization.

### `MAX_MONTH_OFFSET`

The shared maximum availability paging offset, set to `11`.

## Invariants And Design Decisions

The implementation encodes several invariants that downstream code should preserve:

- **Names carry semantics.** Titles, descriptions, audience labels, listing status, and grouping keys come from the editable link name.
- **Slugs carry identity only.** A slug is an opaque path identity and must not be interpreted as an audience or category.
- **Listing and grouping agree.** `isListedSchedulingName` uses the same key-generation rule as directory grouping.
- **Empty normalized audiences are opt-out.** An audience label that becomes empty after slugification yields `null` and does not list the link.
- **Parsing preserves later pipes.** Content after the second pipe remains part of the audience label.
- **Normalization is centralized.** Slug-keyed maps and lookups should use `normalizeSchedulingSlug` rather than implementing local casing or trimming rules.
- **The policy is pure.** There is no API state, browser state, time dependence, or side effect.

## Integration Guidance

When adding or changing booking-page behavior:

1. Keep the name convention in the link-name parser rather than duplicating pipe parsing in UI components.
2. Use `isListedSchedulingName` for directory eligibility instead of checking whether `audienceLabel` is merely non-null.
3. Use `schedulingAudienceKey` for grouping and stable audience identifiers.
4. Use `isValidSchedulingSlug` only at path-resolution boundaries.
5. Normalize all slug map keys and lookup inputs with `normalizeSchedulingSlug`.
6. Treat `MAX_MONTH_OFFSET` as the shared paging ceiling rather than introducing a second literal.
7. Preserve direct deep-link behavior for unlisted links.
8. Add tests for whitespace, empty segments, repeated pipes, punctuation-only audiences, casing, and slash-separated slugs when changing the convention.

## Testing Considerations

A focused test suite should cover at least these cases:

- A plain name produces only a title.
- A two-segment name produces a title and description but remains unlisted.
- A three-segment name produces an audience label and becomes listed.
- Empty title, description, and audience segments follow their documented fallback or `null` behavior.
- Additional pipes are preserved in the audience label.
- Labels with punctuation and whitespace produce the expected hyphenated key.
- Labels that contain no ASCII letters or digits return `null`.
- Slug normalization trims and lowercases.
- Valid slugs include single segments and slash-separated segments.
- Invalid slugs reject empty segments and unsupported punctuation.
- Listing status is equivalent to whether the derived audience key is non-null.
- The month offset constant remains `11` unless the booking contract changes intentionally.

## Operational Implications

Editing a HubSpot link name can change whether the link appears in the directory and which audience group contains it. Editing the title or description changes display metadata. Editing the audience label can simultaneously change the displayed audience and the grouping key.

Changing a slug is a separate operational concern because slugs are treated as immutable URL identities. The convention does not provide migration behavior for slug changes and does not infer meaning from old or new slug values.

## Summary

Utils Hubspot Meetings Convention is the single executable definition of the meeting-link naming policy. It provides a small, deterministic contract:

- parse link names into display metadata,
- opt links into directory discovery through an audience segment,
- group listed links through a normalized audience key,
- validate deep-link slugs without assigning them semantics, and
- share a common availability paging boundary.

Keeping these rules centralized prevents booking-page consumers from drifting into incompatible interpretations of HubSpot names and slugs.
