# Utils Same Page Hash Nav

The Utils Same Page Hash Nav module provides the frontend's same-page fragment-navigation primitives. It keeps URL hashes, browser history, DOM anchor resolution, synthetic navigation events, and smooth scrolling coordinated when a user moves between sections on the current page.

The module is intentionally separate from a router. It claims only targets that remain on the current origin, pathname, and query string. Callers can therefore use it as an optimization for in-page navigation and fall back to the application's router for cross-page destinations.

## Purpose and Scope

Utils Same Page Hash Nav addresses several browser and application behaviors that do not work reliably when handled only by a framework router:

- `history.pushState` and `history.replaceState` do not emit a native `hashchange` event.
- Router navigation to an exact current URL can be a no-op and can suppress the desired smooth-scroll behavior.
- Sticky headers can cover the destination anchor after the browser scrolls.
- Fragment composers can produce malformed values containing multiple `#` characters.
- Encoded fragment identifiers may not match the raw DOM IDs rendered by the page.
- GitHub-authored Markdown headings can retain a leading hyphen after an emoji is stripped, while application-generated IDs may trim it.
- Scroll-spy updates should mirror the reader's position without creating history entries or triggering another navigation scroll.

The module does not fetch data, render UI, or own router state. It operates against the browser `window`, `history`, `document`, and event APIs when those APIs are available.

## Architecture Overview

The module has three logical responsibilities:

1. **Fragment normalization and resolution** — turns a hash into a safe, resolvable DOM target.
2. **URL and history coordination** — updates the current location and emits the event expected by hash-bound state consumers.
3. **Scrolling** — delegates viewport movement to the shared scroll helper with a header offset.

```mermaid
flowchart TD
    Caller["In-page link or CTA"] --> Navigator["navigateSamePageHash"]
    Navigator --> Parser["Parse target URL"]
    Parser --> SamePage{"Same origin, pathname, and query?"}
    SamePage -->|"No"| Router["Caller falls back to router"]
    SamePage -->|"Yes"| Normalizer["normalizeHashFragment"]
    Normalizer --> History["pushState or replaceState"]
    History --> Event["Synthetic hashchange"]
    Normalizer --> Resolver["getHashTargetElement"]
    Resolver --> Anchor["DOM anchor resolver"]
    Resolver --> Scroll["scrollElementIntoView"]
    Scroll --> Viewport["Visible destination section"]
```

## Module Boundaries

The supplied implementation imports two shared utilities:

- `findAnchorElementByNormalizedId` from `./anchor-id` performs the normalized heading lookup used after direct and decoded DOM lookups fail.
- `scrollElementIntoView` from `./scroll-into-view` performs the actual scrolling and applies the supplied header offset.

The module also coordinates with consumers outside this file. The implementation documentation identifies `useScrollToHash`, `useScrollSpy`, the Markdown link renderer, and hash-backed tab or location state as consumers of the shared conventions and events. Their exact implementations are outside the provided core component, so this document describes only the contracts visible from Utils Same Page Hash Nav.

```mermaid
flowchart LR
    HashNav["Utils Same Page Hash Nav"] --> AnchorId["Anchor ID utility"]
    HashNav --> ScrollUtility["Scroll Into View utility"]
    HashNav --> HashState["Hash-backed state listeners"]
    HashNav --> ScrollToHash["Hash navigation scroll listener"]
    HashNav --> ScrollSpy["Scroll spy"]
    HashNav --> Markdown["Markdown link renderer"]
```

## Public API

### `NavigateSamePageHashOptions`

`NavigateSamePageHashOptions` configures `navigateSamePageHash`:

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `headerOffset` | `number` | `0` | Pixels subtracted for sticky page chrome while scrolling. |
| `history` | `'push' \| 'replace'` | `'push'` | Chooses whether navigation creates a history entry or overwrites the current entry. |

The option is intentionally small. Page-specific layout knowledge belongs at the call site, while URL validation and anchor resolution remain centralized in the module.

## Constants and Events

### Header Offsets

The module exports two layout constants:

| Constant | Value | Intended layout |
| --- | ---: | --- |
| `STICKY_HEADER_OFFSET_PX` | `96` | Global hub header plus a section-navigation strip. |
| `HUB_HEADER_OFFSET_PX` | `80` | Global hub header only. |

These constants describe common page chrome. `navigateSamePageHash` does not select either constant automatically; callers pass the offset that matches the page layout.

### `LOCATION_HASH_SYNC_EVENT`

`LOCATION_HASH_SYNC_EVENT` is the custom event name `locationhashsync`. It is dispatched by `replaceLocationHash` when that function changes the URL hash.

This event deliberately differs from `hashchange`:

- `locationhashsync` means that the application updated the hash to represent current state, such as a scroll-spy section or active tab.
- `hashchange` means that a navigation should be treated as a destination change and may trigger scrolling.

Keeping those signals separate prevents a scroll spy from causing its own destination scroll.

### `ACTIVE_ANCHOR_ATTRIBUTE`

