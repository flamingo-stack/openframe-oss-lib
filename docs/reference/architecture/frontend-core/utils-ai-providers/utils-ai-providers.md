# Utils Ai Providers

The Utils Ai Providers module is the server-safe source of display metadata for AI model providers in the OpenFrame frontend core library. It centralizes the user-facing provider label and the monochrome icon-set name used by surfaces such as token-rate displays and model pickers.

The module contains one metadata interface, one known-provider registry, and one resolver function. It does not load icons, perform network requests, or depend on a rendering framework. Callers resolve the returned `icon` name through their own icon-set lookup when they render a provider.

## Module Scope

The Utils Ai Providers module is part of the `frontend-core` library's utility layer. Its single source file is `openframe-frontend-core/src/utils/ai-providers.ts`.

The module owns two related pieces of provider presentation metadata:

- The label people see, such as `Anthropic` or `Google Gemini`.
- The icon-set key for the provider's monochrome mark, such as `anthropic-logo-grey`.

Keeping these values together prevents separate product surfaces from developing different provider names or importing provider-specific icon components directly.

## Architecture Overview

```mermaid
flowchart LR
    BillingKey["Provider key from billing"] --> Resolver["aiProvider resolver"]
    HostState["Optional host-stated metadata"] --> Resolver
    Registry["AI_PROVIDERS registry"] --> Resolver
    Resolver --> Metadata["AiProvider metadata"]
    Metadata --> LabelSurface["Provider label surface"]
    Metadata --> IconLookup["Icon-set lookup"]
    IconLookup --> IconSurface["Provider mark surface"]
```

The resolver combines three possible sources:

1. A host-provided label or icon, when present.
2. A known entry in `AI_PROVIDERS`.
3. A deterministic fallback derived from the provider key.

The icon name is metadata only. The module intentionally leaves icon resolution to the surface that draws the mark.

## Core Components

### AiProvider

`AiProvider` is the public metadata shape returned by the resolver and used by the registry.

| Property | Type | Meaning |
| --- | --- | --- |
| `label` | `string` | The human-readable provider name. |
| `icon` | `string` | The icon set's name for the provider's monochrome mark. |

The interface is deliberately small so it can be shared by server-safe code and presentation code without carrying a component, icon object, or UI dependency.

### AI_PROVIDERS

`AI_PROVIDERS` is a read-only record keyed by the provider key sent by billing.

| Key | Label | Icon Key |
| --- | --- | --- |
| `ANTHROPIC` | `Anthropic` | `anthropic-logo-grey` |
| `OPENAI` | `OpenAI` | `openai-logo-grey` |
| `GOOGLE_GEMINI` | `Google Gemini` | `gemini-logo-grey` |

The registry is typed as `Readonly<Record<string, AiProvider>>`. This preserves the known values for callers while allowing the resolver to handle provider keys that are not yet represented in the registry.

### aiProvider

The `aiProvider` function resolves one provider record.

```typescript
function aiProvider(
  key: string,
  stated?: { label?: string | null; icon?: string | null } | null,
): AiProvider
```

Its behavior is deterministic for the same `key` and `stated` values. It does not mutate `AI_PROVIDERS` or the optional stated object.

## Resolution Rules

For each field, the resolver applies the following precedence independently:

1. Use the corresponding stated value when it is truthy.
2. Otherwise use the value from the known registry entry.
3. Otherwise derive a fallback from the provider key.

This means a host can override only one field. For example, a stated label with no stated icon still uses the known or derived icon.

```mermaid
flowchart TD
    Start["Resolve provider"] --> StatedLabel{{"Stated label exists?"}}
    StatedLabel -->|"Yes"| UseStatedLabel["Use stated label"]
    StatedLabel -->|"No"| KnownLabel{{"Known provider label exists?"}}
    KnownLabel -->|"Yes"| UseKnownLabel["Use registry label"]
    KnownLabel -->|"No"| DeriveLabel["Derive label from key"]
    UseStatedLabel --> StatedIcon{{"Stated icon exists?"}}
    UseKnownLabel --> StatedIcon
    DeriveLabel --> StatedIcon
    StatedIcon -->|"Yes"| UseStatedIcon["Use stated icon"]
    StatedIcon -->|"No"| KnownIcon{{"Known provider icon exists?"}}
    KnownIcon -->|"Yes"| UseKnownIcon["Use registry icon"]
    KnownIcon -->|"No"| DeriveIcon["Derive icon key"]
    UseStatedIcon --> Result["Return AiProvider"]
    UseKnownIcon --> Result
    DeriveIcon --> Result
```

### Key Normalization

The private `words` helper normalizes a provider key by:

1. Converting it to lowercase.
2. Splitting on every run of non-ASCII-alphanumeric characters.
3. Removing empty segments.

For example, `GOOGLE_GEMINI` becomes the words `google` and `gemini`.

### Fallback Labels

When no stated or known label is available, each normalized word is capitalized and the words are joined with spaces.

Examples:

| Input key | Fallback label |
| --- | --- |
| `OPEN_SOURCE_AI` | `Open Source Ai` |
| `provider-2` | `Provider 2` |
| An empty string | The original key, which is also an empty string |

