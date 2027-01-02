# Utils Format

The Utils Format module is the shared presentation-formatting layer in OpenFrame Frontend Core. It converts dates, times, durations, numbers, currencies, names, URLs, classifications, and rich-text fragments into stable strings for cards, tables, avatars, dashboards, media controls, audit views, and public pages.

The module is intentionally policy-oriented rather than being a collection of ad hoc formatters. It centralizes timezone decisions, locale behavior, invalid-input handling, compact display conventions, and text-cleaning rules so that the same data renders consistently across server and browser environments.

Source: [Utils Format source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/format.ts)

## Module Scope

The module is implemented in `openframe-frontend-core/src/utils/format.ts`. Its exported surface covers these concerns:

- Date and time rendering with explicit timezone policy.
- Program and webinar date, time, range, and duration composition.
- Media and elapsed-duration formatting.
- Number, currency, percentage, metric, and trend presentation.
- Name initials and first-name extraction.
- Slug, enum, URL, and legal-date display formatting.
- HTML stripping and profile-bio cleanup.
- Shared TypeScript option and policy types, including `FormatDateUTCOptions` and `NameInitialsOptions`.

The module has two notable local dependencies:

- `ProgramInstant` from `./program-instant`, which supplies the resolved instant, UTC fallback, and optional timezone used by program renderers.
- `vendorClassificationCopy` from `./vendor-classification`, which provides curated labels for vendor classifications before the generic underscore-to-title-case fallback is used.

## Architecture Overview

Utils Format is a leaf-style presentation utility module. Callers provide already-loaded values and receive strings or small style objects; the module does not fetch data, mutate application state, or render UI components.

```mermaid
flowchart TD
    Caller["OpenFrame UI Caller"] --> DatePolicy["Date And Time Policy"]
    Caller --> NumericPolicy["Number And Metric Policy"]
    Caller --> TextPolicy["Text And Label Policy"]
    Caller --> MediaPolicy["Duration And Media Policy"]
    DatePolicy --> IntlLayer["Intl DateTimeFormat Cache"]
    DatePolicy --> ProgramPolicy["Program And Webinar Composition"]
    NumericPolicy --> IntlNumber["Intl NumberFormat"]
    TextPolicy --> VendorCopy["Vendor Classification Copy"]
    ProgramPolicy --> ProgramInstant["ProgramInstant"]
    IntlLayer --> DisplayString["Stable Display String"]
    IntlNumber --> DisplayString
    VendorCopy --> DisplayString
    ProgramInstant --> DisplayString
    MediaPolicy --> DisplayString
```

## Component Relationships

The module groups related operations around a small number of shared policies rather than duplicating formatting logic at each call site.

```mermaid
flowchart LR
    DateInput["Date Input"] --> ValidDate["Validate And Normalize"]
    ValidDate --> ZoneRule["Resolve Explicit Zone"]
    ZoneRule --> FormatterCache["Reuse Intl Formatter"]
    FormatterCache --> DateOutput["Date Or Time Output"]
    ProgramInput["ProgramInstant Input"] --> ProgramDate["Program Date"]
    ProgramInput --> ProgramClock["Program Time Range"]
    ProgramClock --> WebinarMeta["Webinar Time Metadata"]
    RangeInput["Start And End"] --> OrderedRange["Require Forward Range"]
    OrderedRange --> DurationOutput["Duration Output"]
    NameInput["Name Input"] --> NamePolicy["Select Initial Letters"]
    NamePolicy --> AvatarOutput["Avatar Or Person Output"]
```

## Date And Time Formatting

### General Date Formatting

`formatDate` accepts a `Date` or ISO string and uses a long date shape by default: numeric year, full month, and numeric day. Invalid dates are reported with a warning and return `Invalid Date`.

The optional `timeZone` field in the supplied `Intl.DateTimeFormatOptions` is treated as the requested zone. The actual rendering is delegated to `formatDateWithTimezone`, whose default behavior is UTC rather than the machine's local timezone.

### Explicit Timezone Policy

`formatDateWithTimezone` is the central date renderer. It accepts a `Date`, ISO string, epoch-millisecond number, or missing value and returns an empty string when the input cannot be parsed.

Its timezone policy is explicit:

| Input timezone | Rendering behavior | Typical use |
| --- | --- | --- |
| IANA timezone such as `America/New_York` | Render in that zone | Events with a known wall-clock timezone |
| `null` or `undefined` | Pin output to UTC | Published dates, release dates, legal dates, and period labels |
| `VIEWER_TIMEZONE` | Use the runtime's timezone | Client UI whose meaning is specifically the viewer's local time |
| Invalid timezone | Fall back to UTC | Legacy or malformed data |

`viewerLocale` is an opt-in option. When enabled in a browser, the formatter uses `navigator.language`; otherwise it uses the fixed `en-US` locale. The default fixed locale helps server-rendered content remain deterministic.

Supported named styles include:

- `medium`: `Mar 19, 2026`
- `monthDay`: `Mar 19`
- `weekday`: `Thursday, March 19`
- `long`: `March 19, 2026`
- `numeric`: `03/19/2026`
- `monthYear` and `monthYearShort`
- Date-time styles such as `numericDateTime`, `mediumDateTime`, `weekdayDateTimeZoned`, `shortWeekdayDateTime`, `numericDateTime24h`, and `localeDateTime`

Callers may also provide raw `Intl.DateTimeFormatOptions`, but the timezone is still controlled by the explicit `timezone` argument. A `timeZone` field supplied inside the raw style is ignored.

### Formatter Caching

Creating `Intl.DateTimeFormat` instances for every table row is expensive. The module caches instances in a process-local map keyed by locale, timezone, and field configuration. This preserves the shared rendering policy while avoiding repeated formatter construction.

### Specialized Date Helpers

- `formatDateTimeYmd` produces a sortable `YYYY/MM/DD, HH:MM` representation from `formatToParts` of the shared formatter.
- `formatTimeWithTimezone` renders a wall-clock time and optionally appends a short timezone label, such as `EDT`.
- `formatDateUTC` accepts ISO dates, timestamps, epoch milliseconds, and numeric strings. It returns a configurable fallback, defaulting to `N/A`, and anchors date-only values to UTC midnight.
- `formatEntryMonthUTC` renders a reporting month as either `Mar 2026` or `March 2026`, returning `null` for missing input.
- `formatLegalDate` renders a legal-document date as stable `MM/DD/YYYY` output in `en-US` and UTC.
- `formatDateRange` combines two dates with an em dash. Bare calendar dates are UTC-pinned, while full timestamps are rendered in the viewer's timezone.
- `formatDateTimeAt` combines a viewer-local date and time with the word `at`.

## Program And Webinar Rendering

Program-aware helpers consume `ProgramInstant` so that a resolved instant and its timezone are selected once and reused by all related outputs.

- `formatProgramDate` renders the program's resolved instant, falling back to its UTC date and using the program timezone when present.
- `formatProgramDateRange` creates a compact cross-day range. It returns `null` when there is no valid end, the range is reversed, or both endpoints fall on the same displayed day. An end exactly at midnight is treated as closing the preceding day.
- `isOrderedRange` is the shared positive-interval check. Both timestamps must parse and the end must be strictly after the start.
- `formatProgramTimeRange` renders a start time or a start-to-end time range. Invalid or reversed end values are omitted rather than shown as an impossible range. When requested, only the final clock carries the timezone label.
- `formatWebinarTimeMeta` combines the program time range and a duration using ` · `, suppressing either side when it is unavailable.
- `formatDurationFromRange` calculates a positive interval from two timestamps and returns compact output such as `45m` or `1h 30m`. Missing, invalid, zero-length, and reversed ranges return an empty string.

```mermaid
sequenceDiagram
    participant View as "Program View"
    participant Format as "Utils Format"
    participant Instant as "ProgramInstant"
    participant Intl as "Intl Formatter Cache"
    View->>Format: formatWebinarTimeMeta(at, range)
    Format->>Instant: Resolve instant and timezone
    Format->>Intl: Render start and optional end in one zone
    Format->>Format: Validate ordered range
    Format->>Format: Calculate compact duration
    Format-->>View: Time, duration, or composed metadata
```

## Duration And Media Formatting

The module deliberately exposes different duration styles for different UI contexts:

| Function | Input unit | Output style | Empty or invalid behavior |
| --- | --- | --- | --- |
| `formatDurationMMSS` | Seconds | `MM:SS` or `H:MM:SS` | Empty string for falsy input |
| `formatDurationCompact` | Seconds | `2h 5m`, `1h`, or `45 min` | Empty string for falsy input |
| `formatDuration` | Seconds | `45 seconds`, `2 hours 5 minutes` | No special invalid-input guard |
| `formatDurationFromMs` | Milliseconds | `250ms`, `1.5s`, or `2.0m` | `0ms` for null, `NaN`, or negative values |
| `formatElapsed` | Milliseconds | `3s`, `1m 12s`, or `2h 5m` | `null` below one second or for invalid values |
| `formatDurationFromRange` | Two timestamps | `45m` or `1h 30m` | Empty string for non-positive or invalid ranges |

