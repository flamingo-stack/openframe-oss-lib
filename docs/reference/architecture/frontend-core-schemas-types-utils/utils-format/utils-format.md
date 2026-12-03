# Utils Format

The Utils Format module is the shared formatting layer in the OpenFrame frontend core library. It converts dates, times, durations, numbers, currencies, metrics, names, URLs, and rich text into stable display values for cards, tables, dashboards, media controls, legal pages, and program or webinar views.

The module is intentionally policy-driven rather than a collection of one-off formatters. Date and time helpers centralize timezone decisions, duration helpers distinguish elapsed time from media timecodes, and text helpers provide consistent display fallbacks. The module exports formatting functions and related TypeScript types from `openframe-frontend-core/src/utils/format.ts`.

## Purpose And Scope

Utils Format provides four broad capabilities:

- **Temporal formatting:** dates, date ranges, wall-clock times, program schedules, webinar metadata, and elapsed durations.
- **Numeric formatting:** separators, prices, byte sizes, abbreviated numbers, currencies, percentages, and KPI metrics.
- **Identity And Text Formatting:** initials, first names, title casing, classification labels, pricing labels, HTML cleanup, and profile bio cleanup.
- **Display-Safe Utilities:** URL presentation, trend-color policy, and graceful fallbacks for missing or malformed values.

The module does not own persistence, API transport, localization catalogs, or UI components. It receives primitive values or a resolved `ProgramInstant` and returns strings or small display-policy objects.

## Architecture Overview

```mermaid
flowchart TD
    Consumers["Frontend Consumers"] --> Temporal["Temporal Formatters"]
    Consumers --> Numeric["Numeric Formatters"]
    Consumers --> Identity["Identity And Text Formatters"]
    Consumers --> Display["Display Policy Helpers"]
    Temporal --> Intl["Intl Date And Number APIs"]
    Temporal --> Cache["Formatter Cache"]
    Temporal --> Program["ProgramInstant"]
    Identity --> Vendor["Vendor Classification Copy"]
    Cache --> Intl
```

The module has two important dependency directions:

1. Temporal helpers depend on the platform `Intl` APIs and a small formatter cache.
2. Program-specific helpers depend on the `ProgramInstant` contract and reuse the generic temporal helpers instead of formatting timestamps independently.

Vendor classification labels are delegated to `vendorClassificationCopy`. Unknown classification values still receive a generic underscore-to-title-case fallback.

## Core Contracts

The module tree identifies two core component types in this module:

### Format Date UTC Options

`FormatDateUTCOptions` configures `formatDateUTC`:

- `fallback` is returned for missing, empty, or invalid input and defaults to `N/A`.
- `timezone` accepts `UTC` or `local` and defaults to `UTC`.

This contract is intended for stable reporting, audit, and retrieval-augmented-generation output where a blank date is less useful than an explicit fallback.

### Name Initials Options

`NameInitialsOptions` configures `nameInitials`:

- `maxLetters` controls the maximum number of initials and defaults to `2`.
- `pick` is either `all` or `first-last`.
- `all` selects leading words.
- `first-last` selects the first and last words when a name contains multiple words.

The option is shared by `nameInitials`, `personInitials`, and `singleInitial` so avatar and people-cell fallbacks follow the same whitespace and casing rules.

## Temporal Formatting

### Date And Timezone Policy

`formatDateWithTimezone` is the primary date renderer. Its timezone argument is explicit:

- An IANA timezone renders the value in that zone.
- `null` or `undefined` pins the value to UTC.
- `VIEWER_TIMEZONE` uses the runtime's timezone.
- An invalid timezone falls back to UTC instead of throwing.

The function accepts either a named `ZonedDateStyle` or a raw `Intl.DateTimeFormatOptions` object. Supported named styles include `medium`, `weekday`, `long`, `numeric`, `monthYear`, `monthYearShort`, `numericDateTime`, `mediumDateTime`, `weekdayDateTimeZoned`, `shortWeekdayDateTime`, `numericDateTime24h`, and `localeDateTime`.

