# Utils Platform Identity

The Utils Platform Identity module is the single source of truth for platform-facing identity and brand decisions in OpenFrame's frontend core. It centralizes human-readable names, descriptions, slogans, ODS colour stems, theme and surface tokens, CSS variable names, Tailwind classes, and default hexadecimal colours.

The module is deliberately JSX-free and dependency-light. It can be imported by browser components, server-only modules, hub configuration, manifest generation, and scripts without pulling React, icon implementations, or the broader utilities barrel into the dependency graph.

## Purpose and Scope

The Utils Platform Identity module provides four related capabilities:

1. **Platform copy** — display names, short names, descriptions, and slogans.
2. **Semantic brand identity** — accent and secondary colour stems for every supported platform.
3. **Derived presentation values** — ODS token names, CSS variable names, Tailwind classes, and `var(...)` colour values.
4. **Runtime fallbacks and compatibility values** — universal-brand fallback behaviour and a tested hexadecimal mirror for consumers that require JavaScript colour values.

The module imports `PlatformName` from the shared platform types. All other data and functions are defined locally so the module remains safe for standalone entry-point consumers.

## Architectural Role

Platform identity data flows outward from this module into presentation, configuration, and generated metadata. Consumers should derive values through the exported functions rather than creating parallel platform maps.

```mermaid
flowchart LR
    PlatformName["PlatformName type"] --> Identity["Utils Platform Identity"]
    Identity --> Copy["Names, descriptions, slogans"]
    Identity --> Brand["Platform brand records"]
    Identity --> Tokens["ODS tokens and CSS variables"]
    Identity --> Classes["Tailwind brand classes"]
    Identity --> Hex["Default hexadecimal colours"]
    Copy --> UI["Platform UI and metadata"]
    Brand --> Config["Platform configuration"]
    Tokens --> Theme["Theme and manifest colour values"]
    Classes --> Badges["Badges and themed components"]
    Hex --> DataConsumers["Database and JavaScript colour consumers"]
```

### Design Constraints

- **Single source of truth:** Platform strings and colour decisions belong in this module.
- **Derivation over duplication:** Classes, CSS variable names, and runtime colour values are calculated from brand stems and token maps.
- **Static Tailwind literals:** `ODS_STEM_CLASSES` contains literal class strings so Tailwind's scanner can discover them.
- **Safe unknown-platform behaviour:** Display helpers return the supplied platform name when no copy exists; brand and colour helpers fall back to `universal`.
- **Theme consistency:** All platforms currently use the shared dark theme and surface tokens.
- **Parity protection:** The platform brand table and hexadecimal mirror are intended to remain aligned with the platform-specific blocks in `ods-colors.css` and the package's parity tests.

## Platform Copy Model

The copy model separates full display names from compact labels and descriptive metadata.

### Brand Names

`BRAND_NAME` is the human-facing company name, `flamingo`, and `BRAND_LEGAL_NAME` is the legal entity spelling, `Flamingo AI, Inc.`. They serve different consumers and must not be substituted for one another.

`BRAND_PRODUCT_NAMES` derives product names from `BRAND_NAME` for Code Review, Code Graph, Code Documentation, and Preview. The private `brandHub` helper similarly constructs hub names such as `flamingo Marketing Hub`.

`platformDisplayNames` defines names for OpenMSP, OpenSec, OpenFrame, flamingo, the company hubs, TMCG, Major League GitHub, and Universal. `platformShortNames` is intentionally sparse: MLG is the only explicit compact override, and other platforms fall back to their display names.

`platformDescriptions` and `platformSlogans` provide descriptive and promotional copy for the platforms that need it. Their getters use the supplied platform identifier as the fallback when no entry exists.

### Copy Lookup Flow

```mermaid
flowchart TD
    Input["Platform identifier"] --> Display["getPlatformDisplayName"]
    Input --> Short["getPlatformShortName"]
    Input --> Description["getPlatformDescription"]
    Input --> Slogan["getPlatformSlogan"]
    Display --> DisplayMap["platformDisplayNames"]
    Short --> ShortMap["platformShortNames"]
    ShortMap -->|"missing override"| Display
    Description --> DescriptionMap["platformDescriptions"]
    Slogan --> SloganMap["platformSlogans"]
    DisplayMap --> Result["Presentation copy"]
    DescriptionMap --> Result
    SloganMap --> Result
```

## Colour Vocabulary

### ODS Colour Stems

`OdsColorStem` is the semantic vocabulary used by the module. It includes Flamingo brand colours, Open yellow, status colours, and primary and secondary text neutrals:

- `flamingo-pink`
- `flamingo-cyan`
- `flamingo-orange`
- `flamingo-violet`
- `open-yellow`
- `success`
- `warning`
- `error`
- `text-primary`
- `text-secondary`

`ODS_STEM_TOKENS` maps each stem to the ODS token name without the `--ods-` prefix. This is the canonical location for token spelling.

