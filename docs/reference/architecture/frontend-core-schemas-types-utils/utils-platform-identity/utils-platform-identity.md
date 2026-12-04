# Utils Platform Identity

The Utils Platform Identity module is the frontend package's single source of truth for platform names, descriptions, slogans, color identities, theme information, CSS variable names, and derived utility classes. It centralizes brand decisions so presentation components, manifests, server-only code, and hub configuration consume the same values rather than maintaining independent maps.

The module is implemented in [`platform-identity.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/platform-identity.ts). It is intentionally JSX-free and dependency-free, and is exposed through the package subpath `@flamingo-stack/openframe-frontend-core/utils/platform-identity`.

## Purpose And Scope

The module solves four related problems:

- **Identity:** Maps platform keys to human-readable display names, compact names, descriptions, and slogans.
- **Branding:** Maps each platform to an accent color stem and a secondary or link color stem.
- **Theme integration:** Provides the shared dark theme and surface token names used by configuration and manifest generation.
- **Derived presentation:** Produces ODS token names, CSS variable names, Tailwind classes, CSS variable values, and legacy-compatible hex values.

The module does not render UI, import React, resolve icons, or access a database. Consumers choose how to present the values.

## Architectural Position

The module sits below higher-level UI and application configuration. It owns the semantic brand record and derives implementation-specific representations from it.

```mermaid
flowchart TD
    PlatformType["PlatformName Type"] --> Identity["Utils Platform Identity"]
    Identity --> Names["Display Names And Copy"]
    Identity --> Brand["Platform Brand Records"]
    Brand --> Tokens["ODS Tokens"]
    Brand --> Classes["Tailwind Classes"]
    Brand --> CssVars["CSS Variable Names And Values"]
    Identity --> Surface["Theme And Surface"]
    Names --> Consumers["UI, Manifests, And Configuration"]
    Tokens --> Consumers
    Classes --> Consumers
    CssVars --> Consumers
    Surface --> Consumers
```

The design deliberately keeps this dependency direction one-way:

1. `PlatformName` supplies the platform-key type.
2. This module owns the semantic strings, brand stems, theme, and surface.
3. Derived helpers expose formats required by downstream consumers.
4. UI, hub, manifest, and server-only consumers depend on those outputs.

## Package And Runtime Boundaries

The module has the following runtime characteristics:

- **JSX-free:** It can be imported by scripts and server-only modules without pulling React or icon components into their dependency graph.
- **Zero runtime dependencies:** All records and transformations are local to the module.
- **Dedicated entry point:** The package exposes a focused `utils/platform-identity` subpath.
- **Static Tailwind literals:** The stem-to-class map contains literal class strings so Tailwind's source scanner can discover them.

These constraints make the module suitable for both browser and non-browser consumers, provided those consumers only require the exported data and functions.

## Identity Model

### Platform Display Names

`platformDisplayNames` is the primary naming table for presentation. It includes the following platform keys:

| Platform Key | Display Name |
| --- | --- |
| `openmsp` | OpenMSP |
| `openframe` | OpenFrame |
| `flamingo` | Flamingo |
| `marketing-hub` | Flamingo Marketing Hub |
| `product-hub` | Flamingo Product Hub |
| `revenue-hub` | Flamingo Revenue Hub |
| `people-hub` | Flamingo People Hub |
| `coding-hub` | Flamingo Coding Hub |
| `security-hub` | Flamingo Security Hub |
| `company-hub` | Flamingo Company Hub |
| `tmcg` | TMCG |
| `mlg` | Major League GitHub |
| `universal` | Universal |

`getPlatformDisplayName` accepts a string and returns the mapped name when known. Unknown strings are returned unchanged, which preserves a useful label for forward-compatible or externally supplied platform keys.

### Short Names

`platformShortNames` contains only intentional overrides. Currently, `mlg` maps to `MLG`. `getPlatformShortName` falls back to the display name for every platform without an override. This avoids duplicating entries where the short name and display name are identical.

Short names are intended for compact surfaces such as navigation chips, manifest `short_name`, and JSON-LD `alternateName`.

### Descriptions And Slogans

`platformDescriptions` and `platformSlogans` contain platform-specific marketing and explanatory copy for `openmsp`, `openframe`, `flamingo`, `tmcg`, `mlg`, and `universal`.

The corresponding helpers are:

- `getPlatformDescription(platformName)`
- `getPlatformSlogan(platformName)`

Both return the input string when no entry exists. This fallback is different from a universal-brand fallback: it preserves unknown content rather than silently presenting it as Universal.

## Color Model

### Color Stems

`OdsColorStem` is the semantic vocabulary for supported color decisions:

- `flamingo-pink`
- `flamingo-cyan`
- `flamingo-orange`
- `open-yellow`
- `success`
- `warning`
- `error`
- `text-primary`
- `text-secondary`

A stem is intentionally more stable than a concrete CSS token or hex value. It expresses the design decision while allowing the underlying ODS implementation to remain centralized.

### ODS Token Mapping

`ODS_STEM_TOKENS` maps every stem to an ODS token name without the `--ods-` prefix. For example, `open-yellow` maps to `open-yellow-base`, while `success` maps to `attention-green-success`.

The token mapping is the canonical location for token spelling. Consumers should use `platformAccentToken` or `platformSecondaryToken` rather than rebuilding token names.

### Tailwind Class Mapping

`ODS_STEM_CLASSES` maps each stem to four static class strings:

- `text`
- `bg`
- `bgSoft`
- `borderSoft`

The soft variants use `/10` and `/30` opacity suffixes. The classes remain static literals by design; generating them from a template would prevent Tailwind's scanner from reliably retaining the required classes.

## Platform Brand Records

`PlatformBrand` contains two semantic decisions:

| Field | Meaning |
| --- | --- |
| `accentStem` | Primary brand or attention color, corresponding to the platform CSS block's accent color. |
| `secondaryStem` | Link or secondary color, corresponding to the platform CSS block's link color. |

`PLATFORM_BRAND` contains a row for every `PlatformName`. Notable distinctions include:

- OpenFrame uses `open-yellow` for its accent and `flamingo-cyan` for links.
- OpenMSP uses `open-yellow` for both values.
- MLG uses `flamingo-pink` for its accent and `flamingo-cyan` for links.
- Hub variants use distinct semantic stems such as `success`, `warning`, `flamingo-cyan`, `text-primary`, `flamingo-orange`, and `error`.
- Universal uses `text-secondary` for both values.

`getPlatformBrand` returns the requested row when known and the Universal row when the input is unknown. This is the module's standard fallback for brand behavior.

```mermaid
flowchart LR
    PlatformKey["Platform Key"] --> BrandLookup["getPlatformBrand"]
    BrandLookup --> Known["Known Platform Row"]
    BrandLookup --> Universal["Universal Fallback"]
    Known --> AccentStem["Accent Stem"]
    Known --> SecondaryStem["Secondary Stem"]
    Universal --> AccentStem
    Universal --> SecondaryStem
    AccentStem --> DerivedOutputs["Token, CSS Variable, And Class Outputs"]
    SecondaryStem --> DerivedOutputs
```

## Theme And Surface

All platforms currently use the shared `PLATFORM_THEME` value `dark`. The module keeps this as one constant rather than repeating a theme field in every platform record because no platform currently differs.

`PLATFORM_SURFACE` defines the dark surface using ODS token names:

- `background`: `system-greys-background`
- `text`: `system-greys-white`

The surface helper functions return CSS custom-property names:

- `getPlatformBackgroundVarName()` returns `--ods-system-greys-background`.
- `getPlatformTextVarName()` returns `--ods-system-greys-white`.

Although these functions include “platform” in their names, the values are currently shared because the surface is not platform-specific.

## Derived API

### Token And CSS Variable Helpers

The following helpers turn a platform key into canonical color representations:

| Function | Result |
| --- | --- |
| `platformAccentToken` | ODS token name for the accent stem. |
| `platformSecondaryToken` | ODS token name for the secondary stem. |
| `platformAccentVarName` | CSS custom-property name for the accent token. |
| `platformSecondaryVarName` | CSS custom-property name for the secondary token. |
| `getPlatformAccentColor` | `var(--ods-...)` value for the accent. |
| `getPlatformSecondaryColor` | `var(--ods-...)` value for the secondary color. |

The transformation is deterministic and composes the canonical mappings rather than maintaining separate per-platform variable maps.

```mermaid
flowchart TD
    Input["platformName: string"] --> Lookup["getPlatformBrand"]
    Lookup --> Stem["accentStem Or secondaryStem"]
    Stem --> TokenLookup["ODS_STEM_TOKENS"]
    TokenLookup --> Token["ODS Token Name"]
    Token --> VarName["--ods- CSS Variable Name"]
    VarName --> VarValue["var(--ods-...) CSS Value"]
```

### Tailwind Brand Helpers

`getPlatformBrandClasses` returns a compact object containing:

- `accentText`
- `accentBg`
- `accentBgSoft`
- `accentBorderSoft`
- `secondaryText`

The accent fields come from the platform's accent stem, while `secondaryText` comes from its secondary stem. This keeps consumers independent of the internal two-stem lookup process.

`platformColors` is generated for every `PlatformName` by applying `getPlatformBrandClasses` and selecting the accent background class. `getPlatformColor` returns the requested class or the Universal class for an unknown platform.

### Hex Compatibility Helpers

`platformHexColors` is an intentionally hand-typed hex mirror of each platform's accent token. It exists for JavaScript-value consumers such as database defaults and other places where a CSS class or CSS variable cannot be used.

`getDefaultColorForPlatform` returns the platform's hex value, falling back to Universal's `#888888` when the platform key is unknown.

The hex map is a compatibility representation, not the primary semantic source. It is locked by the package parity test against the platform-specific CSS blocks. The source comments identify this as one of two accepted copies of the color decision; the other is in `ods-colors.css`.

## End-To-End Data Flow

A typical consumer starts with a platform key and selects only the representation it needs. The module does not force all consumers to use the same output format.

```mermaid
sequenceDiagram
    participant Consumer as "Consumer"
    participant Identity as "Utils Platform Identity"
    participant Brand as "Brand Maps"
    participant Output as "Presentation Output"
    Consumer->>Identity: "Provide platform key"
    Identity->>Brand: "Resolve brand row"
    Brand-->>Identity: "Return stems or Universal fallback"
    Identity->>Output: "Derive requested token, class, variable, or hex value"
    Output-->>Consumer: "Return platform-specific value"
```

For identity copy, the same flow uses the name, description, or slogan tables. Unknown identity strings are returned unchanged; unknown brand strings use Universal brand values.

## Usage Examples

### Resolve Identity Copy

```typescript
import {
  getPlatformDisplayName,
  getPlatformShortName,
  getPlatformSlogan,
} from '@flamingo-stack/openframe-frontend-core/utils/platform-identity';

const displayName = getPlatformDisplayName('openframe');
const shortName = getPlatformShortName('mlg');
const slogan = getPlatformSlogan('flamingo');
```

### Build Theme-Aware Brand Values

```typescript
import {
  getPlatformAccentColor,
  getPlatformBrandClasses,
  getPlatformSecondaryColor,
} from '@flamingo-stack/openframe-frontend-core/utils/platform-identity';

const brandClasses = getPlatformBrandClasses('openframe');
const accentColor = getPlatformAccentColor('openframe');
const secondaryColor = getPlatformSecondaryColor('openframe');
```

The returned classes are ready for class composition, while the color values are CSS `var(...)` expressions that resolve against the active ODS theme.

### Use A JavaScript-Compatible Color

```typescript
import { getDefaultColorForPlatform } from '@flamingo-stack/openframe-frontend-core/utils/platform-identity';

const defaultColor = getDefaultColorForPlatform('openframe');
```

Use the hex helper only where a concrete JavaScript string is required. For theme-aware UI, prefer the token, variable, or class helpers.

## Invariants And Maintenance Rules

The source comments and API structure establish several important invariants:

1. **One semantic source:** Platform names, copy, color stems, theme, and surface decisions belong in this module.
2. **No duplicate dynamic class generation:** Tailwind class strings must remain static literals in `ODS_STEM_CLASSES`.
3. **Complete brand coverage:** `PLATFORM_BRAND` is typed as `Record<PlatformName, PlatformBrand>`, so adding a platform requires a brand row.
4. **Stable unknown behavior:** Identity helpers preserve unknown strings; brand and color helpers fall back to Universal.
5. **Color parity:** `platformHexColors` must stay aligned with the platform CSS blocks and the parity tests.
6. **Theme consistency:** `PLATFORM_THEME` and `PLATFORM_SURFACE` represent the currently shared dark surface model.
7. **Dependency isolation:** The module must remain JSX-free and dependency-free so scripts and server-only consumers can import it safely.

When adding a platform, update the display-name table, any available short-name override, description and slogan tables as appropriate, `PLATFORM_BRAND`, and `platformHexColors`. Then update the corresponding CSS brand block and parity tests. When adding a new stem, update `OdsColorStem`, `ODS_STEM_TOKENS`, and `ODS_STEM_CLASSES` together.

## Testing And Verification

The module's comments identify `src/__tests__/mlg-platform-leaves.test.ts` as the package test that locks the accepted hex mirror against the `[data-app-type='…']` blocks in `ods-colors.css`. The hub also maintains parity checks for its generated assets and manifests.

Verification should therefore cover:

- Every `PlatformName` has a brand row.
- Every stem used by a brand row has token and Tailwind mappings.
- Hex values match the corresponding CSS accent decisions.
- Unknown platform inputs produce the documented fallback behavior.
- The dedicated package subpath can be imported without React or UI dependencies.
- Generated manifests and configuration continue to receive the same accent, secondary, theme, and surface values.

## Integration Guidance

Use this module when a consumer needs a platform identity or brand decision. Do not introduce a new per-platform map in a component, manifest generator, hub script, or server-only module. Instead, add a narrowly scoped export here if the required representation is not already available.

Prefer semantic helpers over implementation details:

- Use `getPlatformDisplayName` instead of reading `platformDisplayNames` when the caller only needs a label.
- Use `getPlatformBrandClasses` instead of independently combining `ODS_STEM_CLASSES` entries.
- Use `getPlatformAccentColor` and `getPlatformSecondaryColor` for CSS variable values.
- Use `getDefaultColorForPlatform` only for consumers that require hex strings.

This keeps downstream code coupled to platform intent rather than to the storage shape of the identity tables.

## Source Reference

- [Utils Platform Identity source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/platform-identity.ts)