```mermaid
flowchart TD
    Input["Date Input"] --> Parse["Parse Date"]
    Parse -->|"Invalid Or Missing"| Empty["Return Empty String"]
    Parse -->|"Valid"| Zone["Resolve Explicit Zone"]
    Zone -->|"Viewer Zone"| Runtime["Use Runtime Timezone"]
    Zone -->|"No Zone"| UTC["Use UTC"]
    Zone -->|"IANA Zone"| Named["Use Named Zone"]
    Zone -->|"Unresolvable"| UTC
    Runtime --> Formatter["Cached Intl Formatter"]
    UTC --> Formatter
    Named --> Formatter
    Formatter --> Result["Formatted Date"]
```

`formatDate` is the simpler public entry point for a `Date` or ISO string. It uses a long month/day/year default and routes through `formatDateWithTimezone`, preserving UTC-by-default behavior while allowing `options.timeZone` to name the rendering zone. Invalid `Date` objects produce `Invalid Date` and emit a warning.

`formatDateUTC` adds input normalization for ISO strings, epoch milliseconds, numeric strings, and date-only values. Date-only values are anchored at UTC midnight before formatting, which prevents a date such as `2024-08-15` from moving to the prior calendar day for viewers west of UTC.

`formatEntryMonthUTC` formats reporting months as either `Mon YYYY` or `Month YYYY`, always UTC-anchored, and returns `null` when no month is supplied. `formatLegalDate` produces an `MM/DD/YYYY` legal-document date using a stable `en-US` locale and UTC anchoring.

### Viewer Locale And Clock Rendering

`viewerLocale` reads the browser's preferred language when a browser navigator exists. It returns `undefined` during server-side rendering or in environments without a navigator. Passing `viewerLocale: true` to date or time helpers opts into that locale without changing the explicit timezone decision.

`formatTimeWithTimezone` renders a wall-clock time and can append a short timezone label. It delegates to `formatDateWithTimezone`, ensuring that the date and its adjacent time use the same zone policy.

`formatDateTimeYmd` creates a sortable `YYYY/MM/DD, HH:MM` representation from `formatToParts`. It remains locale-independent while still using the same timezone resolution and formatter cache as other date helpers.

`formatDateTimeAt` combines a viewer-local medium date and viewer-local clock into a phrase such as `Jan 5, 2025 at 10:30 AM`.

### Program And Webinar Rendering

Program and webinar helpers consume `ProgramInstant`, which contains the canonical instant, UTC fallback, and optional timezone. They prevent different surfaces from selecting different moments or zones.

```mermaid
sequenceDiagram
    participant Surface as "Program Surface"
    participant Format as "Utils Format"
    participant Instant as "ProgramInstant"
    participant Intl as "Intl Formatter"
    Surface->>Format: Request program date or time
    Format->>Instant: Read instant, UTC fallback, and timezone
    Format->>Intl: Render through shared timezone policy
    Intl-->>Format: Formatted date or time
    Format-->>Surface: Stable display string
```

- `formatProgramDate` renders the date portion from the resolved instant.
- `formatProgramDateRange` renders a multi-day range and returns `null` when there is no valid end, the end is not after the start, or both endpoints resolve to the same day. An end at midnight is treated as the exclusive boundary of the preceding day.
- `isOrderedRange` is the shared positive-interval predicate. Both endpoints must parse and the end must be strictly later than the start.
- `formatProgramTimeRange` renders a start time and, when valid, an end time. A zone label is applied only to the final clock value.
- `formatWebinarTimeMeta` combines the program clock with a positive duration using ` · ` and omits either part when it cannot be rendered.

Invalid or inverted ranges are intentionally suppressed rather than displayed as negative durations or backwards clocks. This keeps corrupt data from becoming plausible-looking UI.

### Duration Formatting

The module deliberately exposes several duration styles because they serve different UI contexts:

| Function | Input | Output Style | Typical Use |
|---|---:|---|---|
| `formatDurationMMSS` | Seconds | `MM:SS` or `HH:MM:SS` | Media timecodes |
| `formatDurationCompact` | Seconds | `Xh Ym` or `X min` | Cards and headers |
| `formatDurationFromRange` | Two timestamps | `45m` or `1h 30m` | Webinar or event spans |
| `formatDurationFromMs` | Milliseconds | `Xms`, `X.Xs`, or `X.Xm` | Job and orchestration telemetry |
| `formatDuration` | Seconds | Verbose words | Human-readable descriptions |

Falsy values in clock-style helpers return an empty string. Invalid or non-positive ranges also return an empty string. `formatDurationFromMs` returns `0ms` for null, `NaN`, or negative values.

## Numeric And Financial Formatting

The numeric helpers use either browser locale behavior or stable `en-US` `Intl.NumberFormat` policies, depending on the presentation contract.

- `formatNumber` adds locale-aware thousands separators.
- `formatPrice` formats a currency with cents using `en-US`, defaulting to USD.
- `formatCurrency` formats whole-dollar USD values and returns `N/A` for nullish input.
- `formatWholeDollars` formats whole units for a configurable currency.
- `formatPercent` emits two decimal places and returns `N/A` for nullish input.
- `formatLargeNumber` truncates values to integer `K`, `M`, or `B` units and preserves a negative sign.
- `formatAbbreviatedNumber` uses one decimal place when a compact value is not an integer and falls back to locale formatting below one thousand.

### Byte Sizes

The byte formatters differ intentionally:

- `formatBytes` uses `Bytes`, supports units through `YB`, and defaults to two decimal places.
- `formatBytesShort` uses the compact `B` unit, two decimal places, and caps its table at `TB`.
- `formatFileSize` uses `B`, one decimal place, and caps its table at `GB`.

Callers should select the function based on the established display contract rather than treating the functions as interchangeable.

### Compact Metrics And Trend Colors

`formatCompactMetric` supports `number`, `currency`, `percentage`, and `months` formats. It accepts optional prefixes and suffixes, handles negative values, and emits compact `K`, `M`, or `B` notation where appropriate.

`getTrendColors` maps a direction and `TrendPolarity` to design-system text and badge classes. Positive polarity treats an upward trend as favorable, negative polarity treats a downward trend as favorable, and neutral polarity always produces neutral colors.

```mermaid
flowchart LR
    Direction["Trend Direction"] --> Policy["Trend Polarity"]
    Policy --> Neutral["Neutral Classes"]
    Policy --> Positive["Success Classes"]
    Policy --> Negative["Error Classes"]
    Direction --> Policy
```

## Names, Labels, And Text

### Names And Initials

`nameInitials` trims input, splits on whitespace, chooses words according to `NameInitialsOptions`, takes the first character of each selected word, and uppercases the result. Empty input uses the supplied fallback, which defaults to `E`.

- `personInitials` selects the first and last words and returns an empty string when no name exists.
- `personFirstName` returns the first whitespace-delimited word or a configurable fallback.
- `singleInitial` returns one leading uppercase letter or `?` when no name exists.

### Slugs, Vendor Labels, And Pricing Labels

`titleCaseFromSlug` splits by an explicitly supplied separator and title-cases each segment. `formatUnderscoreText` delegates to it with `_`.

`formatClassification` first asks `vendorClassificationCopy` for a curated label and falls back to underscore formatting. `formatPricingModel` applies explicit labels for `one_time` and `self_hosted`, then uses the generic underscore formatter for other values.

Keeping the separator explicit is significant: hyphen-separated scheduling labels and underscore-separated vendor values can evolve independently without silently changing existing display strings.

### HTML And Bio Cleanup

`stripHtml` removes tag-like fragments iteratively, decodes common named and numeric entities, collapses whitespace, and trims the result. Entity decoding places `&amp;` last so encoded text such as `&amp;lt;` is not decoded twice.

`formatBioText` handles empty values with a fallback, extracts paragraph content when paragraph tags are present, cleans each paragraph with `stripHtml`, and joins non-empty paragraphs with spaces. If no usable paragraphs are found, it cleans the full input as plain text.