`ODS_STEM_CLASSES` maps each stem to static Tailwind class strings for text, background, soft background, and soft border usage. The literals are intentionally not assembled dynamically because Tailwind's source scanner must see the complete class names.

### Theme and Surface

`PLATFORM_THEME` is the shared `dark` theme. `PLATFORM_SURFACE` defines the dark surface using the `system-greys-background` background token and `system-greys-white` text token.

`getPlatformBackgroundVarName` and `getPlatformTextVarName` turn those surface token names into CSS custom-property names:

- `--ods-system-greys-background`
- `--ods-system-greys-white`

These values are global to the current theme model rather than platform-specific.

## Platform Brand Records

`PlatformBrand` contains two semantic decisions:

- `accentStem` — the primary brand colour, represented by the platform's accent colour.
- `secondaryStem` — the link or secondary colour.

`PLATFORM_BRAND` supplies one row for every `PlatformName`. Most platforms use the same stem for both roles. OpenFrame and MLG intentionally distinguish accent and secondary colours, while Universal uses `text-secondary` for both.

| Platform | Accent stem | Secondary stem |
| --- | --- | --- |
| OpenFrame | `open-yellow` | `flamingo-cyan` |
| OpenMSP | `open-yellow` | `open-yellow` |
| OpenSec | `open-yellow` | `open-yellow` |
| flamingo | `flamingo-pink` | `flamingo-pink` |
| Marketing Hub | `flamingo-pink` | `flamingo-pink` |
| Product Hub | `success` | `success` |
| Revenue Hub | `warning` | `warning` |
| People Hub | `flamingo-cyan` | `flamingo-cyan` |
| Coding Hub | `text-primary` | `text-primary` |
| Security Hub | `flamingo-orange` | `flamingo-orange` |
| Investment Hub | `flamingo-violet` | `flamingo-violet` |
| Company Hub | `error` | `error` |
| TMCG | `flamingo-pink` | `flamingo-pink` |
| MLG | `flamingo-pink` | `flamingo-cyan` |
| Universal | `text-secondary` | `text-secondary` |

`getPlatformBrand` returns the requested row or the Universal row for an unknown identifier. This makes downstream colour calculations total even when input originates outside the `PlatformName` union.

## Derived Colour APIs

The module exposes a consistent derivation pipeline:

```mermaid
flowchart TD
    Name["Platform name"] --> BrandLookup["getPlatformBrand"]
    BrandLookup --> Stems["accentStem and secondaryStem"]
    Stems --> TokenLookup["ODS_STEM_TOKENS"]
    Stems --> ClassLookup["ODS_STEM_CLASSES"]
    TokenLookup --> TokenValues["platformAccentToken and platformSecondaryToken"]
    TokenValues --> Variables["platformAccentVarName and platformSecondaryVarName"]
    Variables --> CssValues["getPlatformAccentColor and getPlatformSecondaryColor"]
    ClassLookup --> BrandClasses["getPlatformBrandClasses"]
    BrandLookup --> PlatformColors["platformColors"]
    PlatformColors --> ColorLookup["getPlatformColor"]
    HexMap["platformHexColors"] --> DefaultColor["getDefaultColorForPlatform"]
```

### Token and Variable Functions

- `platformAccentToken` returns the ODS token name for the accent stem.
- `platformSecondaryToken` returns the ODS token name for the secondary stem.
- `platformAccentVarName` returns the accent CSS variable name, such as `--ods-open-yellow-base`.
- `platformSecondaryVarName` returns the secondary CSS variable name.
- `getPlatformAccentColor` returns a CSS `var(...)` value suitable for configuration data.
- `getPlatformSecondaryColor` returns the equivalent secondary CSS `var(...)` value.

### Tailwind Class Functions

`getPlatformBrandClasses` returns an object with these fields:

- `accentText`
- `accentBg`
- `accentBgSoft`
- `accentBorderSoft`
- `secondaryText`

The function resolves both stems through `ODS_STEM_CLASSES`, so a platform's presentation stays synchronized with its semantic brand record.

`platformColors` is a generated map of platform names to accent background classes. `getPlatformColor` reads that map and falls back to Universal's class for unknown identifiers.

## Hexadecimal Compatibility Map

`platformHexColors` is a deliberately maintained mirror of each platform's accent token. It exists for consumers that need a concrete JavaScript colour value, including database defaults and other non-CSS contexts.

The primary values are:

| Platform group | Hexadecimal accent |
| --- | --- |
| OpenMSP, OpenSec, OpenFrame | `#ffc008` |
| flamingo, Marketing Hub, TMCG, MLG | `#f357bb` |
| Universal | `#888888` |
| Product Hub | `#5ea62e` |
| Revenue Hub | `#e1b32f` |
| People Hub | `#5efaf0` |
| Coding Hub | `#fafafa` |
| Security Hub | `#ff8a3d` |
| Investment Hub | `#a78bfa` |
| Company Hub | `#f36666` |

