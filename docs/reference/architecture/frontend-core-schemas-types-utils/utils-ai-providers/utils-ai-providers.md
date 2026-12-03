# Utils Ai Providers

The Utils Ai Providers module is the shared, server-safe provider catalog for frontend surfaces that display AI model providers. It defines the provider display contract, stores the product's known provider metadata, and resolves a provider key into a label and icon name with predictable fallback behavior.

The module is implemented in `openframe-frontend-core/src/utils/ai-providers.ts` and currently exposes the `AiProvider` interface, the `AI_PROVIDERS` catalog, and the `aiProvider` resolver function.

## Purpose and Scope

Utils Ai Providers centralizes two pieces of presentation metadata:

- The human-readable provider label, such as `Anthropic` or `Google Gemini`.
- The monochrome icon-set name used to render the provider mark.

The module deliberately stores icon names rather than importing icon components. This keeps the data server-safe and allows rendering surfaces to resolve the icon through the shared icon set when they draw the provider.

The catalog is intended for any surface that presents a provider, including model pickers and token-rate displays. It also supports providers not yet present in the catalog, providers whose metadata is supplied by a host or server record, and provider keys that need to be rendered without a prior catalog entry.

## Architecture Overview

```mermaid
flowchart LR
    Consumer["Frontend Consumer"] --> Resolver["aiProvider Resolver"]
    Resolver --> Stated["Stated Provider Metadata"]
    Resolver --> Catalog["AI_PROVIDERS Catalog"]
    Resolver --> Fallback["Key-Based Fallback"]
    Resolver --> Provider["AiProvider Result"]
    Provider --> IconSet["Shared Icon Set"]
```

The resolver is the module's decision point. It combines optional metadata supplied by a host with the local catalog and then produces a normalized `AiProvider` value. Icon rendering remains outside this module.

## Public Components

### AiProvider

`AiProvider` is the public TypeScript interface for resolved provider metadata.

| Property | Type | Meaning |
| --- | --- | --- |
| `label` | `string` | The name displayed to users. |
| `icon` | `string` | The icon set name of the provider's monochrome mark. |

The interface contains only strings. It has no framework, browser, network, or icon-component dependency, so it can be shared by server-safe and client-side code.

### AI_PROVIDERS

`AI_PROVIDERS` is a read-only record keyed by the provider key emitted by billing or another host system. The current entries are:

| Provider key | Label | Icon name |
| --- | --- | --- |
| `ANTHROPIC` | `Anthropic` | `anthropic-logo-grey` |
| `OPENAI` | `OpenAI` | `openai-logo-grey` |
| `GOOGLE_GEMINI` | `Google Gemini` | `gemini-logo-grey` |

The record is typed as `Readonly<Record<string, AiProvider>>`. Consumers should treat it as configuration data and should not mutate it at runtime.

### aiProvider

`aiProvider` resolves one provider key into an `AiProvider` object:

```typescript
function aiProvider(
  key: string,
  stated?: { label?: string | null; icon?: string | null } | null,
): AiProvider
```

The optional `stated` object represents metadata supplied by a host or server record. Its `label` and `icon` fields are independently optional, so a host can override one field while allowing the other to come from the catalog or fallback logic.

## Resolution Rules

Resolution is performed independently for `label` and `icon`. For each field, the first usable value wins:

1. Use the corresponding non-empty value stated by the host.
2. Otherwise use the matching entry in `AI_PROVIDERS`.
3. Otherwise derive a value from the provider key.

For a known provider, host-provided values therefore take precedence over the local catalog. For an unknown provider, the resolver can still produce displayable metadata without requiring a catalog update.

```mermaid
flowchart TD
    Start["Receive provider key and optional stated metadata"] --> Label["Resolve label"]
    Start --> Icon["Resolve icon"]
    Label --> LabelStated{{"Stated label available?"}}
    LabelStated -->|"Yes"| LabelResult["Use stated label"]
    LabelStated -->|"No"| LabelKnown{{"Known catalog entry?"}}
    LabelKnown -->|"Yes"| LabelCatalog["Use catalog label"]
    LabelKnown -->|"No"| LabelFallback["Title-case key words"]
    Icon --> IconStated{{"Stated icon available?"}}
    IconStated -->|"Yes"| IconResult["Use stated icon"]
    IconStated -->|"No"| IconKnown{{"Known catalog entry?"}}
    IconKnown -->|"Yes"| IconCatalog["Use catalog icon"]
    IconKnown -->|"No"| IconFallback["Use key-based logo name"]
    LabelResult --> Result["Return AiProvider"]
    LabelCatalog --> Result
    LabelFallback --> Result
    IconResult --> Result
    IconCatalog --> Result
    IconFallback --> Result
```

### Key Normalization

Unknown keys are normalized by the private `words` helper:

1. Convert the key to lowercase.
2. Split it on one or more non-alphanumeric characters.
3. Remove empty segments.

The resulting words are used differently for each field:

- The label capitalizes the first character of each word and joins the words with spaces.
- The icon name joins the lowercase words with hyphens and appends `-logo-grey`.

For example, an unknown key such as `COHERE_COMMAND` produces the fallback label `Cohere Command` and the fallback icon name `cohere-command-logo-grey`.

If the key does not yield usable words, the original key is retained as the label and the icon fallback is based on the empty normalized word list. Normal provider keys are expected to contain alphanumeric content.

## Data Flow