These functions are display cleaners, not full HTML sanitizers. They should not be used as a substitute for a security boundary before rendering untrusted HTML.

## URL Presentation

`formatUrlForDisplay` creates readable text for a URL rather than a navigable URL. It removes the HTTP or HTTPS scheme, strips query strings and fragments, and removes one trailing slash. The `keepWww` option preserves the `www.` prefix when the displayed address should reflect the site's branded hostname.

The function does not validate or canonicalize arbitrary URL syntax; it performs presentation-oriented string cleanup.

## Data Flow And Error Behavior

```mermaid
flowchart TD
    Raw["Raw Value"] --> Normalize["Normalize Input"]
    Normalize --> Valid["Valid Value"]
    Normalize --> Invalid["Missing Or Invalid"]
    Valid --> Policy["Apply Display Policy"]
    Policy --> Format["Intl Or String Formatting"]
    Format --> Output["Display String"]
    Invalid --> Fallback["Empty String, N/A, Or Caller Fallback"]
```

The module follows these error-handling conventions:

- Date renderers that are used for optional UI return an empty string for missing or invalid values.
- `formatDate` is the exception for an invalid `Date` value: it returns `Invalid Date` and logs a warning.
- Reporting and audit-oriented helpers use `N/A` by default so downstream text does not silently lose a date.
- Range renderers reject inverted, missing, or unparseable endpoints.
- Numeric helpers generally assume a numeric input; callers should normalize external values before invoking them.

## Formatter Caching

`zonedFormatter` caches `Intl.DateTimeFormat` instances by locale, timezone, and field set. This matters because many consumers format values per row in tables, cards, and activity feeds. The cache preserves the shared policy while avoiding repeated formatter construction.

The cache key includes the field options and the resolved timezone. Consequently, a viewer-local formatter and a UTC formatter do not accidentally share incompatible formatting state.

## Usage Guidance

Choose the narrowest helper that expresses the UI contract:

1. Use `formatDateWithTimezone` when the timezone decision is part of the call site's meaning.
2. Use `formatDateUTC` or `formatLegalDate` for stable content, audit, legal, and reporting dates.
3. Use `formatTimeWithTimezone` for a clock and `formatDateTimeYmd` for dense sortable operator output.
4. Use program and webinar helpers when rendering `ProgramInstant`; do not reconstruct its fallback chain in a component.
5. Use `formatDurationMMSS` for media timecodes, `formatDurationFromMs` for telemetry, and `formatDuration` for prose.
6. Use the byte formatter whose unit, precision, and maximum unit match the existing surface.
7. Use `personInitials`, `personFirstName`, and `singleInitial` for person-specific fallbacks rather than duplicating word splitting.
8. Use `stripHtml` and `formatBioText` when converting rich text to plain display text.
9. Preserve `N/A` or empty-string semantics when composing optional UI; avoid rendering dangling separators.

## Integration Boundaries

Utils Format is a leaf-style frontend utility module, but it integrates with two shared contracts:

- `ProgramInstant` supplies the resolved instant and timezone used by program and webinar rendering.
- `vendorClassificationCopy` supplies curated vendor classification labels.

Other modules may consume its functions from cards, tables, dashboards, profile views, media components, legal pages, and data-room surfaces. Those consumers should call the shared helpers rather than introduce local date, duration, initials, or label policies.

## Maintenance Considerations

When changing a formatter, preserve its documented output contract. Small differences in timezone, precision, unit spelling, fallback behavior, or locale can create visible inconsistencies across server-rendered and client-rendered surfaces.

Before changing a public helper:

- Check all callers that depend on its exact output shape.
- Add or update tests for missing, invalid, negative, boundary, and timezone-sensitive inputs.
- Verify both server-side and browser-side behavior for viewer-local formatting.
- Keep program date, time, and duration helpers based on the same resolved `ProgramInstant`.
- Avoid adding another implementation when an existing policy helper already covers the use case.
