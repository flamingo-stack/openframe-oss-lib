# Navigation And Sources

The Navigation And Sources module is the shared decision layer for chat-adjacent source rows, record cards, citations, search results, and inline links in the OpenFrame frontend core library. It turns a source or record into a consistent visual identity, safe destination URL, Ask reference, tab decision, and navigation action.

The module is located under `openframe-frontend-core/src/components/chat/utils/navigation_and_sources` in the module tree and is published as part of `@flamingo-stack/openframe-frontend-core`. Its design goal is to keep **what a record means**, **where it goes**, and **how navigation executes** separate but consistent across every surface.

## Module Position

Navigation And Sources is a child of the frontend core chat utilities area. It consumes chat protocol records, source-grouping helpers, platform metadata, runtime navigation configuration, icon registries, and content URL utilities. It does not own a router, fetch data, or render a React surface.

```mermaid
flowchart TD
    ChatSurface["Chat surfaces"] --> SourceResolution["Navigation And Sources"]
    SourceResolution --> SourceCTA["Source row CTA"]
    SourceResolution --> Destination["Record destination"]
    SourceResolution --> NavigationDecision["Navigation decision"]
    NavigationDecision --> NavigationExecution["Navigation execution"]
    SourceCTA --> Icons["Source icon registry"]
    SourceCTA --> ChatRefs["Ask ChatRef"]
    Destination --> ContentComposer["Host content URL composer"]
    NavigationDecision --> Runtime["Chat runtime"]
    NavigationExecution --> HostRouter["Host router or browser"]
```

## Responsibilities

The module provides six closely related responsibilities:

- **Source-row interpretation:** Converts source metadata into an icon, label, safe URL, platform, Ask eligibility flag, and `ChatRef`.
- **Record destination resolution:** Combines the server-provided URL, fetched card data, document-tree path, and host URL rules into one destination.
- **Citation grouping:** Separates cited and uncited retrieved sources while preserving reading order and citation numbers.
- **Navigation policy:** Decides whether a destination stays in the current tab, opens in a new tab, or is treated as a host-owned route.
- **Navigation execution:** Performs same-tab, new-tab, embed, modifier-click, and same-page hash navigation through one execution primitive.
- **Visual consistency:** Produces shared chip classes for citation chips, inline record pills, search rows, and card tracking rows.

It deliberately does not render cards or chips, define application routes, fetch source records, or implement host-specific URL composition.

## Core Components

### Source Row CTA

The `source-row-cta.ts` component is the source-of-truth resolver for the action associated with one source row. Its main types and functions are:

- `SourceRowInput`: The normalized input shape, including `sourceRepo`, `documentType`, `id`, `title`, `externalUrl`, `targetPlatform`, and optional document `path`.
- `SourceRowContext`: Host-provided behavior, including the reverse `documentType` to table mapping and `composeContentUrl`.
- `SourceRowCTA`: The resolved output, including an icon, accessible icon label, safe `href`, target platform, `askable`, and an optional `ChatRef`.
- `sourceRowCtxFromRuntime`: Extracts the host URL composer from a `ChatRuntime`.
- `resolveSourceRowCTA`: Resolves the complete row contract.
- `resolveSourceIcon`: Resolves only the icon and label for callers that do not need navigation.

The resolver derives `sourceRepo` from `documentType` when the caller does not provide it. This supports both source chips, which commonly know the repository directly, and inline cards, which commonly know only the `ChatRef` type.

A row is Ask-capable only when both its trimmed identifier and document type are present. When Ask is possible, the resolver creates a `ChatRef` and carries the optional document path in metadata so a later inline card can preserve in-app document routing.

Destination URLs are passed through `safeHref`. This prevents hostile source data from producing unsafe `javascript:` or `data:` destinations. If the host supplies `composeContentUrl`, the resolver canonicalizes the document type before asking the host to compose the URL.

[View the Source Row CTA implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/source-row-cta.ts)

### Card Destination

The `card-destination.ts` component makes record destinations consistent between cards, chips, citations, source rows, and search results.

Key contracts include:

- `CardDestination`: URL, target platform, document-tree path, and whether the URL is a host-owned relative route.
- `CardDestinationInput`: A `ChatRef`, optional fetched item, and source-row context.
- `RecordDestination`: A card destination plus the resolved source CTA and new-tab decision.
- `RecordLinkTarget`: The final target shape suitable for an anchor.
- `recordRowOf`: Combines the `ChatRef` and fetched item into the row shape accepted by `resolveSourceRowCTA`.
- `resolveCardDestination`: Resolves the destination used by a card.
- `resolveRecordDestination`: Resolves both destination and tab behavior using the runtime.
- `hostRecordTarget`: Resolves a host-owned record link that does not originate from a source row.
- `recordLinkTargetOf`: Converts a nullable destination into an anchor target or `null`.

