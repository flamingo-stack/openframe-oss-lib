# Utils Hubspot Meetings

The Utils Hubspot Meetings module centralizes the naming convention used to decide which HubSpot scheduling links appear in a host's booking-page directory. It is a small, server-safe TypeScript utility with no React or HubSpot API dependency. Its behavior is based entirely on scheduling-link names, while slugs remain opaque URL identities.

The module is implemented in `openframe-frontend-core/src/utils/hubspot-meetings-convention.ts` and provides normalization, validation, parsing, listing, and audience-grouping rules.

## Purpose And Scope

The Utils Hubspot Meetings module solves four related problems:

- Validates path-deep-link slugs without assigning meaning to them.
- Normalizes slugs consistently before map keys and lookups are created.
- Parses a scheduling-link name into a title, optional description, and optional audience label.
- Determines whether a link is listed in the booking-page directory and computes its grouping key.

The module deliberately does not call HubSpot, fetch availability, render a booking page, or manage booking state. Those responsibilities belong to consumers elsewhere in the frontend. This module supplies deterministic string rules that those consumers can share.

## Naming Convention

A scheduling-link name follows this structure:

```text
Title | Short description | Audience Label
```

The first two pipe-delimited segments provide presentation text. The third segment is the opt-in marker for directory listing and also supplies the audience grouping key.

| Segment | Meaning | Empty Value |
| --- | --- | --- |
| First | Link title | Falls back to the trimmed full name when segmented input has an empty title |
| Second | Optional short description | `null` |
| Third and later | Intended-audience label | `null`, which means unlisted |

The audience label is both the visible intended-audience entity and the source for the normalized grouping key. For example, `Prospect Investors` becomes `prospect-investors`.

A name without an audience segment remains natively bookable through a direct path deep-link, but it does not appear in the directory. This distinction allows a link to be reachable without opting into the host's curated booking-page listing.

## Architecture Overview

The module is a pure rules layer between scheduling-link input and booking-page presentation or routing consumers.

```mermaid
flowchart LR
    LinkInput["Scheduling Link Input"] --> SlugRules["Slug Normalization And Validation"]
    LinkInput --> NameParser["Scheduling Link Name Parser"]
    NameParser --> ListingRule["Directory Listing Rule"]
    NameParser --> AudienceKey["Audience Grouping Key"]
    SlugRules --> PathLookup["Safe Path Lookup Input"]
    ListingRule --> DirectoryRow["Directory Inclusion"]
    AudienceKey --> DirectoryGroup["Audience Grouping"]
    NameParser --> BookingCopy["Title And Description Copy"]
```

The two paths are intentionally independent:

- Slug rules protect path resolution and lookup consistency.
- Name rules control directory semantics and presentation metadata.

A slug never determines whether a link is listed or which audience group it belongs to.

## Public Components

### ParsedSchedulingLinkName

`ParsedSchedulingLinkName` is the parser result contract:

```typescript
interface ParsedSchedulingLinkName {
  title: string;
  description: string | null;
  audienceLabel: string | null;
}
```

The fields have the following semantics:

- `title` is always a string. It is trimmed during parsing.
- `description` is `null` when the description segment is absent or empty.
- `audienceLabel` is `null` when the audience segment is absent or empty.
- A non-null audience label indicates that the name declares an intended audience, but directory inclusion is ultimately determined by `schedulingAudienceKey` so listing and grouping use exactly the same rule.

### SCHEDULING_SLUG_SHAPE

`SCHEDULING_SLUG_SHAPE` accepts one or more slash-separated kebab-case segments:

```text
segment
segment/child-segment
segment/child-segment/final-segment
```

Each segment may contain lowercase ASCII letters, digits, and hyphens. Empty segments, leading or trailing slashes, uppercase letters, spaces, underscores, and other punctuation are rejected after normalization.

The expression validates shape only. It does not encode business meaning and must not be used to infer an audience, title, or HubSpot identity.

### MAX_MONTH_OFFSET

`MAX_MONTH_OFFSET` is `11`. It defines the upper bound for availability-month paging used by the surrounding meeting widget, route validation, and data-access layer. The constant is part of the module's shared meeting-navigation policy, although the module itself does not perform paging.

### normalizeSchedulingSlug

```typescript
function normalizeSchedulingSlug(slug: string): string
```

Trims leading and trailing whitespace and lowercases the slug. All map keys and lookup inputs should pass through this function so equivalent inputs resolve consistently.

This function does not validate the result. For validation, call `isValidSchedulingSlug`.

### isValidSchedulingSlug

```typescript
function isValidSchedulingSlug(slug: string): boolean
```

