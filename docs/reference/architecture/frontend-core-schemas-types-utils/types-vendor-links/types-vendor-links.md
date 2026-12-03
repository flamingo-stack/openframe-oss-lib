# Types Vendor Links

The Types Vendor Links module defines the shared TypeScript contracts for vendor links in OpenFrame's frontend core. It normalizes vendor destinations such as websites, documentation, repositories, social profiles, support portals, demos, and pricing pages while preserving compatibility with the legacy link columns on vendor records.

The module is type-only: it declares data shapes and display metadata, but it does not fetch, validate, persist, group, sort, or render links by itself. The source definition is [`vendor-links.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/vendor-links.ts).

## Purpose and Scope

Types Vendor Links provides a stable boundary between vendor data services and frontend consumers. Its contracts support four related concerns:

- Representing persisted normalized links with `VendorLink`.
- Representing create and update payloads with `VendorLinkInput`.
- Describing supported link categories with `VendorLinkType`.
- Supplying UI metadata and migration-aware vendor records with `LinkDisplayConfig`, `VendorWithLinks`, and `VendorLinkFallback`.

The module belongs to the frontend core schemas and types area. It can be consumed by vendor cards, profile pages, stack-building experiences, filters, link menus, and API adapters without requiring those consumers to duplicate the vendor-link model.

## Architecture Overview

The module is a contract layer between persisted vendor data, compatibility adapters, and presentation code. The normalized link collection is the preferred representation, while the legacy fields remain available during migration.

```mermaid
flowchart LR
    PersistedData["Vendor Data"] --> VendorRecord["VendorWithLinks"]
    VendorRecord --> NormalizedLinks["vendor_links: VendorLink[]"]
    VendorRecord --> LegacyLinks["Legacy Link Columns"]
    NormalizedLinks --> Presentation["Link Presentation"]
    LegacyLinks --> Fallback["VendorLinkFallback"]
    Fallback --> Presentation
    DisplayConfig["LinkDisplayConfig"] --> Presentation
    Input["VendorLinkInput"] --> WritePath["Create or Update Adapter"]
    WritePath --> NormalizedLinks
```

### Contract Relationships

```mermaid
classDiagram
    class VendorLink {
        +string id
        +number vendor_id
        +VendorLinkType link_type
        +string link_url
        +string link_title
        +boolean is_primary
        +number display_order
        +string created_at
        +string updated_at
    }
    class VendorLinkInput {
        +number vendor_id
        +VendorLinkType link_type
        +string link_url
        +string link_title
        +boolean is_primary
        +number display_order
    }
    class VendorWithLinks {
        +number id
        +string title
        +string slug
        +VendorLink[] vendor_links
        +string website
        +string repository
        +string other_link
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
    VendorLinkInput ..> VendorLink : creates or updates
    VendorWithLinks o-- VendorLink : contains
    VendorLinkFallback ..> VendorLink : normalized result
    LinkDisplayConfig ..> VendorLinkType : presents
```

## Supported Link Types

`VendorLinkType` is a string-literal union. It constrains link classification at compile time and provides the vocabulary used by normalized records and fallback values.

| Link type | Intended destination |
| --- | --- |
| `website` | Vendor's primary public website |
| `github_repo` | Source repository or project repository |
| `docs` | Product or project documentation |
| `twitter` | Twitter or X profile |
| `linkedin` | LinkedIn profile or company page |
| `youtube` | YouTube channel or video destination |
| `discord` | Discord community or invitation |
| `slack` | Slack community or invitation |
| `support` | Support portal or help destination |
| `blog` | Vendor blog or editorial content |
| `demo` | Product demonstration or trial destination |
| `pricing` | Pricing or plans page |

The union is deliberately closed. Adding another category is a public contract change and may require updates to persistence, display configuration, filtering, fallback conversion, and downstream consumers.

## Core Contracts

### Vendor Link

`VendorLink` represents a persisted normalized link.

| Property | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Link record identifier |
| `vendor_id` | `number` | Numeric vendor identifier |
| `link_type` | `VendorLinkType` | Classification of the destination |
| `link_url` | `string` | Destination URL |
| `link_title` | `string \| null \| undefined` | Optional user-facing title |
| `is_primary` | `boolean` | Whether the link is the primary link for its category or use case |
| `display_order` | `number` | Ordering value for presentation |
| `created_at` | `string` | Creation timestamp as supplied by the API or persistence layer |
| `updated_at` | `string` | Last-update timestamp as supplied by the API or persistence layer |

The type does not prescribe timestamp formatting, URL validation, uniqueness rules, or how multiple primary links are handled. Those policies belong to the service or persistence layer that produces the record.

### Vendor Link Input

`VendorLinkInput` is the write-side shape for creating or updating a normalized link. It requires the vendor, category, and URL, while allowing the title, primary flag, and display order to be omitted.

```typescript
const input: VendorLinkInput = {
  vendor_id: 42,
  link_type: 'docs',
  link_url: 'https://vendor.example/docs',
  link_title: 'Documentation',
  is_primary: true,
  display_order: 2,
};
```

Because `VendorLinkInput` has no record identifier or timestamps, update operations must receive identity through the surrounding API method, route, request object, or repository contract.

### Vendor Links Grouped

`VendorLinksGrouped` is a partial record keyed by `VendorLinkType`, with each populated key containing an array of `VendorLink` records. It models a view optimized for category-based rendering or lookup.

```typescript
const grouped: VendorLinksGrouped = {
  website: [websiteLink],
  docs: [documentationLink],
  github_repo: [repositoryLink],
};
```

The type permits missing categories and multiple records per category. It does not establish ordering; consumers should use `display_order` or an explicit ordering policy when rendering.

### Link Display Configuration

`LinkDisplayConfig` describes how a link category is presented in the UI:

- `icon` is a React `ComponentType` accepting an optional `className`.
- `label` is the human-readable category label.
- `color` carries the presentation color value.
- `priority` supplies the default ordering value.

This separates display policy from data records. A `VendorLink` says what a destination is; `LinkDisplayConfig` says how the application should represent that category visually.

### Vendor With Links

`VendorWithLinks` combines the vendor profile model with both link representations:

- Core vendor identity and descriptive fields include `id`, `title`, `slug`, `description`, and `about`.
- Vendor status and commercial metadata include verification, open-source status, rating, pricing, and recommendation fields.
- GitHub metadata includes stars, forks, license, and last-commit information.
- The legacy fields are `website`, `repository`, and `other_link`.
- The normalized representation is the optional `vendor_links` array.

Most profile and metadata properties are optional because the type is intended to accommodate partial API responses and existing records. The required identity fields are `id`, `title`, and `slug`.

## Compatibility and Fallback Flow

The type explicitly supports a transition period in which an API response may contain both legacy columns and normalized records. A compatibility adapter can prefer normalized records and convert legacy values into `VendorLinkFallback` values when normalized records are unavailable.

```mermaid
flowchart TD
    Start["Receive VendorWithLinks"] --> HasNew{{"Normalized links available?"}}
    HasNew -->|"Yes"| UseNew["Use VendorLink records"]
    HasNew -->|"No"| ReadLegacy["Read website, repository, and other_link"]
    ReadLegacy --> Convert["Create VendorLinkFallback values"]
    UseNew --> Order["Apply display order and display configuration"]
    Convert --> Order
    Order --> Render["Render vendor destinations"]
```

`VendorLinkFallback.source` records whether a value came from the normalized (`new`) or legacy representation. This provenance is useful for migration diagnostics, analytics, and gradual removal of compatibility code.

The module does not define the fallback conversion algorithm. A consumer should make the precedence rule explicit, avoid emitting empty URLs, preserve the correct category for each legacy field, and prevent duplicate presentation when both representations contain the same destination.

## Data and Presentation Flow

A typical read path uses the contracts in the following order:

1. A data client receives a vendor response shaped as `VendorWithLinks`.
2. The consumer checks `vendor_links` for normalized records.
3. If required, legacy columns are mapped to `VendorLinkFallback` values.
4. Links are grouped by `link_type` or sorted by `display_order`.
5. A display registry supplies `LinkDisplayConfig` for each visible category.
6. The UI renders the destination, label, icon, and ordering.

```mermaid
sequenceDiagram
    participant Client as Data Client
    participant Adapter as Vendor Adapter
    participant Registry as Display Registry
    participant View as Vendor View
    Client->>Adapter: Receive VendorWithLinks
    Adapter->>Adapter: Prefer normalized vendor_links
    Adapter->>Adapter: Convert legacy fields when needed
    Adapter->>Registry: Resolve LinkDisplayConfig
    Registry-->>Adapter: Return icon, label, color, priority
    Adapter->>View: Provide display-ready link data
    View->>View: Sort and render destinations
```

## Write and Update Flow

The write side begins with `VendorLinkInput`. The type deliberately excludes server-managed fields, so the write path can assign identifiers and timestamps independently.

```mermaid
flowchart LR
    Form["Link Form"] --> Input["VendorLinkInput"]
    Input --> Validation["Application and API Validation"]
    Validation --> Persistence["Normalized Link Persistence"]
    Persistence --> Record["VendorLink"]
    Record --> Vendor["VendorWithLinks"]
```

Recommended responsibilities outside this module include:

- Validate that `link_url` is acceptable for the application and link category.
- Confirm that `vendor_id` refers to an accessible vendor.
- Enforce primary-link and display-order rules.
- Normalize or reject duplicate URLs according to product policy.
- Supply `id`, `created_at`, and `updated_at` in returned records.

## Integration Guidance

### Reading Links

Treat `vendor_links` as optional. A consumer should handle an absent or empty collection and should not assume that every supported `VendorLinkType` is present.

```typescript
function getLinks(vendor: VendorWithLinks): VendorLink[] {
  return vendor.vendor_links ?? [];
}
```

For category-specific views, use the link type as the lookup key rather than inferring a category from the URL. URL-based inference is fragile and cannot reliably distinguish documentation, support, blog, or product destinations.

### Writing Links

Construct write payloads with `VendorLinkInput`. Do not add database-generated fields merely to satisfy the read model. Keep write validation close to the API or service boundary so the shared type remains reusable by forms, clients, and tests.

### Rendering Links

Use `LinkDisplayConfig` to centralize labels, icons, colors, and default priorities. Avoid embedding category-specific presentation rules in each vendor card or page. When sorting, define how `display_order` and configuration `priority` interact, especially when both are present.

### Handling Legacy Fields

During migration:

- Prefer normalized records when they are present and authoritative.
- Use legacy fields only when the normalized representation does not provide the required destination.
- Preserve provenance with `VendorLinkFallback.source`.
- Keep conversion code in an adapter rather than in presentation components.
- Remove compatibility behavior only after all response producers and consumers support normalized links.

## Boundaries and Non-Goals

Types Vendor Links does not provide:

- HTTP endpoints or API clients.
- Database schemas, migrations, or repository implementations.
- URL safety, reachability, or domain validation.
- React components or icon implementations.
- Automatic conversion between legacy and normalized links.
- Default display configuration values.
- Runtime type guards or serialization logic.

These boundaries keep the module portable and make its contracts usable across data, feature, and presentation layers.

## Extension and Maintenance Considerations

When changing this module:

1. Search consumers of `VendorLink`, `VendorLinkInput`, `VendorWithLinks`, and `VendorLinkFallback` before changing property names or optionality.
2. Treat additions to `VendorLinkType` as cross-layer changes because persistence, API validation, grouping, display registries, and tests may rely on exhaustive handling.
3. Preserve the distinction between read records and write inputs.
4. Keep legacy fields until the migration contract no longer requires them.
5. Update API and UI tests for normalized, legacy-only, and mixed responses.
6. Verify that display ordering remains deterministic when records have equal or missing ordering values.

The library publishes frontend core artifacts consumed by the OpenFrame OSS Frontend. Consequently, changes to these exported types should be treated as public contract changes and reviewed for downstream compatibility.

## Example End-to-End Shape

The following example shows how a vendor can carry both normalized links and legacy compatibility fields without implying a runtime conversion:

```typescript
const vendor: VendorWithLinks = {
  id: 42,
  title: 'Example Vendor',
  slug: 'example-vendor',
  website: 'https://vendor.example',
  repository: 'https://github.com/example/vendor',
  vendor_links: [
    {
      id: 'link-1',
      vendor_id: 42,
      link_type: 'website',
      link_url: 'https://vendor.example',
      link_title: 'Website',
      is_primary: true,
      display_order: 1,
      created_at: '2025-01-01T00:00:00Z',
      updated_at: '2025-01-01T00:00:00Z',
    },
  ],
};
```

In production code, the example URLs and timestamps would come from validated application data. The type permits the legacy fields and normalized collection to coexist so migration can be incremental.
