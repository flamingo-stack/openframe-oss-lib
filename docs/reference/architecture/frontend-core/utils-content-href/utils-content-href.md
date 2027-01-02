# Utils Content Href

The Utils Content Href module provides the shared, server-safe contract for resolving links to content records. It gives page views and chat rows one consistent way to turn a canonical content type, identifier, platform context, and server-provided address into a `{ href, targetPlatform }` result.

The module deliberately does not invent record URLs. A host can provide a composition rule through `composeContentUrl`; otherwise, the module falls back to the address returned by the server. This keeps routing policy in the host application while allowing every linking surface to consume the same result shape.

Source: [content-href.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/content-href.ts)

## Responsibilities

Utils Content Href has four closely related responsibilities:

- Define the input contract used by host-specific content URL composers.
- Define the non-null result contract consumed by link decisions.
- Extract a detail-page slug from a URL when a caller needs to distinguish a detail page from a list page.
- Resolve a page-view record through a host composer or safely fall back to the server-provided URL.

It does not determine whether the current host owns a page, choose a browser tab, canonicalize content-reference aliases, or construct a route from a content type. Those decisions belong to the caller or to the host-specific composer.

## Architecture Overview

The module is a small seam between content records and the surfaces that link to them. A host may provide a composer, such as the hub runtime, when it has rules for placing content across multiple sites. An embedder that has no host-specific rule can leave the composer undefined and use the server address directly.

```mermaid
flowchart LR
    PageView["Page View"] --> Resolver["resolveContentHref"]
    ChatRow["Chat Row"] --> Composer["composeContentUrl"]
    Resolver --> Composer
    Server["Server-Provided URL"] --> Resolver
    Composer --> Result["ComposedContentUrl"]
    Resolver --> Result
    Result --> LinkDecision["Host Ownership and Tab Decision"]
```

### Design Properties

- **Pure:** The exported logic has no React dependency, browser state, or side effects.
- **Server-safe:** URL parsing uses standard URL construction with a dummy base for relative inputs.
- **Non-null result:** The composer contract always returns a `ComposedContentUrl`; callers can read `href` without a nullable branch.
- **Policy separation:** URL composition and host ownership are separate decisions.
- **Fallback-friendly:** A missing composer does not prevent a record with a server-provided URL from being linked.

## Core Contracts

### ComposeContentUrlInput

`ComposeContentUrlInput` is the input object passed to a host's own content-href rule. It covers both major callers:

- Page views provide a canonical `type` and a page `slug` as `identifier`.
- Chat rows provide a canonical `type` and a primary-key ID as `identifier`.

| Field | Type | Meaning |
| --- | --- | --- |
| `type` | `string` | Canonical `documentType`, such as `product_release` or `blog_post`. Aliases should be canonicalized before reaching the composer. |
| `identifier` | `string` | A page slug for page views or a primary-key ID for chat rows. |
| `platforms` | `Array<{ name?: string }>` or `undefined` | Hydrated platform junctions that can help place a record by its associated platform. |
| `externalUrl` | `string \| null` or `undefined` | The server-provided record address. It is included by `resolveContentHref` only when it survives `safeHref`. |
| `targetPlatform` | `string \| null` or `undefined` | The platform that owns `externalUrl`, useful when a composer needs platform-specific placement rules. |

The contract intentionally supports more than one identifier meaning. Consumers must use the meaning associated with their surface rather than assuming `identifier` is always a slug or always an ID.

### ComposedContentUrl

`ComposedContentUrl` is the normalized output of the seam:

| Field | Type | Meaning |
| --- | --- | --- |
| `href` | `string` | The address to open. It may be an empty string when no safe server URL exists and no composer supplies an address. |
| `targetPlatform` | `string \| null` | The platform associated with the resolved address, or `null` when the resolution did not name one. |

The result is always an object. This is important for callers that read `.href` unconditionally.

### ComposeContentUrl

`ComposeContentUrl` is the function type for the host-specific rule:

```typescript
type ComposeContentUrl = (
  input: ComposeContentUrlInput,
) => ComposedContentUrl;
```

The function is synchronous and must always return a complete `ComposedContentUrl`. A composer should preserve the module's separation of concerns: it may select the host-specific address and target platform, but the later link decision still determines whether the current host has the page and which tab behavior applies.

## Public Functions

### `detailSlugOf`

```typescript
function detailSlugOf(url: string): string | null
```

`detailSlugOf` returns the final path segment when the URL contains more than one non-empty path segment. It is intended to identify a detail-page slug, not to build a route.

#### Parsing Behavior

1. The function creates a `URL` using the supplied value and the dummy base `https://_.local`.
2. This allows relative values to be parsed as well as absolute values.
3. It splits the pathname on `/` and removes empty segments.
4. It returns the final segment only when there are at least two segments.
5. It returns `null` for a one-segment path, an empty path, or malformed input.

Examples:

| Input | Result | Reason |
| --- | --- | --- |
| `https://hub/releases/my-release` | `my-release` | The path has a collection and detail segment. |
| `/releases/my-release` | `my-release` | Relative paths are resolved against the dummy base. |
| `/releases` | `null` | This is treated as a list page. |
| `/` | `null` | There is no detail segment. |
| `not a valid URL` | `null` | URL parsing fails safely. |

The function returns the path segment as parsed by `URL`; it does not perform content-type validation, slug decoding policy, or route ownership checks.

### `resolveContentHref`

```typescript
function resolveContentHref(
  composeContentUrl: ComposeContentUrl | undefined,
  args: {
    type: string;
    slug: string;
    platforms?: ComposeContentUrlInput['platforms'];
    url: string | null | undefined;
  },
): ComposedContentUrl
```

`resolveContentHref` is the page-view entry point. It first sanitizes the server-provided URL with `safeHref`, then selects one of two paths:

- **Composer path:** When `composeContentUrl` exists, it passes the canonical type, page slug, optional platforms, and sanitized `externalUrl` to the host rule.
- **Fallback path:** When no composer exists, it returns the sanitized URL with `targetPlatform: null`.

If the URL is absent or rejected by `safeHref`, the fallback `href` is an empty string. In the composer path, `externalUrl` is omitted rather than passed as an empty or invalid value.

```mermaid
flowchart TD
    Start["Page View Arguments"] --> Sanitize["Apply safeHref to url"]
    Sanitize --> HasComposer{{"Composer Provided?"}}
    HasComposer -->|"Yes"| BuildInput["Build ComposeContentUrlInput"]
    BuildInput --> Invoke["Invoke Host Composer"]
    Invoke --> Composed["Return ComposedContentUrl"]
    HasComposer -->|"No"| Fallback["Use Safe URL or Empty String"]
    Fallback --> NullPlatform["Set targetPlatform to null"]
    NullPlatform --> Composed
```

## Data Flow

The following sequence shows the page-view flow and the boundary between URL resolution and later navigation policy.

```mermaid
sequenceDiagram
    participant View as Page View
    participant Resolver as Utils Content Href
    participant Safe as safeHref
    participant Host as Host Composer
    participant Navigation as Link Decision
    View->>Resolver: type, slug, platforms, url
    Resolver->>Safe: Sanitize server address
    Safe-->>Resolver: Safe URL or empty result
    alt Host composer exists
        Resolver->>Host: ComposeContentUrlInput
        Host-->>Resolver: href and targetPlatform
    else No host composer
        Resolver-->>Resolver: Use safe URL and null platform
    end
    Resolver-->>Navigation: ComposedContentUrl
    Navigation->>Navigation: Determine ownership and tab behavior
```

The host composer is the only part that may apply host-specific placement rules. The resolver does not infer a route from `type` and `slug`, and it does not ask whether the current host serves the resulting address.

## Integration Model

### Page Views

A page view should call `resolveContentHref` with:

- The canonical content type.
- The page's slug.
- Any hydrated platform associations.
- The URL returned by the server.
- The host composer, if the host has content-placement rules.

