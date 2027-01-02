# Utils Country Phone

The Utils Country Phone module provides shared country and phone-number utilities for the OpenFrame frontend. It converts `libphonenumber-js` country metadata into UI-ready records, prioritizes commonly used countries, resolves country names and aliases, generates flag emoji, validates regional phone numbers, and formats valid numbers as E.164 values.

The module is implemented in [`country-phone-utils.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/country-phone-utils.ts) and contributes the `CountryPhoneData` public interface together with the utility functions described below.

## Purpose and Scope

Utils Country Phone centralizes country-aware behavior that would otherwise be duplicated across contact forms, profile editors, onboarding flows, and other phone-number inputs. Its responsibilities are deliberately limited to:

- Building country selector data from the country metadata supplied by `libphonenumber-js`.
- Presenting the United States, Canada, United Kingdom, and Australia before the remaining countries.
- Resolving ISO alpha-2 country codes and common human-entered country-name aliases.
- Providing flag emoji for resolved countries.
- Validating a phone number in the context of a selected country.
- Formatting valid phone numbers into E.164 notation.

It does not persist phone numbers, render form controls, infer a country from a phone number without a supplied region, or provide its own phone-number metadata.

## Architecture Overview

The module is a small functional adapter around three platform or dependency services:

- `libphonenumber-js` supplies country codes, calling codes, parsing, and validation.
- `Intl.DisplayNames` supplies English country names for ISO region codes.
- Unicode regional-indicator code points provide flag emoji generation.

```mermaid
flowchart LR
    Consumer["Frontend consumer"] --> PublicApi["Utils Country Phone functions"]
    PublicApi --> CountryData["Country data builder"]
    PublicApi --> NameResolver["Name and alias resolver"]
    PublicApi --> PhoneLogic["Phone validation and formatting"]
    CountryData --> Metadata["libphonenumber-js metadata"]
    CountryData --> DisplayNames["Intl.DisplayNames"]
    CountryData --> FlagBuilder["Regional-indicator flag builder"]
    PhoneLogic --> Parser["libphonenumber-js parser and validator"]
    CountryData --> Cache["Module-level country data cache"]
```

## Public Data Model

### `CountryPhoneData`

`CountryPhoneData` describes one country as it should appear in a phone-number selector:

| Field | Type | Description |
| --- | --- | --- |
| `code` | `CountryCode` | ISO 3166-1 alpha-2 country code as recognized by `libphonenumber-js`. |
| `name` | `string` | English display name returned by `Intl.DisplayNames`, with the code as a fallback. |
| `dialCode` | `string` | International calling code prefixed with `+`, such as `+1` or `+44`. |
| `flag` | `string` | Flag emoji generated from the two-letter country code. |

The same shape is used for priority and non-priority countries, which lets consumers render both groups without additional transformation.

## Country Data Construction

`buildCountryData` is the internal construction pipeline. It obtains all supported country codes from `getCountries()`, then maps each code into a `CountryPhoneData` record.

The resulting object has two arrays:

- `priority`: records for `US`, `CA`, `GB`, and `AU`, in that explicit order.
- `others`: every remaining supported country, sorted by localized English name using `localeCompare`.

The priority list is intentionally separate from the alphabetical list. It makes common selections immediately visible while preserving complete coverage of the metadata set.

```mermaid
flowchart TD
    Start["Build country data"] --> Display["Create English region display names"]
    Display --> Codes["Read supported country codes"]
    Codes --> Priority["Map US, CA, GB, and AU"]
    Codes --> Filter["Remove priority codes"]
    Filter --> Map["Map remaining codes"]
    Map --> Sort["Sort remaining records by name"]
    Priority --> Result["Return priority and others"]
    Sort --> Result
```

### Lazy Caching

The module stores the result in the private `_cache` variable. `getCountryPhoneData` builds the arrays only on the first call and returns the cached object on subsequent calls.

This provides two benefits:

1. `Intl.DisplayNames` construction and metadata mapping occur once per module instance.
2. All lookup functions operate on the same stable country data rather than rebuilding it independently.

The cache is initialized lazily, so importing the module does not immediately perform country metadata work.

## API Reference

### `getCountryPhoneData`

```typescript
getCountryPhoneData(): { priority: CountryPhoneData[]; others: CountryPhoneData[] }
```

Returns all supported country records split into the priority and alphabetical groups.

The function does not accept filtering or locale options. Country names are always generated with the English locale, and ordering of the priority group is fixed by the module constant.

### `getCountryByCode`

```typescript
getCountryByCode(code: CountryCode): CountryPhoneData | undefined
```

Finds a country by its ISO country code. The priority group is searched first, followed by the alphabetical group.

Because the argument is typed as `CountryCode`, callers should pass a code accepted by `libphonenumber-js`. At runtime, an unknown value simply produces `undefined` when no record matches.

### `getCountryByName`

```typescript
getCountryByName(name: string): CountryPhoneData | undefined
```

Resolves a country from a user-facing name using the following sequence:

1. Return `undefined` for an empty string.
2. Convert the input to lowercase and trim surrounding whitespace.
3. Check `COUNTRY_NAME_ALIASES`.
4. If no alias matches, compare the normalized input with the generated English country names.

Alias matching is exact after normalization. It is not substring matching, fuzzy matching, transliteration, or locale-aware matching.

The alias table covers common variations including:

- United States: `USA`, `U.S.A.`, `America`, and related forms.
- United Kingdom: `UK`, `Britain`, `England`, `Scotland`, `Wales`, and `Northern Ireland`.
- Country-language names such as `Deutschland`, `España`, `Italia`, `Brasil`, `México`, `Nippon`, and `Polska`.
- Common abbreviations such as `UAE`, `NZ`, `SG`, and `HK`.

The aliases are an input-normalization convenience; they do not change the canonical `code`, `name`, `dialCode`, or `flag` returned to the caller.

### `getFlagFromCountryName`

```typescript
getFlagFromCountryName(countryName: string): string | undefined
```

Resolves a country through `getCountryByName` and returns its flag emoji. If the name cannot be resolved, the function returns `undefined` rather than throwing.

This is useful when a display layer has a country name but does not need the complete country record.

### `validatePhoneNumber`

```typescript
validatePhoneNumber(phoneNumber: string, countryCode: CountryCode): boolean
```

Validates a number for the supplied country by calling `isValidPhoneNumber` from `libphonenumber-js`.

Blank input is treated as valid:

```typescript
if (!phoneNumber.trim()) return true;
```

This behavior models an optional phone field. Required-field enforcement belongs to the consuming form and should be performed separately. Non-blank values must satisfy the regional rules understood by `libphonenumber-js`.

The country code is required because national-format numbers can only be interpreted correctly when the region is known.

### `formatPhoneE164`

```typescript
formatPhoneE164(phoneNumber: string, countryCode: CountryCode): string
```

Attempts to parse and validate the input for the supplied country. When parsing succeeds and the parsed number is valid, it returns the library-generated E.164 representation, for example `+14155552671`.

If parsing fails, throws, or produces an invalid number, the function applies a fallback:

1. Obtain the country calling code.
2. Remove every non-digit character from the input.
3. Prefix the remaining digits with the country calling code.

The fallback is intentionally best-effort. It guarantees a consistently shaped string but does not guarantee that the result is a valid telephone number.

```mermaid
flowchart TD
    Input["Phone number and country code"] --> Parse["Parse with regional context"]
    Parse --> Valid{{"Parsed number valid?"}}
    Valid -->|"Yes"| E164["Return library E.164 format"]
    Valid -->|"No"| Fallback["Read calling code and remove non-digits"]
    Parse -->|"Throws"| Fallback
    Fallback --> Result["Return calling code plus digits"]
    E164 --> Done["Formatted result"]
    Result --> Done
```

## Flag Generation

`countryCodeToFlag` converts each character in an ISO alpha-2 code into a Unicode regional-indicator symbol. For example, `US` becomes the pair of regional indicators rendered by platforms as the United States flag emoji.

The implementation uppercases the input before conversion and assumes a two-letter country code supplied by the country metadata. It is not intended to validate arbitrary strings or support subdivision flags.

Flag appearance depends on the operating system, browser, and installed fonts. The utility returns the Unicode string; it does not control how a consumer renders it.

## Component Interaction and Data Flow

The typical country-selector and phone-field flow is:

```mermaid
sequenceDiagram
    participant Form as "Phone form"
    participant Utils as "Utils Country Phone"
    participant Intl as "Intl.DisplayNames"
    participant Lib as "libphonenumber-js"

    Form->>Utils: Request country data
    Utils->>Lib: Read supported countries and calling codes
    Utils->>Intl: Resolve English country names
    Utils-->>Form: Return priority and alphabetical groups
    Form->>Utils: Resolve selected country code
    Utils-->>Form: Return CountryPhoneData
    Form->>Utils: Validate entered number
    Utils->>Lib: Validate with country context
    Lib-->>Utils: Validation result
    Utils-->>Form: Return boolean
    Form->>Utils: Format accepted number
    Utils->>Lib: Parse and format as E.164
    Lib-->>Utils: Formatted number or parse failure
    Utils-->>Form: Return E.164 or fallback string
```

## Operational Behavior and Edge Cases

### Empty and Whitespace Input

- `getCountryByName('')` returns `undefined`.
- A whitespace-only country name is normalized to an empty string and does not match a country.
- `validatePhoneNumber` treats an empty or whitespace-only number as valid.
- `formatPhoneE164` does not special-case empty input; its fallback can produce the calling-code prefix followed by no digits.

### Country Name Matching

- Matching is case-insensitive and trims leading and trailing whitespace.
- Alias matching takes precedence over generated display-name matching.
- Exact matching is required after normalization.
- An unknown name returns `undefined` and does not throw.

### Invalid Country Codes

The TypeScript API constrains country codes to `CountryCode`, but JavaScript callers can still provide invalid values. Such values may fail in the underlying `libphonenumber-js` calls, especially when obtaining a calling code. Consumers should pass canonical supported country codes from `CountryPhoneData`.

### Formatting Versus Validation

Validation and formatting have different guarantees:

- `validatePhoneNumber` reports whether a non-blank number is valid for the selected region.
- `formatPhoneE164` prefers a validated parsed result but falls back to digit cleanup even when validity cannot be established.

Consumers that require a valid normalized phone number should validate before formatting and should not treat a fallback result as proof of validity.

## Dependency Boundaries

Utils Country Phone depends on:

- `libphonenumber-js` for `CountryCode`, country enumeration, calling codes, parsing, validation, and E.164 formatting.
- The JavaScript internationalization runtime for `Intl.DisplayNames`.
- Unicode regional-indicator characters for flags.

There are no network calls, storage operations, timers, React dependencies, or application-specific service dependencies in the module. All outputs are computed locally from static metadata and caller-provided values.

## Usage Pattern

A consumer can use the module as follows:

```typescript
import {
  formatPhoneE164,
  getCountryPhoneData,
  getFlagFromCountryName,
  validatePhoneNumber,
} from './country-phone-utils';

const countries = getCountryPhoneData();
const country = countries.priority[0];
const rawNumber = '(415) 555-2671';

if (validatePhoneNumber(rawNumber, country.code)) {
  const normalized = formatPhoneE164(rawNumber, country.code);
  console.log(normalized);
}

const flag = getFlagFromCountryName('USA');
```

The selector should store the canonical country code rather than the display name. The code is stable for validation and formatting, while names and flags remain presentation data.

## Maintenance Considerations

When modifying this module:

- Keep the priority list aligned with the intended selector experience.
- Add aliases only when they map unambiguously to one ISO country code.
- Preserve the distinction between strict validation and the best-effort formatting fallback.
- Avoid replacing `CountryCode` values with free-form strings in the public API.
- Consider cache invalidation only if country metadata or locale configuration can change during the lifetime of a module instance.
- Test both canonical names and aliases, including whitespace and case normalization.
- Test regional validation with national-format and international-format inputs.
- Treat fallback formatting as a compatibility behavior, not as a validation substitute.
