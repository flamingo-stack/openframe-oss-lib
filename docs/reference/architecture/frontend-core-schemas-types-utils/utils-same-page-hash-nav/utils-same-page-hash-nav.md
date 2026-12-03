# Utils Same Page Hash Nav

The Utils Same Page Hash Nav module provides browser-safe, same-document navigation for hash fragments in the OpenFrame frontend core library. It keeps URL fragments, history behavior, scroll positioning, sticky headers, and hash-driven UI state consistent across direct links and in-body interactions.

The module is implemented in `openframe-frontend-core/src/utils/same-page-hash-nav.ts` and publishes the `NavigateSamePageHashOptions` interface together with navigation, hash-resolution, and URL-state helpers.

[View the source file on GitHub](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/same-page-hash-nav.ts)

## Purpose and Scope

Utils Same Page Hash Nav addresses the cases where ordinary browser anchor navigation or framework routing is insufficient:

- Same-page links need smooth scrolling beneath fixed headers.
- `pushState` needs a synthetic `hashchange` event so hash-bound consumers react consistently.
- Hash IDs may be percent-encoded while rendered DOM IDs are not.
- Markdown-generated heading IDs may differ slightly from application-normalized IDs.
- Scroll spies and tab state need to update the URL without creating history entries or causing a second scroll.
- Browser history restoration must not be mistaken for a new navigation.

The module does not handle cross-page routing. When a target changes origin, pathname, or query string, `navigateSamePageHash` returns `false` so the caller can delegate to the application router.

## Architecture Overview

Utils Same Page Hash Nav is a small browser integration layer. It coordinates URL parsing and history APIs with a shared anchor resolver and a scroll primitive.

```mermaid
flowchart LR
    Caller["Link, CTA, TOC, or Scroll Spy"] --> Navigator["Utils Same Page Hash Nav"]
    Navigator --> URLParser["URL and Hash Normalization"]
    Navigator --> Resolver["Hash Target Resolver"]
    Navigator --> History["Browser History API"]
    Navigator --> Events["Hash and Location Sync Events"]
    Resolver --> AnchorLookup["Raw, Decoded, and Normalized Anchor Lookup"]
    Navigator --> Scroller["Scroll Element Into View"]
    Scroller --> StickyChrome["Header Offset Compensation"]
```

### Component Responsibilities

| Component | Responsibility |
| --- | --- |
| `normalizeHashFragment` | Retains only the first hash fragment when malformed input contains additional hash characters. |
| `getHashTargetElement` | Resolves an anchor by raw ID, decoded ID, or normalized heading ID. |
| `replaceLocationHash` | Mirrors reader position or tab state in the current history entry without scrolling. |
| `isScrollSyncedHash` | Identifies hashes written by `replaceLocationHash` so restored positions are not scrolled twice. |
| `navigateSamePageHash` | Claims same-page navigation, updates history, emits navigation events, resolves the target, and scrolls. |
| `NavigateSamePageHashOptions` | Configures header compensation and push-versus-replace history behavior. |
| `LOCATION_HASH_SYNC_EVENT` | Distinguishes state synchronization from navigation-driven `hashchange` handling. |
| `ACTIVE_ANCHOR_ATTRIBUTE` | Provides the shared attribute name used by scroll-spy integrations. |

## Public API

### `NavigateSamePageHashOptions`

`NavigateSamePageHashOptions` configures `navigateSamePageHash`:

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `headerOffset` | `number` | `0` | Number of pixels subtracted from the target position to account for sticky chrome. |
| `history` | `'push' \| 'replace'` | `'push'` | Creates a new history entry by default; `replace` is suitable for table-of-contents navigation or other non-history-changing interactions. |

### `STICKY_HEADER_OFFSET_PX`

The value `96` represents pages with both the global hub header and an additional section-navigation strip. It is intended for pages such as development-center roadmap, delivery, ticket, or FAQ category navigation.

### `HUB_HEADER_OFFSET_PX`

The value `80` represents pages with only the global hub header, such as documentation, blog, or vendor-detail pages.

These constants are policy values. Callers select the appropriate value for the page layout and pass it as `headerOffset`.

### `normalizeHashFragment`

```typescript
normalizeHashFragment(hash: string): string
```

Returns the first fragment in a hash string:

- An empty string remains empty.
- `#section` remains `#section`.
- `#section#nested` becomes `#section`.

The normalization is intentionally conservative. It does not decode the fragment or alter ordinary characters; it only removes later hash segments.

### `getHashTargetElement`

```typescript
getHashTargetElement(id: string): HTMLElement | null
```

Resolves a DOM target in three ordered passes:

1. Look up the supplied ID directly with `document.getElementById`.
2. Decode the ID with `decodeURIComponent` and retry when decoding changes the value.
3. Delegate to the normalized anchor lookup used for document headings.