`getDefaultColorForPlatform` returns the requested hexadecimal value or Universal's `#888888` when the identifier is unknown.

The hexadecimal map is not a replacement for the semantic stem model. It is an accepted compatibility copy and must remain in parity with the platform colour blocks in `ods-colors.css`, as enforced by the package's platform-leaves test.

## End-to-End Processing

The following sequence shows how a platform identifier becomes user-facing identity and theme data.

```mermaid
sequenceDiagram
    participant Consumer as Consumer module
    participant Identity as Utils Platform Identity
    participant Brand as Brand maps
    participant Output as UI or metadata
    Consumer->>Identity: Request platform copy and colour data
    Identity->>Brand: Resolve display maps and brand row
    Brand-->>Identity: Return names, stems, tokens, or classes
    Identity-->>Consumer: Return derived values
    Consumer->>Output: Apply labels, classes, CSS variables, or manifest values
```

## Public API Summary

### Identity Constants

- `BRAND_NAME`
- `BRAND_LEGAL_NAME`
- `BRAND_PRODUCT_NAMES`
- `platformDisplayNames`
- `platformShortNames`
- `platformDescriptions`
- `platformSlogans`
- `ODS_STEM_TOKENS`
- `ODS_STEM_CLASSES`
- `PLATFORM_THEME`
- `PLATFORM_SURFACE`
- `PLATFORM_BRAND`
- `platformColors`
- `platformHexColors`

### Types

- `OdsColorStem`
- `PlatformBrand`

### Functions

- `getPlatformDisplayName`
- `getPlatformShortName`
- `getPlatformDescription`
- `getPlatformSlogan`
- `getPlatformBackgroundVarName`
- `getPlatformTextVarName`
- `getPlatformBrand`
- `platformAccentToken`
- `platformSecondaryToken`
- `platformAccentVarName`
- `platformSecondaryVarName`
- `getPlatformAccentColor`
- `getPlatformSecondaryColor`
- `getPlatformBrandClasses`
- `getPlatformColor`
- `getDefaultColorForPlatform`

## Usage Guidance

### Prefer Derived APIs

Use `getPlatformBrand`, `getPlatformBrandClasses`, `getPlatformAccentColor`, and `getPlatformSecondaryColor` instead of rebuilding platform-specific conditionals in a component or service.

```typescript
import {
  getPlatformBrand,
  getPlatformBrandClasses,
  getPlatformDisplayName,
} from '@flamingo-stack/openframe-frontend-core/utils/platform-identity';

const platform = 'openframe';
const brand = getPlatformBrand(platform);
const classes = getPlatformBrandClasses(platform);
const label = getPlatformDisplayName(platform);
```

### Choose the Correct Colour Representation

- Use semantic stems when selecting or reasoning about a brand colour.
- Use ODS token and variable helpers for CSS-driven theme configuration.
- Use Tailwind class helpers for component styling.
- Use `getDefaultColorForPlatform` only where a concrete hexadecimal value is required.

### Preserve Unknown-Input Behaviour

The APIs intentionally have different fallback semantics:

- Copy getters return the original identifier when a copy entry is missing.
- Brand, class, background-class, and hexadecimal helpers use the Universal brand fallback.

Callers should not assume that an unknown identifier will produce a known display label.

## Maintenance and Verification

When adding or changing a platform:

1. Add or update its display name in `platformDisplayNames`.
2. Add a short-name override only when the compact label differs from the display name.
3. Add descriptive copy and a slogan when the platform exposes those fields.
4. Add the platform's `PlatformBrand` row.
5. Confirm both stems exist in `OdsColorStem`, `ODS_STEM_TOKENS`, and `ODS_STEM_CLASSES`.
6. Add the hexadecimal accent value to `platformHexColors`.
7. Update the corresponding `[data-app-type]` colour block in `ods-colors.css` when required.
8. Run the package parity tests, including `src/__tests__/mlg-platform-leaves.test.ts`.

Avoid introducing a second platform identity table in a consumer. The module's purpose is to prevent drift between badges, configuration, manifests, theme colours, and generated metadata.

## Failure Modes and Safeguards

| Situation | Behaviour |
| --- | --- |
| Unknown display-name key | Returns the supplied identifier. |
| Unknown description or slogan key | Returns the supplied identifier. |
| Unknown brand key | Uses the Universal brand row. |
| Unknown Tailwind colour key | Uses Universal's accent background class. |
| Unknown hexadecimal colour key | Uses Universal's `#888888`. |
| New stem without a token or class mapping | Type and map completeness checks expose the inconsistency during development. |
| Hex map differs from CSS platform colours | Platform parity tests are expected to fail. |

## Source Location

The implementation is in `openframe-frontend-core/src/utils/platform-identity.ts`. Its package subpath is `@flamingo-stack/openframe-frontend-core/utils/platform-identity`.