Known entries take precedence, so `GOOGLE_GEMINI` resolves to `Google Gemini` rather than the mechanically derived `Google Gemini` only by coincidence; `ANTHROPIC` resolves to the curated `Anthropic` label.

### Fallback Icons

When no stated or known icon is available, the normalized words are joined with hyphens and suffixed with `-logo-grey`.

For example, an unknown key of `ACME_AI` produces the icon key `acme-ai-logo-grey`. This naming convention allows an icon added to the icon set to become available to the resolver without changing this utility.

## Provider Resolution Flow

```mermaid
sequenceDiagram
    participant Surface as "UI surface"
    participant Resolver as "aiProvider"
    participant Registry as "AI_PROVIDERS"
    participant Icons as "Icon set"
    Surface->>Resolver: "Pass provider key and optional stated metadata"
    Resolver->>Registry: "Read known entry by key"
    Registry-->>Resolver: "Known metadata or no entry"
    Resolver-->>Surface: "Return label and icon key"
    Surface->>Icons: "Resolve returned icon key"
    Icons-->>Surface: "Return provider mark"
```

The registry lookup and fallback derivation happen synchronously. Icon resolution occurs after the utility returns and remains the responsibility of the rendering surface.

## Usage Patterns

### Resolve A Known Provider

```typescript
const provider = aiProvider('ANTHROPIC');

// provider.label === 'Anthropic'
// provider.icon === 'anthropic-logo-grey'
```

### Resolve With Host Metadata

```typescript
const provider = aiProvider('OPENAI', {
  label: 'Hosted OpenAI',
  icon: 'hosted-openai-logo-grey',
});

// The stated label and icon take precedence over the registry values.
```

### Override One Field

```typescript
const provider = aiProvider('ANTHROPIC', {
  label: 'Internal Assistant',
});

// provider.label === 'Internal Assistant'
// provider.icon === 'anthropic-logo-grey'
```

### Resolve An Unknown Provider

```typescript
const provider = aiProvider('ACME_AI');

// provider.label === 'Acme Ai'
// provider.icon === 'acme-ai-logo-grey'
```

Callers should pass the provider key unchanged when possible. The resolver performs normalization only for fallback generation; known-provider lookup uses the key as supplied.

## Data Flow And Ownership

The module establishes a clear ownership boundary:

- Billing supplies the provider key.
- A host may supply authoritative label and icon metadata.
- `AI_PROVIDERS` supplies curated defaults for known keys.
- `aiProvider` produces a complete `AiProvider` record.
- The consuming surface resolves the icon name through the icon set.
- The consuming surface decides how to display the label and mark.

```mermaid
flowchart TD
    Billing["Billing provider key"] --> Host["Host record"]
    Host --> Resolver["aiProvider"]
    Defaults["Curated defaults"] --> Resolver
    Resolver --> Record["Complete provider record"]
    Record --> DisplayName["Display provider label"]
    Record --> FindIcon["Call icon lookup"]
    FindIcon --> DisplayMark["Display provider mark"]
```

The utility does not decide which model picker, token-rate table, or other surface consumes the metadata. It only ensures that each surface starts from the same provider identity rules.

## Extension Behavior

To add a provider with curated branding:

1. Add a key to `AI_PROVIDERS`.
2. Provide its preferred human-readable `label`.
3. Provide the matching monochrome icon-set `icon` key.
4. Ensure the icon set contains the referenced mark.

Unknown providers do not require a registry change to receive a readable label and predictable icon key. However, a registry entry is appropriate when the provider's display name is not safely derivable from its billing key or when its icon naming does not follow the fallback convention.

## Edge Cases And Contracts

- `stated` may be omitted or `null`.
- `stated.label` and `stated.icon` may be `null`; these values do not override defaults.
- Empty strings are falsy and therefore do not override known or derived values.
- Known-provider lookup is case-sensitive because registry keys are uppercase billing keys. A differently cased known key is treated as unknown and receives fallback metadata.
- Fallback tokenization keeps only lowercase ASCII letters and digits after splitting.
- An unknown key containing only separators produces no normalized words. Its label falls back to the original key, while its icon follows the constructed suffix pattern.
- The returned object is newly created for each call, so callers can safely treat the result as their own value.

## Testing Considerations

Tests for this module should verify the independent precedence of the label and icon fields rather than testing only complete overrides. The important cases are:

- Each known registry key returns its curated label and icon.
- A stated label overrides a known label.
- A stated icon overrides a known icon.
- A stated value of `null` does not override a default.
- An unknown key produces a title-like fallback label.
- An unknown key produces the `<normalized-key>-logo-grey` icon convention.
- Keys with underscores, hyphens, and repeated separators normalize consistently.
- A differently cased known key follows the documented unknown-key behavior.

## Operational Characteristics

The Utils Ai Providers module has no external runtime dependencies and no configuration surface. Its operations are local string and record lookups, so resolution is synchronous and suitable for server-safe code. The module also avoids importing icon implementations, reducing coupling between shared metadata and the UI icon system.

## Summary

The Utils Ai Providers module provides a small but central contract for AI provider presentation. `AI_PROVIDERS` defines curated defaults, `AiProvider` describes the portable metadata shape, and `aiProvider` merges host overrides with known values and deterministic fallbacks. Together they let billing-driven and newly introduced providers appear consistently across frontend surfaces while keeping icon rendering outside the utility layer.
