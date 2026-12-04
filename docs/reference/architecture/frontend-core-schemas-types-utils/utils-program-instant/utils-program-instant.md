# Utils Program Instant

The Utils Program Instant module is the shared date, time, duration, and metadata-resolution boundary for program surfaces such as podcasts, events, and webinars. It ensures that every display surface derives a program's date and time from one canonical instant and one rendering zone rather than independently interpreting related fields.

The module is deliberately presentation-oriented but framework-independent. Callers provide formatting functions, while this module owns field normalization, instant selection, timing-field projection, type-specific metadata selection, audience wording, and compact meta-line assembly.

## Purpose And Scope

A program row can contain a canonical `date`, scheduling fields such as `start_at` and `end_at`, and an optional IANA `timezone`. Historically, different cards combined those fields independently. That could produce a date from one instant and a time from another, render a zoneless row in the viewer's local zone, or cause server and browser output to disagree during hydration.

Utils Program Instant centralizes the rules that prevent those failures:

- `date` is the canonical instant for display whenever it is available.
- `start_at` is the fallback display instant when `date` is absent and a timezone is declared.
- A row without a timezone retains its caller-provided UTC date instead of being converted to a viewer-local zone.
- `start_at` and `end_at` remain the source of elapsed duration and webinar timing.
- Podcast duration is hidden while a podcast is scheduled.
- Event locations and attendee counts are represented as event metadata.
- Callers supply date, duration, and webinar formatters so the utility remains independent of the package's general formatting module.

## Architecture Overview

The module has three layers. The field and instant layer resolves raw row values. The metadata layer chooses content according to the program kind. The formatter-adapter layer supplies the exact rendering functions without introducing a hard dependency on a formatting implementation.

```mermaid
flowchart TD
    Row["Program Row"] --> Fields["ProgramDateFields"]
    Fields --> Instant["programDateInstant()"]
    Fields --> Timing["webinarTiming()"]
    Instant --> Meta["programMetaLine()"]
    Timing --> Meta
    Meta --> Audience["eventAudience()"]
    Renderers["ProgramMetaRenderers"] --> Adapter["programMetaFormatters()"]
    Adapter --> Meta
    Meta --> Result["Program Meta Result"]
```

The module exports the following public contracts and functions:

| Export | Responsibility |
| --- | --- |
| `ProgramDateFields` | Structural input contract for the fields read from a program row. |
| `ProgramInstant` | Resolved display instant, rendering zone, and UTC fallback value. |
| `ProgramMetaRenderers` | Caller-supplied date, duration, and webinar metadata formatter contract. |
| `programStr` | Converts a non-empty string-like field value into a string or `null`. |
| `programDateInstant` | Resolves the canonical display instant and zone. |
| `webinarTiming` | Projects the start and end fields used for timing and duration. |
| `programMetaLine` | Builds the type-specific metadata and compact line. |
| `eventAudience` | Converts a positive attendee count into a localized singular or plural phrase. |
| `programMetaFormatters` | Adapts the full renderer contract to the compact meta-line contract. |

## Canonical Instant Resolution

`programDateInstant` reads `timezone`, `date`, and `start_at` after passing each through `programStr`. Empty strings and non-string values are treated as missing.

The resolution behavior is:

| Timezone | `date` | `start_at` | `instant` | `utcDate` |
| --- | --- | --- | --- | --- |
| Present | Present | Any | `date` | `date` |
| Present | Missing | Present | `start_at` | `start_at` |
| Present | Missing | Missing | `null` | `null` |
| Missing | Present | Any | `null` | `date` |
| Missing | Missing | Present | `null` | `start_at` |
| Missing | Missing | Missing | `null` | `null` |

The distinction between `instant` and `utcDate` is intentional. When a row declares a timezone, `instant` tells a formatter which value to render in that zone. When it does not, `instant` is `null`, preserving the UTC-pinned fallback behavior. `utcDate` retains the canonical row value so each caller does not need to repeat fallback and formatting logic.

```mermaid
flowchart TD
    Start["Read Program Fields"] --> Zone["Normalize timezone"]
    Zone --> Date["Normalize date"]
    Date --> StartAt["Normalize start_at"]
    StartAt --> HasZone{{"Timezone present?"}}
    HasZone -->|"Yes"| ChooseDate{{"date present?"}}
    ChooseDate -->|"Yes"| ZonedDate["instant = date"]
    ChooseDate -->|"No"| ZonedStart["instant = start_at"]
    HasZone -->|"No"| UtcPinned["instant = null"]
    ZonedDate --> Return["Return instant, timezone, utcDate"]
    ZonedStart --> Return
    UtcPinned --> Return
```