`formatDurationMMSS` is intended for media controls and timecodes. `formatDurationCompact` is intended for cards and headers. `formatDurationFromMs` is intended for telemetry and job-run dashboards. Keeping these functions separate prevents a clock-style output from being reused where a human-readable phrase is required.

## Byte And File-Size Formatting

Three helpers preserve intentionally different display contracts:

- `formatBytes` uses binary units from `Bytes` through `YB`, with two decimal places by default.
- `formatBytesShort` uses the compact `B` unit, keeps two decimal places, and caps its unit list at `TB`.
- `formatFileSize` uses one decimal place, the compact `B` unit, and caps its unit list at `GB`.

All three use a base of 1024. Their different precision, unit labels, and caps are part of the UI contract and should not be substituted casually.

## Number, Currency, And Metric Formatting

### Basic Numeric Helpers

- `formatNumber` delegates to the runtime locale for thousands separators.
- `formatPrice` uses `en-US` currency formatting and defaults to USD, including cents where the currency formatter supplies them.
- `formatCurrency` formats nullable USD values with no cents and returns `N/A` for missing values.
- `formatWholeDollars` formats a configurable currency with no cents.
- `formatPercent` renders two decimal places and returns `N/A` for missing values.

### Large And Abbreviated Numbers

`formatLargeNumber` floors values and uses whole-unit suffixes: `K`, `M`, or `B`. It preserves a leading negative sign.

`formatAbbreviatedNumber` keeps one decimal place when needed, so `1,200` becomes `1.2K` while `15,000` becomes `15K`. Values below 1,000 use locale-aware formatting.

### Compact Metrics And Trend Colors

`formatCompactMetric` supports four metric formats:

- `number`: compact `K` and `M` notation.
- `currency`: currency prefix plus compact `K`, `M`, and `B` notation.
- `percentage`: a numeric value followed by `%`.
- `months`: a rounded value followed by a configurable suffix, defaulting to `months`.

The helper accepts optional prefixes and suffixes and has explicit zero handling for each format.

`getTrendColors` maps a direction and `TrendPolarity` to ODS text and badge classes. A neutral direction or neutral polarity always uses secondary gray styling. Otherwise, a direction that represents a positive business outcome uses success styling; all other changes use error styling.

```mermaid
flowchart TD
    Metric["Metric Value"] --> MetricType{"Metric Type?"}
    MetricType -->|"number"| NumberFormat["Compact Number"]
    MetricType -->|"currency"| CurrencyFormat["Currency With Suffix"]
    MetricType -->|"percentage"| PercentFormat["Percent Display"]
    MetricType -->|"months"| MonthsFormat["Rounded Months"]
    Direction["Trend Direction"] --> Polarity["Trend Polarity"]
    Polarity --> TrendDecision{"Positive Outcome?"}
    TrendDecision -->|"Yes"| Success["ODS Success Classes"]
    TrendDecision -->|"No"| Error["ODS Error Classes"]
    TrendDecision -->|"Neutral"| Neutral["ODS Neutral Classes"]
```

## Names And Identity Text

`NameInitialsOptions` defines the initials policy:

- `maxLetters` controls the maximum number of characters and defaults to 2.
- `pick: 'all'` selects leading words, which is the default.
- `pick: 'first-last'` selects the first and last words for person-style initials.

`nameInitials` trims input, ignores words without a Unicode letter or number, extracts the first Unicode letter or digit from each selected word, and uppercases the result. It returns the supplied fallback when no usable characters exist.

Related helpers provide named policies for common UI cases:

- `personInitials` uses first-and-last selection and returns an empty string when no name is usable.
- `personFirstName` returns the first whitespace-delimited word or a configurable fallback.
- `singleInitial` returns one uppercase initial or `?` when no name is available.

These policies support avatar fallbacks, person cells, greetings, and bylines without each surface implementing its own whitespace and empty-name behavior.

## Text, URL, And Label Formatting

