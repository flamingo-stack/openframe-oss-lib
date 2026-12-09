# Utils Og Placeholder

The Utils Og Placeholder module provides the shared URL builder for branded Open Graph placeholder images. It is a small, pure TypeScript utility in the frontend core library. Entity-card and onboarding-detail consumers provide their configured runtime endpoints and a title, while the module resolves the route base, preserves existing query parameters, and adds the title and optional image dimensions.

The module deliberately keeps URL construction in one place. Consumers do not concatenate route paths or query strings themselves, which prevents a surface from rendering an empty image slot when its host has not supplied a per-surface callback.

Source: [Utils Og Placeholder source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/og-placeholder.ts)

## Purpose And Scope

Utils Og Placeholder is responsible for:

- Resolving the placeholder route from the host's configured endpoints.
- Falling back from an explicit route to a sibling image-proxy route.
- Falling back again to the same-origin `/api/og-placeholder` path.
- Encoding the title and optional site name as query parameters.
- Applying square-image defaults for compact inline slots.
- Preserving query parameters that already exist on the configured base URL.
- Returning a usable relative URL even when endpoint configuration is absent.

Platform-specific brand colors are not added by this module. The placeholder route resolves branding server-side from the platform. Other server-side Open Graph paths, such as a separate blog image generator, are outside this module's scope.

## Module Position

The module is part of the `openframe-frontend-core` package and is consumed by frontend surfaces that need a default cover image when an entity has no image. It has no network, browser, or framework dependency: it constructs strings synchronously and can run during server-side rendering or in a browser.

```mermaid
flowchart LR
    Host["Host Runtime"] --> Endpoints["Configured Endpoints"]
    Endpoints --> Builder["buildOgPlaceholderUrl"]
    Builder --> Route["OG Placeholder Route"]
    Card["Entity Card or Onboarding Detail"] --> Builder
    Route --> Image["Branded Placeholder Image"]
```

## Exported Components

### Og Placeholder Endpoints

`OgPlaceholderEndpoints` describes the endpoint slice required by the builder:

| Property | Type | Role |
| --- | --- | --- |
| `ogPlaceholderUrl` | `string` optional | Explicit base URL for the placeholder route. Existing query parameters are retained. |
| `imageProxyUrlPrefix` | `string` optional | Sibling image route used to derive the placeholder route when no explicit placeholder URL is configured. |

The endpoint object is optional at the function boundary. Passing `null`, `undefined`, or an object without usable endpoint values ultimately selects the same-origin default path.

### Build Og Placeholder Options

`BuildOgPlaceholderOptions` controls optional query parameters and output dimensions:

| Property | Type | Behavior |
| --- | --- | --- |
| `site` | `string` optional | Adds the site name shown below the title. Empty values are skipped. |
| `aspect` | `'wide' \| 'square'` optional | Uses route-default wide output or square output for compact slots. |
| `width` | `number` optional | Explicit width in pixels. Overrides the width implied by `aspect`. |
| `height` | `number` optional | Explicit height in pixels. Overrides the height implied by `aspect`. |

### Build Og Placeholder Url

`buildOgPlaceholderUrl(endpoints, title, options)` is the public entry point. It returns a URL string and performs no I/O.

Its inputs are:

1. `endpoints`: an `OgPlaceholderEndpoints` object, `null`, or `undefined`.
2. `title`: the title to encode into the `title` query parameter.
3. `options`: optional site, aspect, width, and height settings.

The function always sets `title`, even when the title is empty. Query-string encoding is delegated to `URLSearchParams`, so titles, site names, and existing parameter values are encoded safely.

## Endpoint Resolution

The route base is selected in priority order.

```mermaid
flowchart TD
    Start["Receive Endpoints"] --> Explicit{{"Explicit placeholder URL?"}}
    Explicit -->|"Yes"| UseExplicit["Use ogPlaceholderUrl"]
    Explicit -->|"No"| Proxy{{"Image proxy URL available?"}}
    Proxy -->|"Yes"| Rewrite{{"Trailing image-proxy segment matches?"}}
    Proxy -->|"No"| Default["Use /api/og-placeholder"]
    Rewrite -->|"Yes"| UseDerived["Replace route segment with og-placeholder"]
    Rewrite -->|"No"| Default
    UseExplicit --> AddParams["Layer title and dimensions"]
    UseDerived --> AddParams
    Default --> AddParams
    AddParams --> Result["Return URL string"]
```

### Explicit Placeholder Route

When `ogPlaceholderUrl` is truthy, it is used as the base without rewriting. This supports cross-origin hosts and hosts with a custom route. If the value already contains a query string, those parameters are loaded and preserved.

### Derivation From Image Proxy

When the explicit route is absent, the module examines `imageProxyUrlPrefix`. It replaces only an `/image-proxy` path segment when that segment ends at the URL's end or before a query string. The replacement is therefore boundary-aware and does not alter incidental text such as `image-proxy` inside another path segment.

For example, an image-proxy route ending in `/image-proxy` derives a sibling route ending in `/og-placeholder`. If the pattern does not match, the module uses the same-origin fallback rather than returning the unmodified image-proxy route.

### Same-Origin Default

If neither configured route can be used, the base is `/api/og-placeholder`. This supports hosts that serve the route from their own origin and ensures missing endpoint configuration still produces a usable URL.

## Query Parameter Construction

The function separates the base into its path and existing query string, then uses `URLSearchParams` to layer new values over the existing parameters.