This makes the display rule deterministic across server rendering, browser rendering, public cards, chat cards, and hub surfaces. A caller must not replace `date` with `start_at` merely because `start_at` appears more specific. The two fields serve different purposes.

## Timing And Duration Semantics

`webinarTiming` returns only normalized `startAt` and `endAt` values. It intentionally does not copy `timezone` or derive a second instant. The resolved display instant and the elapsed-time fields are separate concepts:

- The display date and time come from `ProgramInstant`.
- Webinar timing and duration calculations use `startAt` and `endAt` from the original row.
- The utility does not calculate elapsed seconds itself.
- A formatter or higher-level caller decides how the timing pair should be presented.

This separation prevents a display-zone decision from silently changing duration behavior.

## Metadata Line Assembly

`programMetaLine` first resolves the row with `programDateInstant`. It then selects one type-specific metadata value based on `kind`:

### Podcast

A podcast receives a duration only when `duration_seconds` is a number greater than zero and the status is not `scheduled`. A scheduled podcast has not aired, so its stored duration is not treated as elapsed content.

### Event

An event receives `location_name` when it is a non-empty string after trimming. The original string is retained as the metadata value, so formatting such as intentional internal spacing is not rewritten beyond the emptiness check.

The event also receives an audience phrase when `guest_count` is finite and greater than zero. The value is rounded and formatted with the `en-US` locale:

- `1` becomes `1 person`.
- `34` becomes `34 people`.
- `0`, negative values, non-numbers, `NaN`, and infinities become `null`.

### Webinar

A webinar receives webinar metadata only when `start_at` is a non-empty string. The utility passes the resolved `ProgramInstant` and the normalized timing pair to the caller's `webinarMeta` formatter. An empty formatter result becomes `null`.

Unknown kinds are accepted by the type signature. They receive no type-specific metadata or audience value, but still produce a date-only line through the supplied date formatter. This allows the utility to degrade predictably when a caller encounters a new kind before the dispatch table is extended.

The final `line` is assembled from the formatted date, type metadata, and audience phrase. Null or empty values are removed, and remaining values are joined with ` · `.

```mermaid
flowchart LR
    Input["Program Row And Kind"] --> Resolve["Resolve ProgramInstant"]
    Resolve --> Dispatch{{"Program kind"}}
    Dispatch -->|"podcast"| Podcast["Duration if aired and positive"]
    Dispatch -->|"event"| Event["Location and audience"]
    Dispatch -->|"webinar"| Webinar["Webinar timing metadata"]
    Dispatch -->|"other"| None["No type metadata"]
    Podcast --> Join["Format date and join non-empty parts"]
    Event --> Join
    Webinar --> Join
    None --> Join
    Join --> Line["Return meta line"]
```

## Formatter Injection

`ProgramMetaRenderers` describes the full formatter set used by program metadata:

- `date(at, style)` formats a `ProgramInstant` as either `medium` or `weekday`.
- `duration(seconds)` formats a duration in seconds. The contract accepts `number | null` so callers can reuse an existing duration formatter.
- `webinarMeta(at, opts)` formats webinar timing and may include a zone label.

`programMetaFormatters` creates the narrower formatter object required by `programMetaLine`. It always requests the `medium` date style because the compact meta line owns the day display. A surface that needs a weekday representation can render that in a separate slot rather than adding an unused option to the compact-line API.

The `withZoneLabel` option defaults to `true`. Passing `{ withZoneLabel: false }` preserves a compact rendering in which the zone is handled by the surrounding surface. The adapter copies this choice into the webinar formatter's options while leaving date and duration behavior unchanged.

```mermaid
sequenceDiagram
    participant Surface as "Program Surface"
    participant Adapter as "programMetaFormatters()"
    participant Line as "programMetaLine()"
    participant DateFmt as "Date Formatter"
    participant WebinarFmt as "Webinar Formatter"
    Surface->>Adapter: "Provide ProgramMetaRenderers and zone-label option"
    Adapter-->>Surface: "Return compact formatter set"
    Surface->>Line: "Provide row, kind, and compact formatters"
    Line->>DateFmt: "Format resolved ProgramInstant as medium date"
    Line->>WebinarFmt: "Format instant and start/end when kind is webinar"
    Line-->>Surface: "Return resolved instant, metadata, audience, and line"
```

Dependency injection keeps this leaf module free of `./format`. It can be tree-shaken independently, and the public card and chat card can use the same dispatch and resolution logic while selecting their own presentation density.

## End-To-End Data Flow

The following flow describes the expected use from a raw API row to a rendered compact line.

```mermaid
flowchart TD
    Api["API Or Host Row"] --> Normalize["programStr() normalizes fields"]
    Normalize --> Resolve["programDateInstant() resolves display state"]
    Resolve --> Timing["webinarTiming() preserves scheduling fields"]
    Timing --> Dispatch["programMetaLine() dispatches by kind"]
    Dispatch --> Injected["Injected formatters produce strings"]
    Injected --> Filter["Remove null and empty parts"]
    Filter --> Render["Render date, metadata, and audience"]
```