`ACTIVE_ANCHOR_ATTRIBUTE` is the string `data-active-anchor`. It identifies the child anchor that a scroll spy has marked as active inside a section. The constant provides a shared attribute name without imposing a rendering strategy on the consuming component.

## Fragment Normalization

### `normalizeHashFragment`

`normalizeHashFragment` keeps only the first hash segment:

| Input | Output |
| --- | --- |
| `''` | `''` |
| `'#a'` | `'#a'` |
| `'#a#b'` | `'#a'` |

The function treats an additional `#` as malformed input. A real DOM ID cannot contain a hash delimiter in this navigation model, so retaining only the first segment keeps the URL and DOM lookup consistent.

`navigateSamePageHash` applies this normalization before changing the location. In development builds, it logs a warning that identifies the malformed fragment and points maintainers toward the upstream composer.

```mermaid
flowchart TD
    Fragment["Incoming fragment"] --> HasExtra{"Contains another hash?"}
    HasExtra -->|"No"| Keep["Keep fragment"]
    HasExtra -->|"Yes"| First["Keep first hash segment"]
    Keep --> URL["Use normalized URL"]
    First --> Warning["Warn in development"]
    Warning --> URL
```

## DOM Target Resolution

### `getHashTargetElement`

`getHashTargetElement` accepts an ID without the leading hash and returns an `HTMLElement` or `null`. It uses three lookup passes in order of cost:

1. **Raw lookup** — calls `document.getElementById(id)` for ordinary anchors.
2. **Percent-decoded lookup** — decodes the identifier and repeats the DOM lookup when the decoded value differs. Malformed escape sequences are ignored after the raw lookup has failed.
3. **Normalized lookup** — delegates to `findAnchorElementByNormalizedId` for heading IDs whose generated forms differ from the requested fragment.

This makes direct in-body clicks and deep links use the same resolution behavior. For example, an encoded fragment can resolve to a DOM ID containing a slash, and a Markdown heading with a stripped emoji can still be found through its normalized identifier.

```mermaid
flowchart TD
    ID["Fragment ID"] --> Raw["getElementById raw ID"]
    Raw -->|"Found"| Result["Return HTMLElement"]
    Raw -->|"Missing"| Decode["decodeURIComponent"]
    Decode -->|"Valid and different"| Decoded["getElementById decoded ID"]
    Decode -->|"Malformed or unchanged"| Normalized["Normalized heading lookup"]
    Decoded -->|"Found"| Result
    Decoded -->|"Missing"| Normalized
    Normalized -->|"Found"| Result
    Normalized -->|"Missing"| None["Return null"]
```

## Same-Page Navigation

### `navigateSamePageHash`

`navigateSamePageHash(target, options)` is the primary navigation primitive. It returns:

- `true` when the helper claims the target as same-page navigation.
- `false` when the caller should use the application router, including malformed URLs and targets with a different origin, pathname, or query string.

The target can be either:

- A bare hash such as `#overview`, which is combined with the current pathname and query string.
- An origin-stripped path such as `/docs/topic#overview`.

The function parses the result against the current page URL. This explicit base is important because an absolute URL must not accidentally pass same-page checks and then fail browser same-origin history enforcement.

### Navigation Algorithm

1. Return `false` during server-side rendering when `window` is unavailable.
2. Apply the default options: zero header offset and push history mode.
3. Convert a bare hash into a current-page path and query string.
4. Parse the target URL; return `false` when parsing fails.
5. Require the same origin, pathname, and query string.
6. Normalize multi-fragment hashes and warn in development when normalization changed the value.
7. Treat a hash-less target as owned by this helper only when it is an exact current-URL re-click.
8. Use `pushState` by default or `replaceState` when requested.
9. Dispatch a synthetic `hashchange`, because the History API does not dispatch one for `pushState` or `replaceState`.
10. Resolve the anchor using `getHashTargetElement`.
11. Smooth-scroll to the resolved element, or to `document.documentElement` when the anchor is missing.
12. Return `true`.

```mermaid
sequenceDiagram
    participant Caller
    participant Nav as Same Page Hash Nav
    participant History
    participant Document
    participant Scroll as Scroll Utility
    Caller->>Nav: navigateSamePageHash(target, options)
    Nav->>Nav: Parse and validate same-page target
    alt Cross-page or malformed target
        Nav-->>Caller: false
        Caller->>Caller: Fall back to router
    else Same-page target
        Nav->>History: pushState or replaceState
        Nav->>History: Dispatch synthetic hashchange
        Nav->>Document: Resolve target element
        Document-->>Nav: HTMLElement or null
        Nav->>Scroll: Smooth scroll with header offset
        Nav-->>Caller: true
    end
```

### Missing Anchors

A missing anchor does not make same-page navigation fail. The URL is still updated and the function scrolls to `document.documentElement`, which represents the top of the document. Development builds log a warning containing the missing fragment so an incorrect composer or stale link can be fixed without affecting production navigation.

### Repeated Targets

When the normalized target already equals the current path, query, and hash, the function does not create another history entry or dispatch another `hashchange`. It still resolves the target and requests smooth scrolling, allowing a repeated click to re-anchor the reader.