```mermaid
sequenceDiagram
    participant Consumer as "Card Consumer"
    participant Builder as "URL Builder"
    participant Params as "URLSearchParams"
    participant Route as "Placeholder Route"
    Consumer->>Builder: Provide endpoints, title, and options
    Builder->>Builder: Resolve route base
    Builder->>Params: Load existing query parameters
    Builder->>Params: Set title and optional site
    Builder->>Params: Set dimensions when finite
    Params-->>Builder: Serialize encoded query string
    Builder-->>Consumer: Return placeholder URL
    Consumer->>Route: Request image URL
```

The construction rules are:

- `title` is always set, replacing an existing `title` parameter.
- `site` is set only when it is truthy, so an empty site is omitted.
- Existing parameters other than the fields managed by the builder remain intact.
- The returned value always contains the base path followed by a serialized query string.

## Aspect And Dimension Rules

The route's default wide output is 1200 by 630. For that mode, the utility does not emit `w` or `h` unless explicit dimensions are supplied.

The square mode is intended for compact 56 by 56 chat-inline slots. It requests 1024 by 1024 so the route can generate a square image without cropping the title as aggressively. Explicit dimensions take precedence independently for width and height.

| Configuration | Width | Height |
| --- | --- | --- |
| No aspect | Route default | Route default |
| `aspect: 'wide'` | Route default | Route default |
| `aspect: 'square'` | `1024` | `1024` |
| `width: n` | `n` | Aspect or route default |
| `height: n` | Aspect or route default | `n` |
| Both explicit dimensions | Explicit width | Explicit height |

A dimension is emitted only when `Number.isFinite` returns true. This prevents non-finite values from being serialized as image dimensions. Because the nullish-coalescing operator selects explicit values first, a finite explicit value wins over the aspect default.

## End-To-End Processing

```mermaid
flowchart TD
    Input["Consumer supplies endpoints and title"] --> Resolve["Resolve route base"]
    Resolve --> Split["Separate path from existing query"]
    Split --> Preserve["Preserve existing parameters"]
    Preserve --> Title["Set encoded title"]
    Title --> Site{{"Non-empty site?"}}
    Site -->|"Yes"| AddSite["Set encoded site"]
    Site -->|"No"| Aspect["Evaluate dimensions"]
    AddSite --> Aspect
    Aspect --> Square{{"Square aspect?"}}
    Square -->|"Yes"| SquareDefaults["Use 1024 by 1024 defaults"]
    Square -->|"No"| Explicit["Use explicit dimensions only"]
    SquareDefaults --> Override["Apply explicit overrides"]
    Explicit --> Finite["Keep finite dimensions"]
    Override --> Finite
    Finite --> Serialize["Serialize query parameters"]
    Serialize --> Output["Return usable placeholder URL"]
```

## Integration Contract

Consumers should call the exported builder rather than assembling a placeholder URL locally. A typical integration supplies the host's runtime endpoint object and the entity title:

```typescript
const imageUrl = buildOgPlaceholderUrl(
  runtime.endpoints,
  entity.title,
  { site: runtime.siteName, aspect: 'wide' },
)
```

For a compact square surface, the caller can request the built-in square dimensions:

```typescript
const imageUrl = buildOgPlaceholderUrl(
  runtime.endpoints,
  entity.title,
  { aspect: 'square' },
)
```

The examples show the module's API shape only. The host remains responsible for configuring the runtime endpoints and for rendering the resulting URL in its image component.

## Failure And Recovery Behavior

The utility is intentionally tolerant of incomplete configuration:

- Missing endpoints select `/api/og-placeholder`.
- A missing explicit placeholder URL can be derived from `imageProxyUrlPrefix`.
- An image-proxy value that does not contain a matching route segment does not cause an exception; the default path is used.
- Missing options use route defaults.
- Invalid or non-finite dimensions are not emitted.
- URL construction itself does not perform a request or throw because an image is unavailable.

The consuming card components provide the final image-level recovery behavior through their image error handling. This module's guarantee is that the consumer receives a deterministic relative or absolute URL suitable for that request.

## Design Considerations

### Centralized Construction

Centralizing base resolution and parameter concatenation prevents per-surface URL wiring from diverging. Entity-card and onboarding-detail surfaces therefore share the same fallback behavior.

### Server-Side Branding

Brand colors are intentionally absent from `OgPlaceholderEndpoints` and `BuildOgPlaceholderOptions`. Branding belongs to the route, which can resolve the platform consistently for every caller.

### Rendering Compatibility

The function is pure string construction. It does not access browser globals, make network calls, or depend on component lifecycle state, making it safe for SSR and browser rendering.

### Route Compatibility

The derivation logic recognizes the image-proxy route only at a path-segment boundary. This limits accidental rewrites while allowing a query string after the route segment.

## Testing And Maintenance Focus

Tests or reviews for changes to this module should cover:

- Explicit placeholder URLs with and without existing query parameters.
- Derivation from an image-proxy URL at the end of a path and before a query string.
- Non-matching image-proxy values and the same-origin fallback.
- Encoding of titles and site names containing spaces, punctuation, or reserved URL characters.
- Preservation of unrelated existing parameters.
- Replacement of existing `title`, `site`, `w`, and `h` values where applicable.
- Wide, square, and explicit dimension combinations.
- Non-finite dimension values.
- `null` and `undefined` endpoint inputs.

## Public API Summary

| Export | Kind | Responsibility |
| --- | --- | --- |
| `OgPlaceholderEndpoints` | Interface | Describes route configuration supplied by the host. |
| `BuildOgPlaceholderOptions` | Interface | Describes optional site, aspect, and dimension settings. |
| `buildOgPlaceholderUrl` | Function | Resolves the route and returns the complete placeholder image URL. |

The internal route resolver is deliberately not exported. Callers should use `buildOgPlaceholderUrl` as the single entry point so endpoint resolution and query construction remain consistent.