The returned object keeps both intermediate and final values available:

```typescript
const result = programMetaLine(item, 'webinar', formatters);

result.at;
result.typeMeta;
result.audience;
result.line;
```

The `at` field is useful when a caller needs to render the same resolved value in another slot. Re-resolving the row at the call site is unnecessary and risks reintroducing divergent fallback behavior.

## Input And Output Contracts

### `ProgramDateFields`

`ProgramDateFields` is structural and uses `unknown` for its four fields. This allows a real program item with a broader or differently declared type to be passed directly without a cast to `Record<string, unknown>`.

| Field | Meaning |
| --- | --- |
| `date` | Canonical row date and preferred display instant. |
| `start_at` | Scheduling start, display fallback, and webinar timing input. |
| `end_at` | Scheduling end and webinar timing input. |
| `timezone` | Zone in which the resolved value may render and be labelled. |

### `ProgramMetaLine` Input Extensions

`programMetaLine` additionally reads these optional fields:

| Field | Used For |
| --- | --- |
| `status` | Suppresses podcast duration when equal to `scheduled`. |
| `duration_seconds` | Positive, non-scheduled podcast duration. |
| `location_name` | Non-empty event location. |
| `guest_count` | Positive event audience count. |

### Result Shape

The result has four fields:

| Field | Meaning |
| --- | --- |
| `at` | The single `ProgramInstant` used for date and time formatting. |
| `typeMeta` | Podcast duration, event location, webinar metadata, or `null`. |
| `audience` | Event attendee phrase or `null`. |
| `line` | Non-empty formatted parts joined with ` · `. |

## Invariants And Edge Cases

The following invariants should remain true when changing this module:

1. Date and time display must originate from the same resolved `ProgramInstant`.
2. A missing timezone must not trigger viewer-local rendering.
3. `date` must take precedence over `start_at` for display.
4. `start_at` and `end_at` must remain available for elapsed timing.
5. Scheduled podcasts must not display stored duration.
6. Audience output must never expose a guest list, only a positive count phrase.
7. Invalid, empty, or non-string raw fields must normalize to `null`.
8. Empty formatter output must not create extra separators in the final line.
9. Formatter implementations must be supplied by callers rather than imported by this utility.

Important edge cases include:

- A row with `date` but no timezone returns `instant: null` and `utcDate: date`.
- A row with a timezone but neither `date` nor `start_at` returns a null instant and null UTC fallback.
- A webinar with `start_at` equal to an empty string does not invoke webinar metadata dispatch.
- A finite fractional guest count is rounded before localization and pluralization.
- An unknown program kind still receives a formatted date but no type-specific metadata.
- A formatter may return an empty webinar string, which is converted to `null` before line assembly.

## Integration Guidance

A program surface should follow this sequence:

1. Pass the row directly when it structurally contains the fields in `ProgramDateFields`.
2. Build or reuse a `ProgramMetaRenderers` implementation at the surface boundary.
3. Call `programMetaFormatters` when the surface needs compact meta-line behavior.
4. Call `programMetaLine` once and reuse its `at` value for any adjacent display slot.
5. Use `webinarTiming` or the returned `typeMeta` rather than reading scheduling fields through a second ad hoc projection.

Do not derive a date from `date` and a time from `start_at` in separate components. Do not convert a zoneless row to the browser's local zone. Do not duplicate the podcast, event, webinar, or audience dispatch in a second card implementation.

## Architectural Fit

Utils Program Instant is a leaf utility in the frontend core. It sits below program cards and chat or hub surfaces, but above the raw API row shape. Its only runtime collaboration is with caller-provided formatter functions. This makes the module suitable for multiple surfaces that need consistent semantics while allowing each surface to decide how dates, durations, webinar zones, and surrounding UI are styled.

The module does not own API fetching, persistence, timezone database behavior, React rendering, hydration, or duration calculation. It establishes the shared semantic boundary that those layers consume.

## Maintenance Checklist

When extending the module:

- Add new source fields to `ProgramDateFields` only when they represent shared resolution or timing semantics.
- Preserve the distinction between display instant and elapsed timing.
- Add a new kind branch only when its metadata rule is shared by the participating surfaces.
- Keep formatter dependencies injected so this utility remains independent and tree-shakeable.
- Preserve null behavior for missing or invalid values.
- Verify that both public and chat-like surfaces consume the shared result rather than reconstructing it.
- Add coverage for timezone-present and timezone-absent rows, date precedence, scheduled podcasts, invalid attendee counts, and unknown kinds.