Normalizes the input and tests it against `SCHEDULING_SLUG_SHAPE`. It is intended for path-deep-link safety before a lookup is attempted.

The function accepts inputs such as `"demo-link"` and `"team/intro-call"` and rejects values such as `"/demo-link"`, `"demo_link"`, and `"Demo-Link"`.

### parseSchedulingLinkName

```typescript
function parseSchedulingLinkName(name: string): ParsedSchedulingLinkName
```

Splits a name on the pipe character and trims the resulting segments.

The parser behavior is:

1. A name with no pipe becomes the title, with `description` and `audienceLabel` set to `null`.
2. The first segment becomes the title.
3. The second segment becomes the description.
4. All segments after the second are joined back together with `|` and treated as the audience label.
5. Empty description and audience values normalize to `null`.
6. If the first segment is empty, the trimmed original name becomes the title.

Joining later segments preserves additional pipe characters in an audience label instead of silently discarding data.

### isListedSchedulingName

```typescript
function isListedSchedulingName(name: string): boolean
```

Parses the name, extracts its audience label, and returns whether that label produces a non-empty audience key. A name is listed only when its audience label survives slugification.

This implementation intentionally delegates to `schedulingAudienceKey`, preventing a mismatch where a name could be considered listed but fail to produce a usable directory group.

### schedulingAudienceKey

```typescript
function schedulingAudienceKey(label: string): string | null
```

Converts an audience label into a stable grouping key by:

1. Lowercasing the label.
2. Replacing every run of non-ASCII-alphanumeric characters with `-`.
3. Removing leading and trailing hyphens.
4. Returning `null` if nothing remains.

Examples include:

| Audience Label | Grouping Key |
| --- | --- |
| `Prospect Investors` | `prospect-investors` |
| `OpenFrame Users` | `openframe-users` |
| `  Existing Customers  ` | `existing-customers` |
| `---` | `null` |
| Empty string | `null` |

## Name Parsing Flow

The parser preserves the distinction between absent metadata and meaningful metadata while keeping presentation values trimmed.

```mermaid
flowchart TD
    Start["Receive Link Name"] --> Split["Split On Pipe Characters"]
    Split --> HasPipe{{"Has A Pipe"}}
    HasPipe -->|"No"| WholeTitle["Use Trimmed Name As Title"]
    HasPipe -->|"Yes"| ReadSegments["Read First Two Segments"]
    ReadSegments --> JoinAudience["Join Remaining Segments As Audience"]
    WholeTitle --> NullMetadata["Set Description And Audience To Null"]
    JoinAudience --> NormalizeEmpty["Convert Empty Segments To Null"]
    NullMetadata --> Parsed["Parsed Scheduling Link Name"]
    NormalizeEmpty --> Parsed
```

The first segment fallback is important for names such as `" | Description | Audience"`: the title remains the trimmed full name rather than becoming an empty string.

## Directory Listing And Grouping

Directory inclusion and grouping are coupled by design.

```mermaid
flowchart TD
    InputName["Scheduling Link Name"] --> Parse["parseSchedulingLinkName"]
    Parse --> Audience["Audience Label Or Empty String"]
    Audience --> Key["schedulingAudienceKey"]
    Key --> HasKey{{"Key Is Non-Empty"}}
    HasKey -->|"Yes"| Listed["List Link And Group By Key"]
    HasKey -->|"No"| Unlisted["Keep Directly Bookable But Unlisted"]
```

The resulting behavior is:

- A valid audience label makes the link eligible for the booking-page directory.
- The normalized audience key determines the directory group.
- Links with no usable audience key are excluded from the directory.
- Exclusion does not imply that the scheduling link is disabled; a consumer may still resolve it through a valid deep-link path.

## Slug Validation And Lookup Flow

Slug processing is limited to path safety and lookup consistency.

```mermaid
sequenceDiagram
    participant Client as "Booking Page Client"
    participant Rules as "Utils Hubspot Meetings"
    participant Lookup as "Scheduling Link Lookup"
    Client->>Rules: "Provide path slug"
    Rules->>Rules: "Trim and lowercase slug"
    Rules->>Rules: "Test normalized slug shape"
    alt valid slug
        Rules-->>Lookup: "Allow normalized lookup key"
        Lookup-->>Client: "Resolve scheduling link"
    else invalid slug
        Rules-->>Client: "Reject path input"
    end
```

The slug's opacity is a core design constraint. Changing a slug's interpretation cannot be used as a substitute for editing the link name because the slug is treated as an immutable URL identity.

## Component Interaction

The module's exported functions are composable rather than stateful. Typical consumers use them in the following order:

```mermaid
flowchart LR
    RawName["Raw HubSpot Link Name"] --> ParseStep["parseSchedulingLinkName"]
    ParseStep --> DisplayFields["Title And Description"]
    ParseStep --> ListingStep["isListedSchedulingName"]
    ListingStep --> GroupStep["schedulingAudienceKey"]
    GroupStep --> GroupedDirectory["Grouped Booking Directory"]
    RawSlug["Raw Deep-Link Slug"] --> NormalizeStep["normalizeSchedulingSlug"]
    NormalizeStep --> ValidateStep["isValidSchedulingSlug"]
    ValidateStep --> RouteResolution["Route Resolution"]
```

The API is intentionally free of framework objects, network clients, and mutable module state. This makes the rules suitable for server-side execution, route validation, directory construction, and unit tests.

## Behavioral Examples

The following examples show the observable contract.

```typescript
parseSchedulingLinkName('Investor Intro | A short conversation | Prospect Investors');
// {
//   title: 'Investor Intro',
//   description: 'A short conversation',
//   audienceLabel: 'Prospect Investors'
// }

parseSchedulingLinkName('General Availability');
// {
//   title: 'General Availability',
//   description: null,
//   audienceLabel: null
// }

parseSchedulingLinkName('Team Call |  | OpenFrame Users');
// {
//   title: 'Team Call',
//   description: null,
//   audienceLabel: 'OpenFrame Users'
// }

isListedSchedulingName('Investor Intro | A short conversation | Prospect Investors');
// true

isListedSchedulingName('General Availability');
// false

schedulingAudienceKey('Prospect Investors');
// 'prospect-investors'

normalizeSchedulingSlug('  Team/Intro-Call  ');
// 'team/intro-call'

isValidSchedulingSlug('Team/Intro-Call');
// true, because the input is normalized to 'team/intro-call' before validation.
```

Because validation normalizes first, callers should reason about the normalized value rather than the original spelling.

## Edge Cases And Invariants

### Pipe Handling

The parser splits on every pipe, but only the first two delimiters define the title and description positions. Any remaining segments are rejoined into the audience label. This preserves an audience label that itself contains a pipe instead of truncating it.

### Empty Segments

Empty descriptions and audience labels become `null`. An empty title uses the trimmed full name as a fallback. Because the fallback is not independently slugified, it remains presentation text only.

### Listing And Grouping Consistency

`isListedSchedulingName` calls `schedulingAudienceKey` rather than checking only whether an audience segment exists. Therefore, labels containing only punctuation or separators are unlisted and cannot create an empty group.

### Slug Semantics

Slug validation is a shape guard, not a metadata parser. Slugs must not be used to infer audience, title, description, or directory membership.

### Case Normalization

Slug lookup normalization is lowercase and whitespace trimming. Audience grouping also lowercases, but it additionally replaces punctuation and whitespace with hyphens. These are separate transformations for separate domains and should not be conflated.

## Integration Guidance

When integrating the module into a booking-page consumer:

1. Parse each scheduling-link name once when building the view model.
2. Use `isListedSchedulingName` to decide whether the link belongs in the directory.
3. Use `schedulingAudienceKey` to group listed links.
4. Use the parsed title and description for directory rows and booking-page copy.
5. Validate and normalize deep-link slugs before performing map or route lookups.
6. Keep HubSpot API access, availability retrieval, welcome-screen behavior, and booking submission outside this pure utility module.

An enabled per-link welcome screen may override the name-derived title or description in a consumer, but that presentation precedence is not implemented here. The module only provides the name-derived fallback metadata.

## Testing Considerations

Tests for this module should cover both individual functions and cross-function invariants:

- Whitespace and case normalization for slugs.
- Valid single-segment and multi-segment slug paths.
- Invalid slug punctuation, empty segments, and unsupported separators.
- Names with zero, one, two, and more than two pipe delimiters.
- Empty title, description, and audience segments.
- Audience labels containing punctuation, whitespace, and repeated separators.
- Agreement between `isListedSchedulingName(name)` and whether `schedulingAudienceKey(parsed.audienceLabel)` is non-null.
- Preservation of direct-link eligibility as a concept separate from directory listing.

The most important regression invariant is that a link is listed if and only if its audience label produces a non-null grouping key. This keeps directory inclusion and grouping behavior aligned as the naming convention evolves.

## Operational Boundaries

The Utils Hubspot Meetings module has no configuration, persistence, network calls, or external service credentials. Its behavior changes only when the source rules or their consumers change. The `MAX_MONTH_OFFSET` constant communicates a shared paging limit, but fetching availability and enforcing route responses remain consumer responsibilities.

Because the module is pure and deterministic, it can be used consistently in browser bundles, server-side route handlers, and test environments without requiring a React runtime or a HubSpot client.