```mermaid
sequenceDiagram
    participant Surface as "Display Surface"
    participant Resolver as "aiProvider"
    participant Catalog as "AI_PROVIDERS"
    participant Icons as "Icon Set"
    Surface->>Resolver: "Provide key and optional stated metadata"
    Resolver->>Catalog: "Check known provider entry"
    Catalog-->>Resolver: "Return catalog metadata or no entry"
    Resolver-->>Surface: "Return label and icon name"
    Surface->>Icons: "Resolve icon by returned name"
    Icons-->>Surface: "Render provider mark"
```

The module performs no network request, persistence operation, or icon lookup itself. A consuming surface is responsible for passing the returned `icon` value to the icon system and deciding how to handle an icon that is not present.

## Component Interaction

```mermaid
classDiagram
    class AiProvider {
        +string label
        +string icon
    }
    class AI_PROVIDERS {
        <<readonly record>>
        +string providerKey
        +AiProvider providerMetadata
    }
    class aiProvider {
        <<function>>
        +resolve(key, stated) AiProvider
    }
    class IconSet {
        <<external renderer>>
        +findIcon(name)
    }
    aiProvider ..> AI_PROVIDERS : "reads known metadata"
    aiProvider ..> AiProvider : "returns"
    IconSet ..> AiProvider : "uses icon name"
```

`AiProvider` is the data contract, `AI_PROVIDERS` is the known-provider source, and `aiProvider` is the policy that combines known and stated metadata. The icon set is a downstream renderer rather than a dependency imported by the module.

## Usage Patterns

### Resolve a Known Provider

```typescript
const provider = aiProvider('OPENAI');

// provider.label === 'OpenAI'
// provider.icon === 'openai-logo-grey'
```

### Apply Host-Supplied Overrides

```typescript
const provider = aiProvider('OPENAI', {
  label: 'OpenAI Enterprise',
  icon: 'openai-enterprise-logo-grey',
});

// Host values win over the catalog entry.
```

Partial overrides are supported:

```typescript
const provider = aiProvider('ANTHROPIC', {
  label: 'Anthropic Hosted',
});

// provider.label comes from stated metadata.
// provider.icon remains 'anthropic-logo-grey'.
```

### Resolve an Unknown Provider

```typescript
const provider = aiProvider('COHERE_COMMAND');

// provider.label === 'Cohere Command'
// provider.icon === 'cohere-command-logo-grey'
```

This fallback allows a newly introduced provider to remain readable immediately. If the icon set later adds the matching icon name, the same resolver output can render it without a catalog change.

## Process Flow

```mermaid
flowchart TD
    Input["Provider record arrives"] --> Read["Read provider key"]
    Read --> Resolve["Call aiProvider"]
    Resolve --> Metadata["Resolve label and icon independently"]
    Metadata --> RenderLabel["Display provider label"]
    Metadata --> FindIcon["Pass icon name to icon lookup"]
    FindIcon --> IconAvailable{{"Matching icon available?"}}
    IconAvailable -->|"Yes"| RenderIcon["Display provider mark"]
    IconAvailable -->|"No"| IconFallback["Apply consuming surface fallback"]
```

The final icon-availability behavior belongs to the consuming surface because Utils Ai Providers only defines the icon name. This separation prevents provider metadata from becoming coupled to a particular rendering implementation.

## Integration Boundaries

Utils Ai Providers sits in the frontend core utility and type layer. Based on the supplied module tree, it is a sibling utility of other shared frontend-core utilities and a consumer of the shared icon-set convention rather than a child module with its own submodules.

The module does not define:

- AI model pricing or token-rate calculations.
- Provider API clients or authentication.
- Model selection state or UI components.
- Icon component implementations.
- Server endpoints or persistence schemas.

Those concerns should remain in the relevant feature, data, or rendering modules. This module should be used when a surface needs the canonical provider label and icon-name mapping.

## Design Invariants

- Provider metadata is represented by strings only.
- Known provider keys use the catalog values unless a host explicitly supplies a value.
- Label and icon overrides are resolved independently.
- Unknown providers remain renderable through deterministic key-based fallbacks.
- Icon components are not imported into the provider utility.
- The catalog is read-only from a consumer's perspective.
- Adding a provider icon to the icon set can make an unknown provider renderable without changing this module, provided the derived icon name matches the icon-set convention.

## Maintenance Guidance

When adding a provider to the canonical product catalog:

1. Add its billing or host key to `AI_PROVIDERS`.
2. Use the product-approved display label.
3. Use the exact monochrome icon-set name.
4. Keep the entry server-safe by storing only strings.
5. Confirm that consumers using `aiProvider` do not require a provider-specific branch.

When changing a provider key, check both the upstream value that supplies the key and the icon-set naming convention. A key change can affect both catalog lookup and fallback output.

When changing precedence rules, preserve the independent resolution of `label` and `icon`. A host may provide only one of these values, and replacing both fields together would discard valid metadata.

## Testing Considerations

Tests for this module should cover the resolution matrix rather than UI rendering:

- Known key with no stated metadata.
- Known key with a stated label.
- Known key with a stated icon.
- Known key with both stated fields.
- Unknown key with multiple underscore-separated words.
- Unknown key with punctuation separators.
- Null stated metadata.
- Empty or null individual stated fields.
- A key with no alphanumeric words, if such input is accepted by upstream systems.

Icon existence and visual rendering should be tested by the icon-rendering surface. Utils Ai Providers returns the name that surface should look up; it does not verify or render the icon itself.

## Summary

Utils Ai Providers is the canonical, lightweight provider-metadata boundary for frontend-core consumers. `AI_PROVIDERS` supplies product-approved names and icon names for known providers, while `aiProvider` combines host overrides, catalog values, and deterministic fallbacks. The result is a stable `AiProvider` contract that can be used by server-safe code and rendered by independent frontend surfaces without importing provider-specific icons.
