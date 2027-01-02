# Utils Program Instant

The Utils Program Instant module centralizes the date, time, duration, and compact metadata rules shared by program surfaces such as webinars, events, and podcasts. It provides one resolved timestamp, one rendering zone, and one metadata composition path so that public cards and chat cards do not independently reinterpret the same program row.

The implementation is a frontend utility module in `openframe-frontend-core`. Its source is available at [Utils Program Instant source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/program-instant.ts).

## Purpose and Design Goals

The module addresses several consistency problems:

- The program's canonical `date` value is the display instant for both the date and time.
- The optional `timezone` determines the zone in which that instant is rendered.
- Rows without a timezone retain a UTC-pinned fallback instead of being reformatted in the viewer's local zone.
- `start_at` and `end_at` are reserved for elapsed-time calculations, especially webinar duration.
- Podcast, event, and webinar metadata use one dispatch function rather than separate card-specific implementations.
- Formatting remains injected by callers, keeping this utility independent of the formatting module and suitable for tree-shaking.

## Module Architecture

Utils Program Instant is intentionally a small, leaf-like module. It owns normalization and business rules, while callers own locale-sensitive formatting and presentation.

```mermaid
flowchart LR
    Row["Program row"] --> Fields["ProgramDateFields"]
    Fields --> Resolver["programDateInstant"]
    Fields --> Timing["webinarTiming"]
    Resolver --> Instant["ProgramInstant"]
    Instant --> Meta["programMetaLine"]
    Timing --> Meta
    Renderers["Injected formatters"] --> Adapter["programMetaFormatters"]
    Adapter --> Meta
    Meta --> Output["Compact metadata line"]
```

### Responsibilities by Component

| Component | Responsibility |
| --- | --- |
| `ProgramDateFields` | Structural input contract for the date, schedule, and timezone columns. |
| `ProgramInstant` | Resolved output containing the render instant, rendering zone, and UTC fallback date. |
| `programStr` | Converts a non-empty string-like field read from an unknown value into a string or `null`. |
| `programDateInstant` | Selects the canonical display instant and applies the timezone fallback rule. |
| `webinarTiming` | Extracts start and end values used to calculate elapsed webinar timing. |
| `ProgramMetaRenderers` | Contract for caller-supplied date, duration, and webinar metadata formatters. |
| `programMetaFormatters` | Adapts the renderer contract to the compact metadata dispatcher. |
| `programMetaLine` | Builds the type-specific metadata and joins the final display line. |
| `eventAudience` | Formats a positive event attendee count as a localized person or people phrase. |

## Core Data Contracts

### ProgramDateFields

`ProgramDateFields` is deliberately structural. Each property is optional and typed as `unknown`, allowing callers to pass a richer program model without casting it to a generic record.

| Field | Normalized meaning | Used by |
| --- | --- | --- |
| `date` | Canonical program instant or date string. | `programDateInstant`, metadata date formatting. |
| `start_at` | Schedule start value. | Fallback display instant and webinar timing. |
| `end_at` | Schedule end value. | Webinar timing only. |
| `timezone` | IANA-style rendering zone supplied by the row. | `programDateInstant`. |

### ProgramInstant

`ProgramInstant` preserves the resolution decision so downstream surfaces do not derive it again.

| Field | Meaning |
| --- | --- |
| `instant` | The value rendered as the date and time when a timezone exists; otherwise `null`. |
| `timezone` | The row's rendering and labeling zone, or `null` when no zone is declared. |
| `utcDate` | The canonical date or start fallback retained for UTC-pinned rendering. |

This separation is important: `instant` is the zone-aware display input, while `utcDate` is the stable fallback input for rows without a declared zone.

## Timestamp Resolution

`programDateInstant` normalizes `timezone`, `date`, and `start_at` using `programStr` and returns a `ProgramInstant`.

The decision table is:

| Row values | `instant` | `timezone` | `utcDate` |
| --- | --- | --- | --- |
| Non-empty `timezone` and non-empty `date` | `date` | `timezone` | `date` |
| Non-empty `timezone`, missing `date`, non-empty `start_at` | `start_at` | `timezone` | `start_at` |
| Missing `timezone`, non-empty `date` | `null` | `null` | `date` |
| Missing `timezone`, missing `date`, non-empty `start_at` | `null` | `null` | `start_at` |
| Missing display values | `null` | normalized timezone or `null` | `null` |

```mermaid
flowchart TD
    Start["Receive program row"] --> Normalize["Normalize timezone, date, and start_at"]
    Normalize --> HasZone{{"Has a non-empty timezone?"}}
    HasZone -->|"Yes"| ChooseDate["Choose date, otherwise start_at"]
    ChooseDate --> ZoneResult["instant equals chosen value"]
    HasZone -->|"No"| UtcResult["instant is null and preserve utcDate"]
    ZoneResult --> Result["Return ProgramInstant"]
    UtcResult --> Result
```

The module does not prefer `start_at` merely because it is scheduled. The canonical `date` value is selected first so every surface describes the same instant. The schedule columns remain available separately for elapsed duration.

## Webinar Timing

`webinarTiming` returns only the normalized schedule pair:

```typescript
{
  startAt: string | null;
  endAt: string | null;
}
```

It intentionally does not include `timezone` and does not read timing from `ProgramInstant`. The resolved instant answers where a date and time should render; `startAt` and `endAt` answer how long the webinar lasts. Keeping these concepts separate prevents duration logic from becoming another timestamp derivation.

## Metadata Composition

`programMetaLine` constructs the compact line below a program title:

```text
<day> · <type-specific metadata> · <audience>
```

Empty values are removed before joining, so the output contains no unnecessary separators.