The fetched row is authoritative for a URL when available. The resolver first uses `chatRef.url`, then the fetched item's `url`. It also preserves a document path from either the reference or fetched item. A record without a URL remains non-clickable rather than receiving a guessed route.

[View the Card Destination implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/card-destination.ts)

### Citation Sources

The `cited-sources.ts` component converts chat protocol parts into the grouped source model used by citation surfaces.

`splitCitedSources` performs the following operations:

1. Collects drawable source parts and de-duplicates them by canonical record identity.
2. Reads citation numbers from the complete message.
3. Finds records referenced by inline links and data-record cards.
4. Applies collection citations to records of the collection type when no individual record of that type was cited.
5. Preserves the order in which a reader encounters citations, links, and cards.
6. Splits the result into cited and uncited rows.
7. Groups each half by source table after the split.

Videos and collections are intentionally excluded from the source strip when they are drawn by another surface or represent a collection rather than a record row.

Supporting functions are:

- `sourceTitleOf`: Uses a source title, then a record identifier, then the original source identifier.
- `sourceRowInputOf`: Converts a protocol source part into `SourceRowInput`.
- `groupedRowLabels`: Adds citation numbers only when multiple citation numbers occur within the same group.
- `FALLBACK_TOP_RETRIEVED`: Defines the fallback count for retrieved sources when an answer cited none; the presentation layer decides how to apply it.

[View the Cited Sources implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/cited-sources.ts)

### Navigation Resolution

Navigation is split into policy and execution so every surface uses the same rules.

#### New-Tab Policy

`decide-new-tab.ts` defines the host-mode fallback order:

1. An explicit `openIn: 'new-tab'` always opens a new tab.
2. An explicit `openIn: 'same-tab'` stays in the current tab.
3. A named platform different from the current source opens a new tab.
4. Otherwise, a cross-origin URL opens a new tab.

`nav-anchor-props.ts` extends this policy for runtime-aware links:

- Embed mode opens links in a new tab unless the URL is an absolute URL on the current page origin.
- Host-owned relative routes remain in the current tab.
- A host `ownPage` mapping can claim an absolute destination as an in-app page.
- Relative links in embed mode are resolved against `defaultContentOrigin` before the decision is made.

`navLinkTarget` is the single entry point for this decision. `newTabAnchorAttrs`, `buildAnchorProps`, `linkAddress`, `newTabAddress`, and `docPathFor` derive anchor attributes and follow-on routing data from that decision.

[View the Navigation Anchor Properties implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/nav-anchor-props.ts)

[View the New-Tab Decision implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/decide-new-tab.ts)

#### Embed Resolution

`chat-nav-resolution.ts` handles embed-specific URL resolution and external opening.

- `isModifierClick` identifies command, control, shift, alt, middle-button, and other non-primary clicks.
- `stripSameOriginToPath` removes an origin when the host router should receive a same-origin path.
- `resolveHrefForRuntime` absolutizes relative URLs against the embedder-supplied content origin in embed mode.
- `resolveExternalNavigation` produces an absolute URL and an inline `open` callback.

The external opener must run synchronously from a user gesture to avoid popup blocking. A host-provided `openExternal` override is preferred; otherwise the implementation uses `window.open` with `noopener` and the module's referrer policy.

Protocol-relative URLs are treated as cross-origin absolute URLs rather than being concatenated with the configured content origin. Relative URLs in embed mode without a configured origin produce a development warning and fall back to browser resolution.

[View the Chat Navigation Resolution implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/chat-nav-resolution.ts)

#### Navigation Execution

`execute-navigation.ts` is the single execution primitive. It supports both click-driven and imperative callers:

- `executeNavigation` handles anchor-like events and returns whether the event was handled.
- `executeNavigationImperative` handles buttons, rows, and post-action redirects.
- `executeNewTabNavigation` performs the one supported new-tab operation.

The click path deliberately allows modifier and non-primary clicks to remain browser-native. This preserves expected behavior for command-click, control-click, middle-click, and context-menu workflows. For a normal primary click, the executor applies `navLinkTarget`, handles same-page hash navigation, calls the host's `runtime.navigation.navigate` when available, and falls back to `window.location.assign`.

The executor also distinguishes foreign absolute URLs from same-origin absolute URLs. Foreign URLs remain whole when sent to the browser; same-origin URLs may be reduced to paths for soft navigation.

[View the Navigation Execution implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/execute-navigation.ts)

### Chip Styling