Malformed percent escapes do not throw to callers. The function falls back to the raw lookup and then to normalized matching.

An empty ID returns `null`. Because the function reads `document`, it is browser-only and should not be called during server rendering.

### `replaceLocationHash`

```typescript
replaceLocationHash(id: string | null): void
```

Updates the current URL with `history.replaceState` without adding a history entry, scrolling, or emitting `hashchange`. It is intended for state synchronization, especially:

- Scroll spies that keep the address bar aligned with the section currently being read.
- Tabs whose selected state is represented by a hash.
- Reader-position updates that should not make the browser Back button step through every scroll position.

After changing the hash, the function dispatches the `locationhashsync` event. It also stores the written hash in the current history entry under a private state key. Existing router state is preserved when it is a record.

When the requested hash is already current, the function avoids redundant work. Clearing the hash is also idempotent.

### `isScrollSyncedHash`

```typescript
isScrollSyncedHash(): boolean
```

Returns `true` only when the current non-empty hash matches the private marker written into the current history entry by `replaceLocationHash`.

This distinction prevents a hash that represents browser-restored scroll position from being treated as a fresh navigation by a hash-scrolling effect. It returns `false` during server rendering, when no hash exists, on a fresh unmarked visit, or after navigation rewrites the entry.

### `navigateSamePageHash`

```typescript
navigateSamePageHash(
  target: string,
  options?: NavigateSamePageHashOptions,
): boolean
```

Claims and performs same-page hash navigation. The target may be:

- A bare hash such as `#overview`.
- An origin-stripped path such as `/docs/getting-started#overview`.

The return value indicates ownership:

- `true`: the helper recognized an exact same-page target and performed or completed the in-page navigation.
- `false`: the target is cross-origin, has a different pathname or query string, is malformed, or is a hash-less URL that is not an exact current-URL re-click. The caller should fall through to framework routing.

## Navigation Flow

```mermaid
flowchart TD
    Start["Receive Target and Options"] --> BrowserCheck{{"Browser Environment?"}}
    BrowserCheck -->|"No"| Decline["Return False"]
    BrowserCheck -->|"Yes"| Expand["Expand Bare Hash with Current Path and Query"]
    Expand --> Parse["Parse Target as URL"]
    Parse --> ParseOK{{"URL Parses?"}}
    ParseOK -->|"No"| Decline
    ParseOK -->|"Yes"| SamePage{{"Same Origin, Path, and Query?"}}
    SamePage -->|"No"| Decline
    SamePage -->|"Yes"| Normalize["Normalize First Hash Fragment"]
    Normalize --> ExactHash{{"Hash Target or Exact URL Re-click?"}}
    ExactHash -->|"No"| Decline
    ExactHash -->|"Yes"| Changed{{"URL Changed?"}}
    Changed -->|"Yes"| WriteHistory["Push or Replace History Entry"]
    WriteHistory --> Emit["Dispatch Synthetic Hashchange"]
    Changed -->|"No"| Resolve["Resolve Anchor Element"]
    Emit --> Resolve
    Resolve --> Scroll["Smooth Scroll with Header Offset"]
    Scroll --> Claim["Return True"]
```

### Same-Page Detection

The helper expands bare hashes using the current pathname and query string, then parses the result with the current page URL as the base. It rejects targets unless all of the following match the current document:

- URL origin.
- URL pathname.
- URL search string.

This prevents an absolute cross-origin URL that happens to share a path from reaching `pushState`, which would violate same-origin history requirements.

### History and Events

When the normalized target differs from the current URL, the helper uses:

- `pushState` for the default `history: 'push'` mode.
- `replaceState` for `history: 'replace'` mode.

Because neither history method emits `hashchange`, the helper explicitly dispatches a `HashChangeEvent`. The event includes the old and new URLs so consumers can process it like a browser-generated hash transition.

When the URL is already at the requested target, no history mutation or synthetic event is produced, but the target is still resolved and scrolled. This makes repeated activation useful for restoring the visible position without growing history.

## Hash Resolution and Markdown Compatibility

Hash resolution is deliberately shared. Deep links, markdown link rendering, and in-body navigation should resolve the same fragment in the same way.

The resolver supports three common representations:

```mermaid
flowchart LR
    Fragment["Fragment ID"] --> Raw["Raw DOM ID"]
    Raw -->|"Found"| Target["HTMLElement"]
    Raw -->|"Missing"| Decode["Percent-Decoded ID"]
    Decode -->|"Found"| Target
    Decode -->|"Missing or Malformed"| Normalized["Normalized Heading Match"]
    Normalized -->|"Found"| Target
    Normalized -->|"Missing"| None["No Target"]
```