### Type-Specific Rules

| Program kind | Type-specific metadata |
| --- | --- |
| `podcast` | Positive `duration_seconds`, formatted by the injected duration formatter. Scheduled podcasts omit duration because the stored value is not yet elapsed time. |
| `event` | A non-empty, trimmed `location_name`. |
| `webinar` | The injected webinar formatter result when `start_at` is present. It receives the resolved instant and normalized start/end values. |
| Any other value | No type-specific metadata. |

The audience segment is produced only for events. Its source is `guest_count`, not a guest list, and it is omitted when the value is unknown, non-finite, zero, or negative.

### Event Audience Formatting

`eventAudience` accepts an unknown value and returns either a phrase or `null`:

- `1` becomes `1 person`.
- Positive values are rounded to the nearest integer.
- Larger counts use `en-US` grouping, such as `1,234 people`.
- Values that are not finite numbers or are less than or equal to zero return `null`.

## Formatter Injection

The module does not import `./format`. Instead, callers provide a `ProgramMetaRenderers` object:

| Formatter | Contract | Purpose |
| --- | --- | --- |
| `date` | `(at, style) => string` | Formats the resolved date using the requested style. |
| `duration` | `(seconds) => string` | Formats elapsed seconds. |
| `webinarMeta` | `(at, options) => string` | Formats webinar time and duration using the resolved instant and schedule pair. |

`programMetaFormatters` creates the narrower formatter set required by `programMetaLine`. It always requests the compact `medium` date style. Its `withZoneLabel` option defaults to `true`; passing `false` suppresses the inline zone label for surfaces that render the zone separately.

```mermaid
sequenceDiagram
    participant Surface as "Program surface"
    participant Adapter as "programMetaFormatters"
    participant Line as "programMetaLine"
    participant Resolver as "programDateInstant"
    participant Formatter as "Caller formatters"

    Surface->>Adapter: Provide formatters and zone-label preference
    Adapter-->>Surface: Return adapted date, duration, and webinar formatters
    Surface->>Line: Provide row, kind, and adapted formatters
    Line->>Resolver: Resolve one display instant
    Resolver-->>Line: Return ProgramInstant
    Line->>Formatter: Format date and type-specific metadata
    Formatter-->>Line: Return display fragments
    Line-->>Surface: Return resolved values and compact line
```

This arrangement keeps the module reusable across surfaces with different presentation density. A compact surface can include the zone in a single string, while another surface can render it in a separate styled element.

## End-to-End Processing Flow

```mermaid
flowchart TD
    Input["Program row"] --> Normalize["Normalize unknown string fields"]
    Normalize --> Resolve["Resolve canonical display instant"]
    Normalize --> Schedule["Extract start_at and end_at"]
    Resolve --> Dispatch["Dispatch by podcast, event, or webinar"]
    Schedule --> Dispatch
    Dispatch --> Podcast{{"Podcast?"}}
    Podcast -->|"Yes"| PodcastRule["Format duration unless scheduled"]
    Podcast -->|"No"| Event{{"Event?"}}
    Event -->|"Yes"| EventRule["Format location and attendee count"]
    Event -->|"No"| Webinar{{"Webinar with start_at?"}}
    Webinar -->|"Yes"| WebinarRule["Format webinar time and duration"]
    Webinar -->|"No"| EmptyMeta["No type-specific metadata"]
    PodcastRule --> Join["Format day and join non-empty fragments"]
    EventRule --> Join
    WebinarRule --> Join
    EmptyMeta --> Join
    Join --> Output["Return ProgramMetaLine result"]
```

## Return Value of `programMetaLine`

The dispatcher returns an object with four values:

| Property | Description |
| --- | --- |
| `at` | The `ProgramInstant` resolved from the row. |
| `typeMeta` | Podcast duration, event location, or webinar metadata, otherwise `null`. |
| `audience` | Event attendee phrase, otherwise `null`. |
| `line` | The final non-empty fragments joined with ` · `. |

Returning both the structured fragments and the final line lets callers choose between a simple text rendering and a richer layout without resolving or formatting the program a second time.

## Integration Guidance

When integrating a program surface with this module:

1. Pass the original row to `programDateInstant` or `programMetaLine`; do not reconstruct a generic record.
2. Treat `date` as the canonical display instant.
3. Use `utcDate` when the resolved value has no timezone, preserving the UTC-pinned behavior.
4. Use `webinarTiming` for elapsed schedule calculations instead of reading timing from `ProgramInstant`.
5. Supply formatters from the surface's existing formatting layer.
6. Use `programMetaFormatters` to apply the desired zone-label density consistently.
7. Render the returned `line` or its structured fragments, but do not independently recompute the date, timezone, duration, or audience text.

## Edge Cases and Invariants

- Empty strings are normalized to `null` by `programStr`.
- A timezone without a date uses `start_at` as the display instant when available.
- A date without a timezone does not create a viewer-local display instant; the date is retained in `utcDate`.
- A scheduled podcast does not display its stored duration.
- Event locations containing only whitespace are omitted.
- Webinar metadata is attempted only when `start_at` is a non-empty string.
- Event audience text is omitted for zero, negative, non-numeric, or non-finite counts.
- The same resolved `ProgramInstant` is passed to date and webinar formatters, preventing mixed-instant output.
- The utility contains no rendering components and owns no locale or timezone library. Those decisions remain with injected formatters.

## Module Boundary

Utils Program Instant is a shared frontend-core utility rather than a chat-specific helper. Its boundary is the normalization and composition of program metadata. It does not own API transport, persistence, React components, or locale formatting. This narrow boundary allows public program cards, chat cards, and hub surfaces to share the same rules without duplicating implementation details.