`chip-styles.ts` centralizes the visual token shared by citation chips, inline entity-card pills, search-result rows, and card tracking rows.

`ChipClassOptions` has three dimensions:

- `tone`: `primary` for chips that are sentence content, or `secondary` for citation and metadata chips.
- `density`: `chip`, `list-row`, or `card-row`.
- `extra`: Optional caller-supplied classes.

`chatChipClass` applies the shared border, hover, accent, alignment, and transition behavior. The `card-row` density removes the frame so the tracking strip sits directly beneath a card while retaining the same visual family.

[View the Chip Styles implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/chip-styles.ts)

## Architecture And Data Flow

The module follows a pipeline: protocol data becomes a normalized source row, the row becomes a CTA, the CTA becomes a record destination, and the destination is finally executed through the runtime or browser.

```mermaid
flowchart LR
    Protocol["Chat protocol parts"] --> CitationSplit["Citation splitting"]
    CitationSplit --> SourceRow["SourceRowInput"]
    CardRef["ChatRef and fetched item"] --> SourceRow
    SourceRow --> CTA["resolveSourceRowCTA"]
    CTA --> SafeURL["Safe href and ChatRef"]
    CTA --> Destination["resolveRecordDestination"]
    Destination --> LinkPolicy["navLinkTarget"]
    LinkPolicy --> Anchor["Anchor attributes"]
    LinkPolicy --> Executor["executeNavigation"]
    Executor --> Host["Host navigation"]
    Executor --> Browser["Browser navigation"]
```

### Source Row Resolution Flow

```mermaid
flowchart TD
    Row["Source row input"] --> RepoCheck{{"sourceRepo present?"}}
    RepoCheck -->|"Yes"| Repo["Use sourceRepo"]
    RepoCheck -->|"No"| ReverseMap{{"Reverse map available?"}}
    ReverseMap -->|"Yes"| DerivedRepo["Derive sourceRepo from documentType"]
    ReverseMap -->|"No"| DefaultIcon["Use FileText icon"]
    Repo --> Icon["Resolve icon and label"]
    DerivedRepo --> Icon
    DefaultIcon --> URL["Resolve URL"]
    Icon --> URL
    URL --> Safe["Apply safeHref"]
    Safe --> Ask{{"id and documentType present?"}}
    Ask -->|"Yes"| ChatRef["Build Ask ChatRef"]
    Ask -->|"No"| NoChatRef["No ChatRef"]
    ChatRef --> Result["Return SourceRowCTA"]
    NoChatRef --> Result
```

### Record Navigation Flow

```mermaid
flowchart TD
    Record["Record destination request"] --> ServerURL["Read ref URL or fetched item URL"]
    ServerURL --> RowShape["Build normalized source row"]
    RowShape --> CTAResolve["Resolve source CTA"]
    CTAResolve --> HasURL{{"Openable href?"}}
    HasURL -->|"No"| Static["Static record with optional Ask"]
    HasURL -->|"Yes"| RuntimeDecision["Apply runtime navigation policy"]
    RuntimeDecision --> OwnPage{{"Host owns page?"}}
    OwnPage -->|"Yes"| SameTab["Host route in current tab"]
    OwnPage -->|"No"| EmbedMode{{"Embed mode?"}}
    EmbedMode -->|"Yes"| ExternalTab["Resolve absolute content URL and open externally"]
    EmbedMode -->|"No"| PlatformRule["Apply platform and origin rule"]
    PlatformRule --> TabResult["Same-tab or new-tab target"]
    SameTab --> Execute["Execute navigation"]
    ExternalTab --> Execute
    TabResult --> Execute
```

## Component Interaction

The following interactions explain how the reusable functions cooperate without coupling the library to a particular host application.

```mermaid
sequenceDiagram
    participant Surface as "Chat surface"
    participant CTA as "Source CTA resolver"
    participant Composer as "Host URL composer"
    participant Policy as "Navigation policy"
    participant Executor as "Navigation executor"
    participant Host as "Host router or browser"
    Surface->>CTA: "Provide normalized row"
    CTA->>Composer: "Compose canonical content URL"
    Composer-->>CTA: "Return href and platform"
    CTA-->>Surface: "Return CTA and optional ChatRef"
    Surface->>Policy: "Resolve destination and tab"
    Policy-->>Surface: "Return href, path, and target"
    Surface->>Executor: "Execute primary or imperative navigation"
    Executor->>Host: "Navigate in app or open browser tab"
```

## Contracts And Invariants

### URL Ownership

The library does not invent record URLs. It uses the URL supplied by the server or fetched row, then optionally lets the host compose a URL for the canonical document type. This prevents each UI surface from creating a different route for the same record.