## State-Only Hash Synchronization

### `replaceLocationHash`

`replaceLocationHash(id)` writes a hash as state rather than navigation:

- `id` becomes `#id`.
- `null` clears the hash.
- The current history entry is updated with `replaceState`.
- No history entry is added.
- No `hashchange` event is emitted.
- `LOCATION_HASH_SYNC_EVENT` is emitted only when the hash actually changes.

This is the writer intended for scroll spies and tabs that expose their state in the URL. It avoids turning ordinary reading or tab selection into browser back-button steps.

The function also stores the last synchronized hash in the current history entry under the private `__hashSync` key. Existing history state is preserved when it is an object, so host-router state is not discarded.

### `isScrollSyncedHash`

`isScrollSyncedHash()` returns `true` only when:

- The browser is available.
- The current URL has a hash.
- `history.state` is an object.
- Its private synchronization value exactly equals the current location hash.

It returns `false` for a missing hash, a fresh visit, or an entry whose hash was rewritten by navigation. Consumers can use this distinction to avoid scrolling twice when the browser itself restores a scroll position during back or forward navigation.

```mermaid
stateDiagram-v2
    [*] --> FreshEntry
    FreshEntry --> NavigationEntry: navigateSamePageHash
    FreshEntry --> SyncedEntry: replaceLocationHash
    NavigationEntry --> SyncedEntry: replaceLocationHash
    SyncedEntry --> SyncedEntry: browser restores history position
    SyncedEntry --> NavigationEntry: new navigation rewrites entry
```

## History and Event Semantics

The two navigation paths intentionally have different browser-visible effects:

| Operation | History entry | Native `hashchange` | Custom sync event | Scroll request |
| --- | --- | --- | --- | --- |
| `navigateSamePageHash` with a changed target | Pushes or replaces | Synthetic event dispatched | No | Yes |
| `navigateSamePageHash` with an exact target | None | None | No | Yes |
| `replaceLocationHash` with a changed hash | Replaces current entry | None | `locationhashsync` | No |
| `replaceLocationHash` with an already-noted hash | None | None | No | No |

The synthetic `hashchange` includes the previous and new full URLs. This preserves the information expected by listeners even though the event was caused by the History API rather than a browser fragment navigation.

## Server-Side Rendering and Runtime Safety

Every browser-dependent entry point checks for `window` before touching browser state:

- `navigateSamePageHash` returns `false` when `window` is unavailable.
- `replaceLocationHash` returns without changing anything when `window` is unavailable.
- `isScrollSyncedHash` returns `false` when `window` is unavailable.

DOM resolution is performed only during browser execution by `getHashTargetElement`. This allows the module to be imported by server-rendered applications without attempting to access `document` during module evaluation.

## Integration Guidance

### Choosing the Navigation Function

Use `navigateSamePageHash` for a user action that means “go to this section.” It creates the expected navigation signal and smooth-scrolls the page.

Use `replaceLocationHash` when the hash mirrors already-known application state, such as the section currently reported by a scroll spy or a tab that is already open. It should not create a browser back-button entry or initiate a second scroll.

### Choosing the History Mode

The default `push` mode is appropriate for explicit CTAs and links where the user may reasonably expect the Back button to return to the previous section.

The `replace` mode is appropriate for table-of-contents-style controls or other in-page navigators where each click should update the address without adding a history step.

### Choosing the Header Offset

Pass `STICKY_HEADER_OFFSET_PX` when both the global hub header and a section navigation strip cover the top of the page. Pass `HUB_HEADER_OFFSET_PX` when only the global hub header is present. Pass a page-specific value when the layout has different sticky chrome.

## Invariants and Edge Cases

- Cross-origin targets are never claimed by the helper.
- Targets with a different pathname or query string are never claimed by the helper.
- A malformed URL falls through by returning `false`.
- A malformed multi-fragment hash is reduced to its first segment.
- A malformed percent escape does not throw from target resolution.
- A missing anchor still results in a claimed same-page navigation and a scroll-to-top fallback.
- Existing object-valued history state is preserved by `replaceLocationHash`.
- `replaceLocationHash` records synchronization state, while `navigateSamePageHash` writes a fresh navigation state and therefore removes the synchronization note from that entry by passing `null` to the History API.
- The module does not choose a router or handle cross-page navigation; callers own that fallback.

## Maintenance Considerations

The most important maintenance boundary is the single target-resolution path. New fragment behavior should be added to `getHashTargetElement` or its anchor utility rather than implemented independently by a link renderer, deep-link handler, or scroll spy. This keeps direct links and programmatic navigation consistent.

Likewise, event semantics should remain distinct. Changing `replaceLocationHash` to emit `hashchange`, or changing `navigateSamePageHash` to emit only the custom synchronization event, would blur the difference between state mirroring and destination navigation and could reintroduce double scrolling.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` artifact from the OpenFrame OSS Library. Its implementation is TypeScript and is designed for browser-based consumers that may also be rendered on the server.
