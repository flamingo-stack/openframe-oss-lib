# Types Vendor Links

The Types Vendor Links module defines the shared TypeScript contracts for vendor link management in OpenFrame Frontend Core. It models normalized vendor links, write inputs, grouped lookup results, presentation metadata, migration-aware vendor records, and the fallback values used when older vendor link columns are still present.

The module is a type-only boundary. It does not fetch, validate, persist, sort, render, or migrate links by itself. Consumers use these contracts across vendor data access, API response mapping, UI link lists, and migration code.

Source: [`openframe-frontend-core/src/types/vendor-links.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/vendor-links.ts)

## Module Scope

The module supports two related concerns:

1. **Normalized link data** — `VendorLink`, `VendorLinkInput`, and `VendorLinksGrouped` describe the newer link collection model.
2. **Compatibility and presentation** — `VendorWithLinks`, `VendorLinkFallback`, and `LinkDisplayConfig` let applications render links while legacy database columns and UI-specific display rules remain in use.

The module is part of the `frontend-core` artifact, which is published as `@flamingo-stack/openframe-frontend-core`. Its contracts are intended to be consumed by frontend features that display or edit vendor profiles, repositories, documentation, pricing, support, and other vendor destinations.

## Architecture Overview

```mermaid
flowchart LR
    VendorRecord["VendorWithLinks"] --> LegacyFields["Legacy Link Columns"]
    VendorRecord --> NormalizedLinks["Normalized VendorLink Collection"]
    NormalizedLinks --> GroupedLinks["VendorLinksGrouped"]
    LegacyFields --> Fallback["VendorLinkFallback"]
    NormalizedLinks --> Fallback
    Fallback --> LinkResolver["Consumer Link Resolution"]
    GroupedLinks --> LinkResolver
    LinkResolver --> DisplayConfig["LinkDisplayConfig"]
    DisplayConfig --> VendorUi["Vendor Link UI"]
```

`VendorWithLinks` is the migration-facing aggregate. It can contain the legacy `website`, `repository`, and `other_link` fields as well as a `vendor_links` collection. Consumers can normalize either source into `VendorLinkFallback`, then combine the result with `LinkDisplayConfig` to render a consistent interface.

## Type Inventory

| Type | Kind | Purpose |
| --- | --- | --- |
| `VendorLinkType` | String-literal union | Restricts link categories to supported destinations. |
| `VendorLink` | Interface | Represents a persisted normalized link. |
| `VendorLinkInput` | Interface | Represents link data accepted for creation or updates. |
| `VendorLinksGrouped` | Partial record | Represents links grouped by link category. |
| `LinkDisplayConfig` | Interface | Associates a link category with its icon, label, color, and ordering priority. |
| `VendorWithLinks` | Interface | Represents vendor data during coexistence of legacy and normalized link systems. |
| `VendorLinkFallback` | Interface | Represents a resolved link while retaining whether it came from the new or legacy source. |

## Supported Link Categories

`VendorLinkType` is a closed union of the following values:

| Value | Intended Destination |
| --- | --- |
| `website` | Vendor home page or primary product site. |
| `github_repo` | Source-code repository. |
| `docs` | Documentation portal. |
| `twitter` | Twitter or X profile. |
| `linkedin` | LinkedIn profile or company page. |
| `youtube` | YouTube channel or video destination. |
| `discord` | Discord community. |
| `slack` | Slack community or workspace destination. |
| `support` | Vendor support portal. |
| `blog` | Vendor blog or news page. |
| `demo` | Product demo or trial destination. |
| `pricing` | Pricing page. |

Because this is a literal union, adding a new category is a public contract change. Code that switches over `VendorLinkType` may need a corresponding display configuration, migration mapping, and test update.

## Persisted Normalized Links

### VendorLink

`VendorLink` models a database-backed normalized link:

| Property | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Link record identifier. |
| `vendor_id` | `number` | Numeric vendor identifier. |
| `link_type` | `VendorLinkType` | Category of destination. |
| `link_url` | `string` | Destination URL. |
| `link_title` | `string \| null \| undefined` | Optional custom title. |
| `is_primary` | `boolean` | Whether the link is primary within its category or consumer context. |
| `display_order` | `number` | Explicit ordering value. |
| `created_at` | `string` | Creation timestamp representation. |
| `updated_at` | `string` | Last-update timestamp representation. |

The interface describes shape, not runtime validation. It does not guarantee that `link_url` is a valid absolute URL, that timestamps use a particular format, or that only one link is primary for a category. Those constraints must be enforced by the API, persistence layer, or consuming application.

### VendorLinkInput

`VendorLinkInput` is the write model for creating or updating a normalized link. It contains the vendor identity, category, and URL, while `link_title`, `is_primary`, and `display_order` can be supplied as optional write settings.

The input intentionally omits server-managed fields such as `id`, `created_at`, and `updated_at`. A consumer should use `VendorLinkInput` for request payload construction rather than passing a complete `VendorLink` object as a write payload.

```typescript
const linkInput: VendorLinkInput = {
  vendor_id: 42,
  link_type: 'docs',
  link_url: 'https://vendor.example/docs',
  link_title: 'Product Documentation',
  is_primary: true,
  display_order: 20,
};
```

## Grouped Link Lookups

`VendorLinksGrouped` is defined as a partial record from `VendorLinkType` to arrays of `VendorLink` values. It supports lookup structures in which only categories with available links are present.

```typescript
const grouped: VendorLinksGrouped = {
  website: [websiteLink],
  docs: [documentationLink],
};
```

The type has two important consequences:

- A category may be absent, so consumers must handle `undefined` before iterating.
- A category may contain multiple links, so consumers should not assume that the first entry is automatically primary. They can use `is_primary` and `display_order` according to product rules.

## Presentation Configuration

`LinkDisplayConfig` separates presentation decisions from link records. It contains:

- `icon`: a React `ComponentType` accepting an optional `className`.
- `label`: human-readable link text.
- `color`: a presentation color value.
- `priority`: a numeric default ordering value.

This separation allows the same normalized link data to be rendered by different surfaces without adding UI metadata to persisted records. The `icon` field creates a direct dependency on React component types, but the module still contains no rendering logic.

```typescript
const documentationDisplay: LinkDisplayConfig = {
  icon: DocumentationIcon,
  label: 'Documentation',
  color: 'blue',
  priority: 30,
};
```

`priority` is described as a default ordering value. It is not the same as `VendorLink.display_order`: the former is category-level presentation metadata, while the latter orders records within the normalized link data.

## Migration-Aware Vendor Records

### VendorWithLinks

`VendorWithLinks` combines core vendor attributes with both link representations. It includes profile and catalog data such as `title`, `slug`, `description`, verification state, pricing information, GitHub metrics, category association, audit fields, and recommendation state.

The link-related fields are:

| Field | Type | Role |
| --- | --- | --- |
| `website` | `string \| null` | Legacy website column. |
| `repository` | `string \| null` | Legacy repository column. |
| `other_link` | `string \| null` | Legacy catch-all link column. |
| `vendor_links` | `VendorLink[] \| undefined` | New normalized link collection. |

Most vendor properties are optional because this type represents data crossing different API, database, and UI boundaries. Consumers should not infer that an omitted optional property means the same thing as an explicit `null`; the distinction may be meaningful when mapping partial responses or editing records.

The coexistence model enables an incremental migration:

```mermaid
flowchart TD
    Source["Vendor Data Source"] --> Record["VendorWithLinks"]
    Record --> HasNormalized{{"Normalized Links Available?"}}
    HasNormalized -->|"Yes"| NewLinks["Use vendor_links"]
    HasNormalized -->|"No"| Legacy["Read Legacy Link Columns"]
    NewLinks --> Resolved["VendorLinkFallback Values"]
    Legacy --> Resolved
    Resolved --> Render["Render Vendor Destinations"]
```

`VendorWithLinks` does not specify precedence between `vendor_links` and legacy columns. That policy belongs to the resolver or migration layer. A typical consumer should choose normalized links when available, use legacy columns only for missing coverage, and preserve the origin in `VendorLinkFallback`.

## Fallback Resolution Model

`VendorLinkFallback` is a small normalized representation for rendering or downstream processing:

| Property | Type | Meaning |
| --- | --- | --- |
| `url` | `string` | Resolved destination. |
| `title` | `string \| undefined` | Optional display title. |
| `type` | `VendorLinkType` | Category assigned by the resolver. |
| `source` | `'new' \| 'legacy'` | Origin of the resolved value. |

The `source` field is important during migration. It allows telemetry, debugging, tests, or administrative interfaces to distinguish a link supplied by `vendor_links` from one recovered from `website`, `repository`, or `other_link`.

A conceptual resolution sequence is:

```mermaid
sequenceDiagram
    participant Consumer as "Vendor Consumer"
    participant Resolver as "Link Resolver"
    participant Vendor as "VendorWithLinks"
    participant Config as "Display Configuration"
    Consumer->>Resolver: "Request links for vendor"
    Resolver->>Vendor: "Inspect vendor_links and legacy fields"
    alt "Normalized link exists"
        Vendor-->>Resolver: "VendorLink records"
        Resolver-->>Consumer: "VendorLinkFallback source new"
    else "Only legacy value exists"
        Vendor-->>Resolver: "Legacy URL column"
        Resolver-->>Consumer: "VendorLinkFallback source legacy"
    end
    Consumer->>Config: "Resolve icon, label, color, priority"
    Config-->>Consumer: "LinkDisplayConfig"
```

The type does not encode how legacy columns map to categories. For example, `website` and `repository` have natural mappings, while `other_link` requires an application-specific category or title policy.

## Component Relationships

```mermaid
classDiagram
    class VendorWithLinks {
        +number id
        +string title
        +string slug
        +VendorLink[] vendor_links
        +string website
        +string repository
        +string other_link
    }
    class VendorLink {
        +string id
        +number vendor_id
        +VendorLinkType link_type
        +string link_url
        +boolean is_primary
        +number display_order
    }
    class VendorLinkInput {
        +number vendor_id
        +VendorLinkType link_type
        +string link_url
        +boolean is_primary
        +number display_order
    }
    class VendorLinkFallback {
        +string url
        +string title
        +VendorLinkType type
        +Source source
    }
    class LinkDisplayConfig {
        +ComponentType icon
        +string label
        +string color
        +number priority
    }
    VendorWithLinks "1" o-- "0..*" VendorLink : contains
    VendorLinkInput ..> VendorLink : writes
    VendorLink ..> VendorLinkFallback : resolves to
    VendorLinkFallback ..> LinkDisplayConfig : presented with
```

The relationship is intentionally directional in practice:

1. `VendorLinkInput` describes a write request.
2. Persistence or an API returns `VendorLink`.
3. A consumer may resolve `VendorLink` or legacy fields into `VendorLinkFallback`.
4. UI code combines the fallback value with `LinkDisplayConfig`.

## Typical Processing Flow

```mermaid
flowchart TD
    Start["Receive VendorWithLinks"] --> Inspect["Inspect normalized and legacy sources"]
    Inspect --> Normalize["Create resolved link values"]
    Normalize --> MarkSource["Mark source as new or legacy"]
    MarkSource --> Group["Group or order links"]
    Group --> Configure["Apply display configuration"]
    Configure --> Present["Present link destination"]
    Present --> EndState["Completed"]
```

### Ordering Considerations

There are two independent ordering mechanisms:

1. `display_order` on `VendorLink` orders persisted links.
2. `priority` on `LinkDisplayConfig` provides a default ordering for link categories.

A consumer that displays multiple categories should define how these values interact. The module does not prescribe whether category priority is applied before record order, whether primary links are promoted, or whether empty categories are omitted.

### Primary Link Considerations

`is_primary` is available on normalized records and optional write inputs. It is not present on legacy columns. A migration-aware consumer should avoid treating every legacy value as a primary link unless that is an explicit product rule.

## Integration Boundaries

The module is most useful at the boundaries between the following areas of `frontend-core`:

- **Vendor data models** — `VendorWithLinks` extends the vendor profile shape with link information.
- **Vendor presentation** — `LinkDisplayConfig` supplies UI metadata without changing persisted records.
- **API and persistence adapters** — `VendorLinkInput` and `VendorLink` distinguish write payloads from returned records.
- **Migration code** — `VendorLinkFallback` preserves the origin of values while legacy columns remain supported.
- **Vendor profile and catalog surfaces** — resolved links can be rendered consistently across detail, comparison, and listing experiences.

These are type relationships, not runtime imports from the sibling module names in the module tree. Consumers should import the contracts from the published frontend core package or the project’s configured source alias.

## Usage Guidelines

- Use `VendorLink` for records that include persistence metadata.
- Use `VendorLinkInput` for create and update payloads.
- Use `VendorLinksGrouped` when category-based lookup is more useful than a flat list.
- Use `VendorLinkFallback` when the caller needs a uniform link shape across old and new sources.
- Keep `LinkDisplayConfig` outside persistence models; it contains React and presentation concerns.
- Treat `vendor_links` as optional when reading `VendorWithLinks`.
- Handle nullable values explicitly rather than converting all missing and null values into the same state.
- Preserve `source` during the migration period so legacy usage can be measured and removed safely.
- Add a display configuration when adding a new `VendorLinkType` value.
- Validate URLs, timestamps, category uniqueness, and primary-link rules at the appropriate runtime boundary; TypeScript interfaces do not enforce them.

## Example End-To-End Shape

```typescript
function toFallback(link: VendorLink): VendorLinkFallback {
  return {
    url: link.link_url,
    title: link.link_title ?? undefined,
    type: link.link_type,
    source: 'new',
  };
}

function toLegacyFallback(
  url: string,
  type: VendorLinkType,
  title?: string,
): VendorLinkFallback {
  return {
    url,
    title,
    type,
    source: 'legacy',
  };
}
```

The example illustrates the intended normalization boundary. It does not validate URLs or select between competing records; those responsibilities remain with the caller.

## Compatibility And Change Impact

The following changes are potentially cross-cutting:

- Adding or removing a `VendorLinkType` value affects API mappings, display configurations, filters, and exhaustive switches.
- Changing `VendorLink` persistence fields affects data adapters and response consumers.
- Changing `VendorLinkInput` affects create and update requests.
- Removing a legacy field from `VendorWithLinks` ends part of the migration compatibility contract.
- Changing `LinkDisplayConfig.icon` affects every consumer that supplies or renders icons.
- Removing `VendorLinkFallback.source` removes migration provenance from downstream code.

The module publishes frontend-facing contracts through `@flamingo-stack/openframe-frontend-core` version `0.0.108` in the repository ecosystem facts. Because these are public types, changes should be reviewed for downstream compatibility before release.

## Summary

Types Vendor Links provides a stable vocabulary for vendor destinations across persistence, API payloads, migration, and presentation layers. The normalized model supports multiple typed links per vendor, while the compatibility model lets applications continue reading legacy columns. The key design boundary is deliberate: data types describe shape and provenance, whereas runtime validation, source precedence, URL policy, ordering behavior, and rendering remain responsibilities of consuming modules.
