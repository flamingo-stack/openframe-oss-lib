# Utils Content Href

The Utils Content Href module is the single URL-composition authority for embeddable content surfaces in the frontend core library. It gives page views and chat-driven surfaces the same routing decision, while preserving the server-provided address for content that the host does not render itself.

The module is pure and server-safe: it does not depend on React or browser APIs. Its central contract returns a non-null `{ href, targetPlatform }` result for every content reference.

## Purpose And Scope

Utils Content Href standardizes four routing responsibilities:

- Canonicalize content-reference type aliases before route matching.
- Route content that an embedding host owns to local pages.
- Preserve authoritative server URLs for content owned elsewhere.
- Provide one same-origin fallback for views that do not receive a runtime composer.

The module is intended to be wired behind the `ChatRuntime.composeContentUrl` seam. Page views can pass a slug, while chat rows can pass a primary-key identifier and the server-provided URL from which a detail slug may be recovered.

## Architecture Overview

```mermaid
flowchart LR
    PageView["Catalog Or Detail View"] --> Resolver["resolveContentHref"]
    ChatSurface["Chat Card Or Source Row"] --> Composer["composeContentUrl Seam"]
    Resolver --> Composer
    Resolver --> Fallback["buildDefaultHref"]
    Composer --> Embedder["makeEmbedderComposeContentUrl"]
    Embedder --> Canonicalizer["canonicalContentRefType"]
    Embedder --> RouteTable["Embedder Content Routes"]
    Embedder --> Helpers["Path And Anchor Helpers"]
    Embedder --> Result["Composed Content URL"]
    Fallback --> Result
```

`resolveContentHref` is the page-view adapter. When a runtime composer exists, it forwards the normalized input shape to that composer. When it does not, it delegates to `buildDefaultHref`. Embedding hosts typically construct their composer once with `makeEmbedderComposeContentUrl` and provide only the routes they actually serve.

## Core Types

### Compose Content Url Input

`ComposeContentUrlInput` is the shared input object accepted by the composition seam.

| Field | Type | Meaning |
| --- | --- | --- |
| `type` | `string` | Canonical document type, such as `product_release`, `blog_post`, or `markdown`. |
| `identifier` | `string` | A page-view slug or a chat row primary-key identifier. |
| `slug` | `string \| null \| undefined` | Optional document tree path or alternate slug when the primary identifier must remain unchanged. |
| `platforms` | `Array<{ name?: string }> \| undefined` | Hydrated platform associations available to a platform-aware composer. |
| `externalUrl` | `string \| null \| undefined` | The authoritative server-provided address for the record. |
| `targetPlatform` | `string \| null \| undefined` | The platform that owns the external address. |

The distinction between `identifier` and `slug` is important for document rows. The identifier remains suitable for deep-linking or override lookups, while `slug` can preserve a nested documentation tree path.

### Composed Content Url

`ComposedContentUrl` contains:

- `href`: the destination to open.
- `targetPlatform`: the owning platform, or `null` when the destination is local to the current host or is otherwise not platform-qualified by this composer.

The composer contract is non-nullable. Callers may read `href` without a null check.

### Embedder Content Routes

`EmbedderContentRoutes` describes the local pages an embedding host exposes. Every field is optional so a host can declare only the content it owns.

| Route | Signature | Routing behavior |
| --- | --- | --- |
| `onboardingGuide` | `(slug: string) => string` | Builds a local onboarding-guide detail route. |
| `release` | `(slug: string) => string` | Builds a local product-release detail route. |
| `knowledgeBase` | `string` | Base route for product documentation. |
| `roadmap` | `string` | List route filtered by item identifier. |
| `delivery` | `string` | Bug-fix and enhancement list filtered by item identifier. |
| `faqs` | `string` | FAQ page receiving a question anchor. |
| `tickets` | `string` | Ticket list receiving an opened-ticket query. |
| `trustCenter` | `string` | Trust-center page route. |

## Main Components

### Make Embedder Compose Content Url

`makeEmbedderComposeContentUrl` is the primary factory for hosts that embed hub content. It accepts a public content origin and a partial route map, then returns a `ComposeContentUrl` function.

The factory separates routes into three groups:

1. **Local overrides**: roadmap items, delivery items, FAQs, tickets, and trust-center records are mapped to host routes when configured.
2. **Detail routes**: onboarding guides and product releases are mapped by slug when configured.
3. **Fallback content**: all remaining records use the server URL, or the configured content origin if no URL exists.

The resulting function always returns a local-style result with `targetPlatform: null`. The embedder is not treated as a hub platform, so the destination's origin determines whether a navigation decision belongs to the host or the hub.

### Build Default Href

`buildDefaultHref` is the shared fallback for single-platform views. It combines a caller-provided base path and slug:

```typescript
buildDefaultHref('/onboarding-guides', 'getting-started')
// { href: '/onboarding-guides/getting-started', targetPlatform: null }
```

This function prevents catalog and detail views from maintaining separate fallback implementations.

### Resolve Content Href

`resolveContentHref` adapts a page-view record to the unified composer. It accepts the content type, slug, base path, optional platform data, and optional server URL.

When `composeContentUrl` is present, it forwards:

- `type` from the view,
- the view slug as `identifier`,
- optional platform associations, and
- `url` as `externalUrl` when supplied.

When the composer is absent, it uses `buildDefaultHref(basePath, slug)`.

## Routing Decision Flow

```mermaid
flowchart TD
    Start["Receive Content Reference"] --> Canonicalize["Canonicalize Content Type"]
    Canonicalize --> Override{"Configured Override?"}
    Override -->|"Yes"| OverrideRoute["Build Host Override Route"]
    Override -->|"No"| Markdown{"Markdown With Knowledge Base?"}
    Markdown -->|"Yes"| DocRoute["Sanitize Tree Path And Build Doc Route"]
    Markdown -->|"No"| Detail{"Configured Detail Route?"}
    Detail -->|"Yes"| Slug["Recover Slug Or Use Identifier"]
    Detail -->|"No"| External["Use External URL Or Content Origin"]
    Slug --> DetailRoute["Build Host Detail Route"]
    OverrideRoute --> Result["Return Href And Null Target Platform"]
    DocRoute --> Result
    DetailRoute --> Result
    External --> Result
```

The override check occurs before markdown and detail routing. This lets special content types use their explicit list, anchor, or ticket-opening behavior without being mistaken for generic detail content.

## Routing Rules

### Canonical Content Types

The factory calls `canonicalContentRefType` before looking up a route. This prevents a rail-vocabulary alias such as `blog_post_existing` from bypassing a host route declared for the canonical content type.

Hosts should declare routes using canonical vocabulary. The composer is responsible for applying canonicalization at the seam, not for making every caller understand every alias.

### Product Documentation

For `markdown` records, the configured knowledge-base route is normalized to one leading slash and no trailing slash. The destination is then formed from `slug` when present, otherwise `identifier`.

The path is passed through `sanitizeDocPath`, preserving a documentation tree path instead of reducing the destination to the last URL segment. This is the main reason markdown content has separate `slug` and `identifier` inputs.

```text
knowledgeBase = /docs
slug = guides/security/overview
href = /docs/guides/security/overview
```

### Onboarding Guides And Product Releases

For `onboarding_guide` and `product_release`, a configured detail route receives a slug. If `externalUrl` is present, `detailSlugOf` first extracts the final path segment. This supports chat rows whose identifier is a primary key but whose server URL contains the canonical detail slug.

The fallback order is:

1. Slug recovered from `externalUrl`.
2. Trimmed explicit `slug`.
3. `identifier`.

If no local detail route is configured, the server URL is used unchanged.

### Roadmap And Delivery Items

Roadmap and delivery routes are list pages filtered by the record identifier. The filter key is supplied by `DEV_SECTION_PARAM_KEYS.search`, and the identifier is URL-encoded before being appended.

Conceptually, a configured route behaves like this:

```text
<route>?<search-key>=<encoded-identifier>
```

The query-key constant remains centralized in the development-sections utility rather than being duplicated in this module.

### FAQs

A configured FAQ route receives a fragment generated by `faqItemAnchor(identifier)`. The anchor helper owns the fragment format, allowing FAQ links to remain consistent with the corresponding rendered question IDs.

### Tickets

A configured ticket route is passed to `buildTicketOpenHref`. Both `hubspot_ticket` and `hubspot_ticket_self` use the same ticket-opening behavior, so the two content types cannot drift apart.

### Trust Center

A configured `trust_center` route always resolves to the configured trust-center page. The record identifier does not alter the destination.

### External Content

For content without a host-owned route, the composer returns `externalUrl` verbatim. If the server supplies no address, it returns `contentOrigin` rather than guessing a path from the content type or identifier.

This rule makes the server authoritative for cross-platform content and avoids links that appear valid but do not correspond to a real hub route.

## Page And Chat Integration

```mermaid
sequenceDiagram
    participant View as Page View
    participant Resolver as resolveContentHref
    participant Runtime as composeContentUrl
    participant Embedder as Embedder Composer
    participant Server as Server Record

    View->>Resolver: type, slug, basePath, optional url
    Resolver->>Runtime: ComposeContentUrlInput
    Runtime->>Embedder: content reference
    Embedder->>Server: Use authoritative external URL when present
    Embedder-->>Runtime: href and targetPlatform
    Runtime-->>Resolver: href and targetPlatform
    Resolver-->>View: renderable content destination
```