The returned `href` is ready for the subsequent navigation decision. The returned `targetPlatform` can carry platform ownership into that decision when the host composer provides it.

### Chat Rows

Chat rows use the same input contract at the `ComposeContentUrl` seam, but their `identifier` represents the record's primary-key ID rather than a page slug. A chat integration can also provide the record's `externalUrl` and its `targetPlatform` when platform-aware placement is required.

This shared shape prevents separate routing conventions from emerging between page links, chat cards, source chips, onboarding catalogs, product releases, and search results.

### Host-Specific Composer

A host that aggregates content from multiple sites can wire a composer into its runtime. The composer can use `type`, `identifier`, `platforms`, `externalUrl`, and `targetPlatform` to choose the correct address. An embedder without such rules should leave the composer undefined and rely on the server-provided address.

## Dependency Boundary

The module imports `safeHref` from the chat utility layer. That helper is the security boundary for the server-provided address before it is reused as `externalUrl` or returned as the fallback `href`.

```mermaid
flowchart LR
    ServerUrl["Untrusted or Optional Server URL"] --> SafeHref["safeHref"]
    SafeHref --> ExternalUrl["Composer externalUrl"]
    SafeHref --> FallbackHref["Fallback href"]
    ComposerRule["Host Composer"] --> FinalResult["ComposedContentUrl"]
    ExternalUrl --> ComposerRule
    FallbackHref --> FinalResult
```

The module itself does not perform network access, inspect browser location, render UI, or persist state. It is therefore suitable for shared frontend logic that may run during server rendering and client rendering.

## Invariants and Edge Cases

- `composeContentUrl` is optional, but its return value is not nullable.
- `resolveContentHref` never returns `null` or `undefined`.
- Invalid or missing server URLs do not throw from `resolveContentHref`; they produce an empty fallback address or are omitted from composer input.
- `detailSlugOf` catches URL-construction failures and returns `null`.
- A one-segment URL is considered a list or root address, not a detail address.
- `targetPlatform` is `null` in the no-composer fallback path.
- `type` is expected to be canonical before composition. Alias canonicalization is outside this module.
- The module does not decide whether a link opens in the current tab or a new tab.

## Usage Example

The following example shows the fallback behavior and a host-specific composition rule without coupling the caller to a particular route layout.

```typescript
const composed = resolveContentHref(hostComposer, {
  type: 'product_release',
  slug: 'spring-release',
  platforms: [{ name: 'OpenFrame' }],
  url: 'https://content.example/releases/spring-release',
});

// composed.href is always a string.
// composed.targetPlatform is either a composer-selected platform or null.
```

A host composer should return the same shape:

```typescript
const hostComposer: ComposeContentUrl = ({ type, identifier, externalUrl }) => ({
  href: externalUrl ?? `/content/${type}/${identifier}`,
  targetPlatform: 'OpenFrame',
});
```

In production, the composer should follow the host's canonical content vocabulary and avoid manufacturing fallback routes unless that behavior is an explicit host policy. The default module behavior is to use the server-provided address.

## Maintenance Guidance

When changing this module:

1. Preserve the non-null `ComposedContentUrl` result contract.
2. Keep URL sanitization before both composer input and fallback output.
3. Avoid adding browser or React dependencies; the module is intentionally server-safe.
4. Treat changes to `ComposeContentUrlInput` as an integration-contract change because page views, chat rows, and host runtimes may all implement it.
5. Keep host ownership and tab selection outside URL composition.
6. Add coverage for absolute URLs, relative URLs, missing URLs, malformed URLs, one-segment paths, and composer versus fallback behavior.

## Summary

Utils Content Href centralizes content-link resolution without centralizing host routing policy. It offers a stable input and output contract, safely handles server-provided addresses, extracts detail slugs when needed, and supports host-specific composition through an optional synchronous composer. Its small API makes content links consistent across the frontend while preserving the ability of each host to decide where its content lives.