This is important for authored documentation. A link composer may encode a slash in an ID, while the rendered element retains the raw slash. Separately, GitHub-authored headings can retain a hyphen left by a stripped leading emoji, while application heading IDs trim it. The normalized lookup provides the compatibility layer without weakening the fast direct-ID path.

## Scroll Behavior

After URL handling, `navigateSamePageHash` resolves the target and calls the scroll utility with:

```typescript
{
  behavior: 'smooth',
  headerOffset,
}
```

If the target cannot be resolved, the helper scrolls the document element instead of failing. In development builds it emits a warning identifying the missing anchor. This gives users a deterministic fallback while exposing broken composers or stale links during development.

The helper does not itself choose between the `HUB_HEADER_OFFSET_PX` and `STICKY_HEADER_OFFSET_PX` policies. Page-level callers provide the value that matches their layout.

## State Synchronization Versus Navigation

The module separates two similar-looking operations:

| Operation | API | History entry | `hashchange` | Scroll behavior |
| --- | --- | --- | --- | --- |
| Navigate to a section | `navigateSamePageHash` | Push or replace | Synthetic event | Smooth scrolls to target or top |
| Mirror current reader state | `replaceLocationHash` | No new entry | No `hashchange`; emits `locationhashsync` when changed | No scroll |
| Check browser-restored state | `isScrollSyncedHash` | Read-only | None | Lets consumers avoid duplicate scrolling |

This separation prevents a scroll spy from triggering the navigation path it is trying to keep synchronized. Consumers listening for `locationhashsync` should update state, while consumers treating `hashchange` as navigation may initiate scrolling or expansion behavior.

## Integration Guidance

### Link and CTA Handlers

Use `navigateSamePageHash` before invoking the application router. If it returns `true`, stop processing. If it returns `false`, pass the target to the router or normal link handling.

```typescript
const handled = navigateSamePageHash(href, {
  headerOffset: HUB_HEADER_OFFSET_PX,
});

if (!handled) {
  // Delegate cross-page navigation to the application router.
}
```

For a table of contents where every click should replace the current URL entry, use `history: 'replace'`.

### Scroll Spies

Use `replaceLocationHash` rather than `navigateSamePageHash` when the user is already reading a section and the URL should follow that position. Mark the active child anchor with `ACTIVE_ANCHOR_ATTRIBUTE` according to the consuming scroll-spy contract.

A scroll-to-hash effect should check `isScrollSyncedHash` before scrolling a restored entry. Otherwise, the browser's own scroll restoration and the effect could both move the viewport.

### Header Offsets

Select the offset based on the chrome covering the page content:

- Use `HUB_HEADER_OFFSET_PX` when only the global hub header overlays the document.
- Use `STICKY_HEADER_OFFSET_PX` when a section-navigation strip is also present.
- Pass `0` when the page has no fixed header covering anchors.

## Edge Cases and Failure Behavior

| Situation | Behavior |
| --- | --- |
| Server-side execution | Navigation returns `false`; hash replacement and state checks are no-ops or `false`. |
| Malformed URL input | URL parsing fails safely and navigation returns `false`. |
| Cross-origin target | Navigation returns `false` for router fallback. |
| Different pathname or query | Navigation returns `false` for router fallback. |
| Multiple hash separators | Only the first hash segment is used; development mode warns about the malformed fragment. |
| Empty or hash-less target | Only an exact current-URL re-click is claimed; otherwise navigation returns `false`. |
| Missing anchor | Development mode warns and smooth-scrolls to the document top. |
| Malformed percent escape | Raw lookup is retained and normalized matching is attempted without throwing. |
| Repeated same-target activation | No history entry or synthetic event is added, but scrolling is still performed. |

## Operational Considerations

- The module requires browser globals for DOM lookup, URL location, history mutation, and event dispatch. Keep calls behind client-side execution boundaries when used in server-rendered code.
- `replaceLocationHash` merges its private marker into an existing history-state record, preserving router-managed fields that are already present.
- `navigateSamePageHash` intentionally writes `null` as history state for navigation entries. Callers that depend on router-specific state should ensure their routing integration tolerates this behavior or wrap the primitive appropriately.
- Development-only warnings identify malformed fragments and missing anchors; production navigation remains quiet.
- The shared target resolver should be preferred over ad hoc `getElementById` calls so encoded and normalized document headings behave consistently.

## Summary

Utils Same Page Hash Nav is the frontend's single coordination point for same-document hash behavior. It combines strict same-page ownership checks, history-aware URL updates, synthetic navigation events, resilient anchor resolution, and smooth scrolling beneath sticky headers. Its state-sync APIs deliberately remain separate from navigation APIs, allowing URL-following scroll spies and hash-driven controls to coexist without duplicate scrolling or unwanted browser history entries.