### Canonical Document Types

Record references are canonicalized before URL composition and citation comparison. A vocabulary alias is treated as the canonical type used by list URL construction and source grouping.

### Safe Destinations

Every resolved source URL is passed through `safeHref`. A missing or rejected URL becomes `null`, which means the record has no openable target. Callers must not replace this with an inferred URL.

### Stable Ask References

The Ask flow requires a non-empty identifier and a document type. When available, the generated `ChatRef` carries the source repository, title, resolved URL, target platform, and document-tree path.

### One Navigation Decision

`navLinkTarget` owns the new-tab and host-route decision. Callers should not independently combine embed mode, platform comparison, origin comparison, and explicit tab options.

### One Navigation Execution Path

`executeNavigation` and `executeNavigationImperative` own execution. Callers should not directly mix `window.open`, `window.location.assign`, host router calls, and embed-origin handling.

### Browser-Native Modifier Behavior

Modifier and non-primary clicks are intentionally not handled by the click primitive. The browser must retain control so users can open links in new tabs, new windows, or context menus normally.

### Host-Owned Routes

A relative route returned by the host's content composer is marked as `hostRoute`. It remains a host route instead of being treated as a hub-relative embed URL. The route can still be forced into a new tab by an explicit caller request.

## Security And Reliability Considerations

- **URL sanitization:** `safeHref` rejects dangerous URL schemes before values reach DOM links.
- **Protocol-relative URL defense:** `resolveExternalNavigation` treats `//host/path` as an absolute cross-origin address.
- **Referrer protection:** New-tab links use the shared `newTabFeatures` and `newTabRel` rules.
- **Popup compatibility:** Host external openers are called inline from user gestures.
- **Embed correctness:** Relative URLs are made absolute during render-time resolution so hover previews, copied links, modifier-clicks, and native browser paths use the content origin.
- **Foreign-origin correctness:** Foreign URLs are not stripped to local paths before browser navigation.
- **Hash navigation:** Same-page hash destinations use the shared same-page hash helper so soft navigation also triggers hash-bound behavior.
- **No side effects in resolvers:** CTA and destination resolvers are pure; browser APIs are isolated in navigation resolution and execution functions.

## Testing Guidance

Tests for this module should verify behavior rather than implementation details. Important cases include:

- A source repository resolves to its configured icon, while an unknown repository falls back to `FileText`.
- A document type can derive a repository through the host reverse map.
- Empty identifiers or document types disable Ask and produce no `ChatRef`.
- Unsafe external URLs resolve to `null`.
- A URL composer receives the canonical document type and receives the target platform supplied by the row.
- A fetched card URL is used when the reference has no URL.
- A document path survives conversion from a source row into a record destination.
- Cited rows retain reading order and are separated from uncited retrieved rows.
- Collection citations cite records of the collection type only when no individual record of that type was referenced.
- Embed-mode relative URLs resolve against `defaultContentOrigin`.
- Host-owned relative routes remain in the host in embed mode.
- Explicit tab choices override host-mode fallback rules.
- Modifier clicks remain unhandled by `executeNavigation`.
- Same-page hashes use the hash-navigation primitive.
- Foreign same-tab URLs retain their origin.
- A configured `openExternal` callback is invoked once rather than falling through to `window.open`.

## Usage Pattern

A host integration should provide a normalized row and runtime context rather than reimplementing source or link rules.

```typescript
const context = sourceRowCtxFromRuntime(runtime);
const destination = resolveRecordDestination(row, runtime);

if (destination.url) {
  executeNavigationImperative({
    runtime,
    href: destination.url,
    path: destination.path,
    targetPlatform: destination.targetPlatform,
    hostRoute: destination.hostRoute,
  });
}
```

The example uses the module's public contracts: the host supplies runtime behavior, while the library decides how to interpret the record and execute the destination. A UI may instead use `destination.cta` for the icon and Ask action, or use `buildAnchorProps` for native anchor behavior.

## Published Package Context

Navigation And Sources is part of the published `@flamingo-stack/openframe-frontend-core` package. The repository ecosystem records that the package is published by OpenFrame OSS Library and consumed by OpenFrame OSS Frontend. Because these utilities are public library contracts, changes to source-row shapes, `ChatRef` metadata, URL ownership, or navigation semantics should be treated as cross-repository changes.

## Summary

Navigation And Sources provides a single, reusable contract for source identity and record navigation across OpenFrame chat surfaces. It keeps source grouping, icon selection, safe URL handling, Ask references, host route composition, tab policy, embed behavior, and browser execution aligned. The result is that a record displayed as a citation, inline card, search result, or source chip follows the same destination and interaction rules.