Chat surfaces can call the runtime seam directly with a primary-key identifier and external URL. Page views can use `resolveContentHref`, which gives them the same seam while retaining a safe fallback for single-platform deployments.

The shared seam ensures that the same content type lands in the same place regardless of whether the user reached it through a catalog, detail view, entity card, source chip, or search result.

## Data Flow And Invariants

```mermaid
flowchart TD
    Record["Content Record"] --> Inputs["Type, Identifier, Slug, URL"]
    Inputs --> Normalize["Canonicalize Type And Normalize Paths"]
    Normalize --> Select["Select Override, Local Detail, Or External Destination"]
    Select --> Href["Resolved Href"]
    Select --> Platform["Target Platform"]
    Href --> Contract["Non-Nullable Result"]
    Platform --> Contract
```

The important invariants are:

- Every composer invocation returns a `ComposedContentUrl`.
- Host-owned destinations return `targetPlatform: null`.
- The server-provided external URL is not rewritten when the host has no matching page.
- Markdown tree paths are not reduced to a single detail segment.
- Route query values are encoded.
- Content-type aliases are canonicalized before route selection.
- A missing external address falls back to the configured content origin, not a guessed route.

## Configuration Example

A host can configure only the pages it serves:

```typescript
const composeContentUrl = makeEmbedderComposeContentUrl({
  contentOrigin: 'https://content.example.com',
  routes: {
    onboardingGuide: slug => `/onboarding-guides/${slug}`,
    release: slug => `/releases/${slug}`,
    knowledgeBase: '/docs',
    roadmap: '/roadmap',
    delivery: '/delivery',
    faqs: '/faqs',
    tickets: '/tickets',
    trustCenter: '/trust-center',
  },
});
```

A page view can then use the same runtime policy:

```typescript
const destination = resolveContentHref(composeContentUrl, {
  type: 'product_release',
  slug: 'spring-release',
  basePath: '/releases',
  url: 'https://content.example.com/releases/spring-release',
});
```

A host that omits `composeContentUrl` still receives a deterministic same-origin destination through `buildDefaultHref`.

## Dependency Responsibilities

The module delegates narrow concerns to existing utilities:

| Dependency | Responsibility |
| --- | --- |
| `canonicalContentRefType` | Converts content-reference aliases to canonical route vocabulary. |
| `sanitizeDocPath` | Makes a documentation tree path safe for use in a host route. |
| `faqItemAnchor` | Produces the fragment for a specific FAQ item. |
| `buildTicketOpenHref` | Builds the ticket-list address with the requested ticket opened. |
| `DEV_SECTION_PARAM_KEYS` | Supplies the canonical search query-key for filtered development sections. |

These dependencies keep content-href composition focused on routing policy rather than URL-format details.

## Operational Guidance

### Adding A Host-Owned Content Type

1. Add an optional route to `EmbedderContentRoutes` when the route needs host-specific configuration.
2. Add the canonical type to the appropriate override or detail map in the factory.
3. Preserve the external URL fallback for hosts that do not configure the route.
4. Return `targetPlatform: null` for host-owned destinations.
5. Keep identifiers encoded when they become query parameters or fragments.

### Changing A Route Shape

Update the shared helper or route builder rather than duplicating string construction in callers. In particular, preserve the distinction between:

- a primary-key identifier used for filtering and deep-linking, and
- a slug or tree path used to render a local destination.

### Handling Missing Data

Do not infer a hub path from an unknown type. If a record has no host route and no server URL, the intended fallback is `contentOrigin`. This behavior is safer than constructing a path that the hub may not expose.

## Testing Considerations

Tests for this module should cover the routing matrix rather than only individual string helpers:

- canonical aliases resolve to routes declared for the canonical type;
- configured and unconfigured overrides behave differently as intended;
- roadmap and delivery identifiers are URL-encoded;
- FAQ identifiers are converted through the shared anchor helper;
- both ticket content types use the ticket-opening helper;
- markdown paths preserve nested tree segments and sanitize unsafe input;
- detail slugs are recovered from absolute and relative external URLs;
- malformed or list-level external URLs do not produce a false detail slug;
- external URLs are preserved verbatim for non-hosted records;
- missing external URLs fall back to `contentOrigin`;
- the runtime composer and no-composer fallback both return the same result shape;
- every result has a non-null `href` and an explicit `targetPlatform` value.

## Module Boundary

Utils Content Href does not fetch records, render links, perform navigation, or decide how a browser opens a destination. It only composes the destination and reports the platform metadata needed by its caller.

The server remains responsible for answering a record's canonical address. The embedding host remains responsible for declaring which content it can render locally. Utils Content Href coordinates those two authorities through one deterministic, reusable contract.