- `titleCaseFromSlug` splits on an explicitly supplied separator and capitalizes each resulting word. The default separator is `-`.
- `formatUnderscoreText` delegates to `titleCaseFromSlug` with `_`, preserving the distinction between hyphenated and underscored labels.
- `formatClassification` first uses the curated vendor classification copy and falls back to underscore title casing.
- `formatPricingModel` applies explicit labels for `one_time` and `self_hosted`, then uses underscore title casing for other values.
- `formatUrlForDisplay` removes the HTTP or HTTPS scheme, optional `www`, query strings, fragments, and one trailing slash. `keepWww` preserves `www` when the site name is part of the display.
- `lowerFirst` trims a sentence, removes trailing periods, and lowercases only a conventional leading capital while preserving names and acronyms such as OpenFrame and API.

## HTML And Profile-Bio Cleanup

`stripHtml` is a display-cleaning helper, not a full HTML parser or security sanitizer. It repeatedly removes tag-shaped fragments until the text is stable, then decodes common named and numeric entities and collapses whitespace.

The repeated removal protects against nested or reassembled tag patterns. The tag expression rejects angle brackets inside a tag body to avoid unnecessary backtracking. Entity decoding places `&amp;` last so an encoded entity such as `&amp;lt;` remains literal `&lt;` rather than being decoded twice.

`formatBioText` handles profile content that may contain paragraph tags or plain text:

1. Return the fallback for missing or whitespace-only input.
2. If paragraph tags are present, extract non-empty paragraph bodies and join them with spaces.
3. Otherwise strip HTML from the complete value.
4. Return the cleaned text or the fallback if nothing remains.

## Data Flow And Failure Handling

The module follows a consistent presentation boundary: normalize input, apply the relevant policy, and return a display-safe result without throwing for ordinary malformed data.

```mermaid
flowchart TD
    Raw["Raw Value"] --> TypeCheck["Identify Input Type"]
    TypeCheck --> Parse["Parse Or Normalize"]
    Parse --> Valid{"Valid Value?"}
    Valid -->|"No"| Fallback["Empty String, Null, Fallback, Or N/A"]
    Valid -->|"Yes"| Policy["Apply Display Policy"]
    Policy --> Zone["Timezone Or Locale Rule"]
    Policy --> Precision["Precision And Unit Rule"]
    Policy --> Safety["Text Cleanup Rule"]
    Zone --> Render["Render Output"]
    Precision --> Render
    Safety --> Render
```

Important failure behaviors include:

- Invalid dates in `formatDate` return `Invalid Date` and issue a warning; invalid dates in the newer explicit-zone helpers return an empty string.
- Missing values use function-specific contracts: empty string, `null`, or a caller-defined fallback.
- Invalid timezones fall back to UTC rather than breaking a surface.
- Reversed time ranges are treated as corrupt data and are not rendered as negative durations or inverted clocks.
- Nullable KPI values use `N/A` where the surrounding business UI expects an explicit missing-value marker.

## Usage Guidance

Choose the narrowest helper that matches the meaning of the data:

- Use `formatDateWithTimezone` for new date and time rendering. Make the timezone decision explicit.
- Use `null` or no timezone for content dates that must be stable across server and browser.
- Use `VIEWER_TIMEZONE` only when the product meaning is the viewer's local time.
- Use `formatProgramDate`, `formatProgramTimeRange`, and `formatWebinarTimeMeta` for `ProgramInstant`-based program data instead of reconstructing fallback chains at the call site.
- Use `formatDurationMMSS` for media controls, `formatDurationCompact` for compact cards, and `formatDurationFromMs` for elapsed telemetry.
- Preserve the distinct byte and file-size helpers because their units, precision, and caps differ intentionally.
- Use `nameInitials`, `personInitials`, or `singleInitial` rather than implementing another initials policy in a component.
- Use `stripHtml` and `formatBioText` for display cleanup, but do not treat them as a replacement for context-appropriate HTML sanitization.

## Maintenance Considerations

The most important invariant is that date and time output must not silently depend on the machine timezone or an implicit locale. Changes to the shared timezone policy can affect server rendering, browser rendering, hydration, audit output, and public content simultaneously.

The formatter cache key must continue to include every field that affects `Intl.DateTimeFormat` output. New named styles should be added to `ZONED_DATE_STYLES` rather than implemented as another independent date renderer.

When adding a formatting helper, document its input unit, output shape, missing-value behavior, locale, timezone, precision, and intended UI context. Those details distinguish the existing helpers and prevent semantically different outputs from being merged under a generic name.
