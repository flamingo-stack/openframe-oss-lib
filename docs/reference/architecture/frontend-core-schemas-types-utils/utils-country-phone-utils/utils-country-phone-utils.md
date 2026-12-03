# Utils Country Phone Utils

The Utils Country Phone Utils module provides shared country and telephone-number utilities for the OpenFrame frontend. It combines `libphonenumber-js` metadata with the platform `Intl.DisplayNames` API to expose country selector data, country-name lookup, flag rendering, phone validation, and E.164 formatting.

The module is implemented in [`openframe-frontend-core/src/utils/country-phone-utils.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/country-phone-utils.ts) and is published as part of `@flamingo-stack/openframe-frontend-core`.

## Responsibilities

The Utils Country Phone Utils module has five closely related responsibilities:

- Define the `CountryPhoneData` shape used by country selectors and phone fields.
- Build a complete country list from `libphonenumber-js` country metadata.
- Keep frequently used countries at the top of a selector.
- Resolve country records from ISO codes or common human-readable names.
- Validate and format phone numbers using country-aware parsing rules.

It is a utility module rather than a service. It does not persist data, perform network requests, or manage form state.

## Architecture Overview

The module has a small adapter architecture. External metadata supplies the supported country codes and calling codes, while the runtime supplies localized English country names. The exported functions provide lookup and phone-number operations over that assembled data.

```mermaid
flowchart LR
    Consumer["Frontend Consumer"] --> CountryApi["Country Lookup API"]
    Consumer --> PhoneApi["Phone Validation And Formatting API"]
    CountryApi --> CountryCache["Module Country Cache"]
    CountryCache --> Builder["Country Data Builder"]
    Builder --> LibMetadata["libphonenumber-js Metadata"]
    Builder --> IntlNames["Intl.DisplayNames English Region Names"]
    PhoneApi --> LibPhone["libphonenumber-js Parsing And Validation"]
```

## Core Data Model

### CountryPhoneData

`CountryPhoneData` describes one country as it appears in a country selector or as the result of a country lookup.

| Property | Type | Description |
| --- | --- | --- |
| `code` | `CountryCode` | ISO 3166-1 alpha-2 country code used by `libphonenumber-js`. |
| `name` | `string` | English region name returned by `Intl.DisplayNames`, or the code when no display name is available. |
| `dialCode` | `string` | International calling code prefixed with `+`, such as `+1`. |
| `flag` | `string` | Flag emoji generated from the two-letter country code. |

The `CountryCode` type is imported from `libphonenumber-js`, so callers should pass supported two-letter country codes rather than arbitrary country names when using code-based APIs.

## Country Data Construction

Country data is created lazily by `buildCountryData`. The builder performs the following steps:

1. Creates an English region-name formatter with `Intl.DisplayNames`.
2. Reads all supported country codes from `getCountries()`.
3. Converts each code into a `CountryPhoneData` record.
4. Places `US`, `CA`, `GB`, and `AU` in the priority collection, preserving that order.
5. Removes those priority codes from the remaining collection.
6. Sorts the remaining countries alphabetically by display name.

```mermaid
flowchart TD
    Start["Request Country Data"] --> Cached{"Cache Available?"}
    Cached -->|"Yes"| ReturnCache["Return Priority And Other Lists"]
    Cached -->|"No"| ReadCodes["Read Supported Country Codes"]
    ReadCodes --> BuildRecords["Build Code Name Dial Code And Flag Records"]
    BuildRecords --> Split["Split Priority Countries From Others"]
    Split --> Sort["Sort Other Countries By English Name"]
    Sort --> Store["Store Module Cache"]
    Store --> ReturnCache
```

### Priority Countries

The priority list is fixed:

1. United States (`US`)
2. Canada (`CA`)
3. United Kingdom (`GB`)
4. Australia (`AU`)

The priority records are not alphabetically sorted. The remaining records are sorted using `localeCompare` on their generated English names.

### Flag Generation

`countryCodeToFlag` converts each letter in an ISO alpha-2 code into its corresponding Regional Indicator Symbol Letter and joins the two symbols into a flag emoji. The function uppercases the input before conversion, so lowercase input codes are handled consistently.

## Public API

### `getCountryPhoneData`

```typescript
function getCountryPhoneData(): {
  priority: CountryPhoneData[];
  others: CountryPhoneData[];
}
```

Returns all country data in two arrays:

- `priority`: the four predefined priority countries.
- `others`: every other country supported by `libphonenumber-js`, sorted by English display name.

The first call builds and caches the result. Later calls return the cached object and do not rebuild the metadata-derived arrays.

Because the cache is module-scoped, it is shared by all consumers within the same JavaScript module instance. The returned arrays are the cached arrays, so consumers should avoid mutating them.

### `getCountryByCode`

```typescript
function getCountryByCode(code: CountryCode): CountryPhoneData | undefined
```

Looks up a country by its ISO country code. The priority list is searched first, followed by the alphabetically sorted list. An unsupported or absent code produces `undefined`.

### `getCountryByName`

```typescript
function getCountryByName(name: string): CountryPhoneData | undefined
```

Resolves a country using a case-insensitive, trimmed name. Resolution occurs in two stages:

1. The normalized value is checked against the alias table.
2. If no alias matches, the normalized value is compared with generated English country names.

An empty string returns `undefined`. Alias matching is exact after lowercasing and trimming; it does not perform partial, fuzzy, or accent-insensitive matching.

The alias table covers common variants for countries including the United States, United Kingdom, Canada, Australia, Germany, France, Spain, Italy, the Netherlands, Russia, China, Korea, Taiwan, the United Arab Emirates, New Zealand, Switzerland, Brazil, Mexico, Japan, India, South Africa, Israel, Ukraine, Poland, Vietnam, the Philippines, Singapore, Hong Kong, and Ireland.

Some aliases intentionally map to a specific ISO code when a geographic name can be ambiguous. For example, `korea` maps to South Korea (`KR`), while `north korea` and `dprk` map to North Korea (`KP`).

### `getFlagFromCountryName`

```typescript
function getFlagFromCountryName(countryName: string): string | undefined
```

Convenience wrapper that resolves a country with `getCountryByName` and returns its flag emoji. It returns `undefined` when the name cannot be resolved.

### `validatePhoneNumber`

```typescript
function validatePhoneNumber(
  phoneNumber: string,
  countryCode: CountryCode,
): boolean
```

Validates a phone number using `libphonenumber-js` and the supplied country context. The behavior is:

- Whitespace-only or empty input returns `true`, treating an empty phone field as optional.
- Non-empty input is passed to `isValidPhoneNumber` with the supplied country code.
- The result reflects the library's country-aware numbering rules and metadata.

This function does not normalize or format the value. Validation and formatting are separate operations.

### `formatPhoneE164`

```typescript
function formatPhoneE164(
  phoneNumber: string,
  countryCode: CountryCode,
): string
```

Attempts to return a valid phone number in E.164 format:

1. Parses the input using the supplied country code.
2. If parsing succeeds and the parsed number is valid, returns `parsed.format('E.164')`.
3. If parsing throws or the parsed number is invalid, removes all non-digit characters from the original input.
4. Prefixes those digits with the selected country's calling code.

The fallback is deliberately best-effort. It returns a string even when the input is not a valid phone number, so callers that require correctness should validate separately before relying on the formatted value.

```mermaid
sequenceDiagram
    participant Consumer as Frontend Consumer
    participant Utils as Utils Country Phone Utils
    participant Parser as libphonenumber-js
    Consumer->>Utils: formatPhoneE164(number, country)
    Utils->>Parser: parsePhoneNumber(number, country)
    alt Parsed number is valid
        Parser-->>Utils: Valid phone object
        Utils-->>Consumer: E.164 formatted number
    else Parse fails or number is invalid
        Parser-->>Utils: Error or invalid result
        Utils->>Parser: getCountryCallingCode(country)
        Utils-->>Consumer: Calling code plus digits-only input
    end
```

## Lookup And Formatting Flows

### Country Selector Flow

A country selector should call `getCountryPhoneData` once during initialization, render `priority` before `others`, and use the `code`, `name`, `dialCode`, and `flag` properties to render each option. The returned `code` can then be passed to the phone validation and formatting functions.

```mermaid
flowchart TD
    Selector["Country Selector"] --> Load["getCountryPhoneData()"]
    Load --> Priority["Render Priority Countries"]
    Load --> Others["Render Alphabetical Other Countries"]
    Priority --> Select["User Selects Country Code"]
    Others --> Select
    Select --> PhoneField["Use Country Code With Phone Utilities"]
```

### Name To Flag Flow

Use `getFlagFromCountryName` when an upstream record contains a country name instead of an ISO code. The helper handles configured aliases before checking generated English display names.

```mermaid
flowchart TD
    Input["Country Name Input"] --> Normalize["Trim And Lowercase"]
    Normalize --> Alias{"Alias Match?"}
    Alias -->|"Yes"| CodeLookup["Look Up Mapped ISO Code"]
    Alias -->|"No"| NameLookup["Match Generated English Name"]
    CodeLookup --> Result["Return Country Flag Or Undefined"]
    NameLookup --> Result
```

## Dependencies And Runtime Requirements

### `libphonenumber-js`

The module relies on `libphonenumber-js` for:

- The `CountryCode` type.
- The complete supported-country list from `getCountries`.
- International calling codes from `getCountryCallingCode`.
- Country-aware validity checks from `isValidPhoneNumber`.
- Parsing and E.164 formatting from `parsePhoneNumber`.

The module therefore inherits the library's metadata coverage and numbering rules.

### `Intl.DisplayNames`

The runtime must provide `Intl.DisplayNames` with region-name support. The module requests English names using `{ type: 'region' }`. If the runtime cannot provide a name for a code, the code itself is used as the display name.

## Caching And State

The module maintains a single private cache:

```typescript
let _cache: {
  priority: CountryPhoneData[];
  others: CountryPhoneData[];
} | null = null;
```

The cache is initially `null`. `getCountryPhoneData` initializes it on first access, and all lookup functions reuse it. There is no invalidation API because the source metadata and English display-name strategy are static for the lifetime of the module instance.

This design avoids repeatedly constructing `Intl.DisplayNames`, iterating over the country metadata, generating flag emojis, and sorting the country list.

## Error And Edge-Case Behavior

- `getCountryByName('')` and `getFlagFromCountryName('')` do not throw; they return `undefined` through the empty-name guard.
- Unknown country names and unsupported exact names return `undefined`.
- Name matching is case-insensitive and whitespace-trimmed.
- Alias matching is exact after normalization; arbitrary spelling variations are not inferred.
- `validatePhoneNumber` treats blank input as valid because the field is considered optional.
- `formatPhoneE164` catches parsing exceptions and applies a digits-only fallback.
- The formatting fallback may return a non-valid number. Use `validatePhoneNumber` when validation is required.
- The country code passed to phone operations should be a valid `CountryCode` supported by `libphonenumber-js`.

## Usage Example

```typescript
import {
  formatPhoneE164,
  getCountryPhoneData,
  getFlagFromCountryName,
  validatePhoneNumber,
} from './country-phone-utils';

const countries = getCountryPhoneData();
const selectedCountry = countries.priority[0].code;
const input = '(415) 555-2671';

const isValid = validatePhoneNumber(input, selectedCountry);
const e164 = formatPhoneE164(input, selectedCountry);
const flag = getFlagFromCountryName('USA');

console.log({ isValid, e164, flag });
```

The example demonstrates the intended separation of concerns: country data drives selection, validation checks user input, formatting produces the transport representation, and name-to-flag lookup handles display-oriented country names.

## Maintenance Guidance

When changing this module:

- Keep `CountryPhoneData` compatible with country-selector consumers.
- Add aliases only when they map unambiguously to one ISO country code.
- Preserve the priority ordering unless product requirements change.
- Treat the `formatPhoneE164` fallback as a compatibility behavior; changing it can affect values submitted by callers that skip validation.
- Verify `Intl.DisplayNames` behavior in every supported runtime, especially when adding server-side rendering or non-browser execution.
- Keep phone validation and formatting delegated to `libphonenumber-js` rather than duplicating numbering rules locally.
