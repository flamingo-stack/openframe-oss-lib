# Dispatch And Navigation

The Dispatch And Navigation module is the chat entity-card dispatch layer in the OpenFrame frontend library. It converts a canonical `ChatRef` into a compact inline card, a record chip, a disclosure action, or a visible loading and failure state. It also centralizes destination resolution and click handling so cards, chips, source links, and menu actions navigate consistently.

The module is implemented in [`dispatch.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/dispatch.tsx). It belongs to the `frontend-core-components` library and sits beneath the chat entity-card area.

## Purpose And Responsibilities

Dispatch And Navigation has five closely related responsibilities:

- **Card dispatch:** Select a renderer from `CHAT_CARD_REGISTRY` using a record's `ChatRef.type`.
- **Data hydration:** Fetch full records for fetch-mode card types through `useChatCardItem`, while rendering ref-only types directly from the `ChatRef`.
- **Destination resolution:** Compute the canonical URL, target platform, document path, host-route classification, and new-tab decision once per record.
- **Navigation interception:** Route primary clicks through the chat runtime while preserving native anchor behavior for modifier clicks, external links, and copy or hover interactions.
- **Action consistency:** Give a card and its corresponding record chip the same “Ask Mingo” or “Display” action and the same contextual menu.

The design deliberately separates data resolution from presentation. Card components receive already-resolved destinations and render ordinary anchors, while `RecordNavWrap` applies runtime-specific navigation rules around those anchors.

## Architectural Position

The module is a child of the chat entity-card subsystem. It consumes shared chat runtime, record-action, destination, disclosure, source-icon, and presentation primitives. It is consumed by the chat shell and by record chips rendered inside messages and context items.

```mermaid
flowchart LR
    ChatShell["Chat shell"] --> Dispatch["Dispatch And Navigation"]
    MessageRenderer["Message renderer"] --> Dispatch
    RecordLinks["Record links and chips"] --> Dispatch
    Dispatch --> Registry["CHAT_CARD_REGISTRY"]
    Dispatch --> Destination["Destination resolution"]
    Dispatch --> Runtime["Chat runtime navigation"]
    Dispatch --> Cards["Compact entity cards"]
    Dispatch --> Disclosure["Video and content disclosure"]
    Registry --> Hydration["useChatCardItem"]
    Hydration --> PublicApis["Per-type public APIs"]
```

## Core Data Model

### Chat References

A `ChatRef` is the transport-level description of a record. Dispatch And Navigation uses it for the record type, identifier, title, preview, source, destination hints, target platform, metadata, and optional integration links. A ref may be sufficient to render a card, or it may identify an item that must be hydrated from an API.

The loader creates `hrefResolvedChatRef` by retaining the original ref and replacing its destination with the result of `resolveRecordDestination`. This prevents different surfaces from independently composing URLs.

### Hydrated Items

`ChatCardItem` is the permissive row shape used by fetch-mode renderers. It contains common fields such as `id`, `title`, `summary`, `description`, `url`, `status`, and image fields, plus optional fields for programs, campaigns, roadmap records, investor updates, videos, and related entities.

The index signature allows host-specific columns to pass through to host-provided builders. The dispatch layer does not treat every row as one database schema; each registry entry reads only the fields needed by its card type.

### Render Options And Host Extensions

`ChatCardRenderOptions` supplies the precomputed `isNewTab` value and `RecordMenuActions`. Its optional `extras` object provides host-only behavior without importing hub-specific code into the library:

- `programConfigs` supplies podcast, webinar, and event configurations.
- `buildProductReleaseCardProps` derives the richer product-release card props.
- `buildOgPlaceholderUrl` supplies branded image fallbacks.

When the host does not provide a required builder, the affected card either uses the library default or intentionally renders no derived host-only content so the shell can apply its fallback behavior.

## Dispatch Pipeline

Every record follows the same high-level pipeline. The registry determines whether the record needs hydration, the destination resolver computes navigation information, and the final renderer adds the appropriate card chrome and disclosure behavior.

```mermaid
flowchart TD
    Start["ChatRef arrives"] --> Lookup["Look up registry entry"]
    Lookup --> Known{{"Registered type?"}}
    Known -->|"No"| Empty["Render nothing"]
    Known -->|"Yes"| Destination["Resolve canonical destination"]
    Destination --> FetchMode{{"Fetch mode?"}}
    FetchMode -->|"No"| RefRender["Render from ChatRef"]
    FetchMode -->|"Yes"| Loading{{"Loading?"}}
    Loading -->|"Yes"| Skeleton["Render type skeleton"]
    Loading -->|"No"| Hydrate["Read hydrated item"]
    Hydrate --> Result{{"Item available?"}}
    Result -->|"No"| Failure["Render chip or visible failure card"]
    Result -->|"Yes"| Disclosure{{"Playable content?"}}
    Disclosure -->|"Yes"| CardAndPanel["Render card with disclosure"]
    Disclosure -->|"No"| Card["Render compact card"]
    RefRender --> Finish["Apply navigation and action chrome"]
    CardAndPanel --> Finish
    Card --> Finish
```

## Registry Design

`CHAT_CARD_REGISTRY` is the module's single source of truth for supported chat entity types. Each `ChatCardRegistryEntry` can define:

- `label`: human-readable type name used in failures and labels.
- `bareInline`: whether the card omits the source and discussion footer.
- `displayAction`: whether the contextual action is “Display” rather than “Ask Mingo”.
- `contentRefType`: the hydration key passed to `useChatCardItem`.
- `skeleton`: the loading presentation for the type.
- `disclosure`: a declared content kind, currently used for video-bearing records.
- `render`: the type-specific compact-card renderer.

The registry uses configuration maps and helper factories for families with common behavior. `registryEntries` expands configuration maps, while `refHydratedEntry` provides the common path for APIs that return `ChatRef`-shaped rows.

### Supported Card Families

The registry covers the following families and record types:

| Family | Examples | Data source pattern |
| --- | --- | --- |
| GitHub activity | Commits, pull requests, reviews | Ref-shaped per-object APIs |
| Messaging and support | Slack messages and HubSpot tickets | Ref-shaped or ticket APIs |
| Documents | Data-room docs, policies, markdown, design docs, FAQs | Ref-shaped or public list APIs |
| Product and marketing | Blog posts, case studies, releases, campaigns | Full public list rows |
| Programs | Podcasts, webinars, events | Program list APIs plus host configs |
| Planning | Roadmap items, delivery items, internal tasks | Planning and task APIs |
| People and product feeds | What I Shipped, How I Work, Squawkbox | Existing feed APIs |
| Financial records | KPIs, cap table, profit and loss, balance sheet, cash flow | Ref-shaped financial records |
| Platform entities | Tenants, vendors, website pages, code objects, prices | Ref-shaped entity APIs |
| Media and tombstones | Videos and deleted data | Ref-only, no hydration required |

The registry also exposes `chatCardLabel` for hosts and tests that need to read the library's labels without accessing the registry directly.

## Hydration And Display Data

### Ref-Hydrated Entries

`refHydratedEntry` is used when the API response already has the `ChatRef` shape. `fetchedItemDisplayRef` treats the fetched API row as the authoritative display layer and only carries destination-related values from the original ref when the row does not provide them.

This protects against stale or incomplete transport metadata. The row supplies the title, preview, and other display fields, while the resolved ref supplies the URL and target platform produced by the host's destination composer.

### Specialized Row Mappers

Some APIs return domain-specific rows rather than `ChatRef` objects:

- `fetchedFaqDisplayRef` maps `question`, `answer`, and `section` into a FAQ ref.
- `fetchedEmployeeEntryDisplayRef` combines an entry title, author, and summary into the display preview.
- `DesignDocChatCard` reads the nested design document and produces a visible failure card when it is missing.
- Entity cards use `ChatCardItem` fields to build compact descriptions, status pills, cover images, and fallback icons.

These mappers keep card components presentation-focused and prevent individual renderers from inventing alternative destination or display-data rules.

## Card Presentation Patterns

### Shared Entity Shell

`EntityMingoCard` provides the common `MingoInfoCard` shell for fetch-mode entities. It standardizes:

- Title and description rendering.
- Optional cover image and fallback icon.
- Status pill presentation.
- Resolved anchor attributes.
- Record menu groups and accessible menu labels.

Specialized renderers then compute only their type-specific metadata. For example, blog cards use a featured image and category or video status, programs use the shared program metadata formatter, and roadmap cards select a task glyph or contained integration logo.

### Ref-Only Cards

Ref-only entries render without a server fetch when the ref contains everything required. Examples include deleted-data tombstones and self-describing videos. Ref-shaped entities such as GitHub activity and Slack messages still use hydration when their registry entry declares a `contentRefType`.

### Loading And Failure States

Loading is explicit and type-aware. `ChatCardLoading` uses the registry skeleton and reserves a disclosure-action slot when necessary so the card's layout does not shift after hydration.

Hydration failures are intentionally loud:

- `Failed to load` represents a request or server failure.
- `Not loadable` represents a missing or unusable query configuration.
- `Not found` represents a successful request with no matching item.
- A missing item with a matching message source can degrade to a `RecordChip`, preserving a usable link for records from another platform.

## Destination Resolution

`useRecordDestination` is the single destination-resolution point for both cards and chips. It combines the known `ChatRef`, the fetched item when available, and the host's runtime to produce a `RecordLinkTarget`.

The result includes:

- `url`: the final href.
- `targetPlatform`: the destination platform used by navigation rules.
- `path`: an optional in-app document path.
- `hostRoute`: whether the URL is a route belonging to the host.
- `isNewTab`: whether the runtime requires a new tab.

The loader writes the resolved URL and platform back onto `finalChatRef`. It also stores a resolved document path in metadata for markdown and data-room navigation. This ensures that the card's anchor, card click handler, chip, menu row, and discussion action all refer to the same destination.

```mermaid
sequenceDiagram
    participant Ref as "ChatRef"
    participant Loader as "ChatCardLoader"
    participant Resolver as "resolveRecordDestination"
    participant Runtime as "Chat runtime"
    participant Card as "Card or chip"
    Ref->>Loader: "Provide type and id"
    Loader->>Resolver: "Pass ref and fetched row"
    Resolver->>Runtime: "Apply host and platform rules"
    Runtime-->>Resolver: "URL, path, route, tab decision"
    Resolver-->>Loader: "RecordLinkTarget"
    Loader->>Card: "Render resolved href and target"
```

## Navigation Interception

### RecordNavWrap

`RecordNavWrap` wraps the card's own anchor with a capture-phase click handler. For a primary click on an anchor inside the card, it calls `executeNavigation` with the already-resolved destination. If navigation is handled, it stops propagation and closes the chat panel for same-tab navigation.

The wrapper deliberately does not claim:

- Clicks without a destination.
- Clicks on buttons inside a card, such as voting controls or gallery controls.
- Clicks that did not occur inside the wrapper.
- Modifier or non-primary clicks that should retain browser behavior.

The card still renders a normal anchor. This preserves hover previews, copy-link behavior, keyboard navigation, and native modifier-click behavior even though primary clicks use runtime navigation.

### RecordAnchor

`RecordAnchor` is the shared anchor abstraction for citations, chips, search results, and other record surfaces. It derives `target` and `rel` through `newTabAnchorAttrs`, then places the anchor inside `RecordNavWrap` so the visible link and runtime click path agree.

### Record Chips

`RecordChip` supports three modes:

1. A loading chip when the record name is still being read.
2. A non-linked chip when no chat runtime is available.
3. A resolved or host-owned linked chip when a runtime exists.

`ResolvedRecordChip` obtains the source URL and calls `useRecordDestination`. `HostRecordChip` accepts a host-provided href and determines whether it is a relative host route. Both paths end in `RecordChipBox`, which uses the same `RecordAnchor` and menu-building logic as cards.

## Actions And Menus

### Discussion And Display Actions

`recordDiscussAction` chooses the action label and icon from the registry and supplied handlers. Most records expose “Ask Mingo”; onboarding guides can expose “Display” when the host provides `onDisplay` or a held action.

`recordMenuActions` combines that discussion or display action with the runtime's `navigation.opensTabs` setting. The same object is passed to cards and chips, preventing their action menus from drifting apart.

### Record Menu Groups

`recordMenuGroups` builds the contextual menu for a record:

1. The optional “Ask Mingo” or “Display” action.
2. An “Open Details” action using the record's resolved URL.
3. An optional trailing action for opening details in a new tab.
4. An external application link, such as “Open in ClickUp”, when the record provides one.

`recordMenuTerms` supplies record-specific labels and icons for HubSpot tickets, the trust center, internal tasks, roadmap items, and delivery items. The menu is intentionally assembled in one place so cards and chips use identical wording and behavior.

## Video And Disclosure Flow

The module handles two kinds of video behavior.

### Self-Describing Videos

A `video` ref can contain a self-describing identifier. `decodeVideoMarkerId` supports:

- A `mux-` marker that becomes a fixed Mux stream URL.
- An `mp4-` marker containing a base64url-encoded HTTPS URL.
- An 11-character YouTube identifier.

Prefix checks occur before the YouTube pattern so a Mux marker cannot be misclassified. MP4 URLs are restricted to HTTPS. Unsupported or malformed identifiers fall back to the normal loader rather than reaching a player with untrusted data.

### Hydrated Video Disclosures

For fetched records, `ChatCardLoader` derives a disclosure kind from the registry or the fetched item. `CardWithDisclosure` reserves the action slot and renders the content panel below the compact card only when the user requests it. This keeps card height stable and avoids returning a block-card sentinel from an asynchronous fetch path.

The video-bearing families include case studies, customer interviews, product releases, podcasts, webinars, investor updates, and onboarding guides when their data contains playable media.

```mermaid
flowchart TD
    Record["Fetched record"] --> Media["Inspect video metadata"]
    Media --> HasMedia{{"Playable content?"}}
    HasMedia -->|"No"| Compact["Compact entity card"]
    HasMedia -->|"Yes"| Reserve["Reserve disclosure action"]
    Reserve --> User["User selects Watch video"]
    User --> Panel["Render video panel below card"]
    SelfVideo["Self-describing video ref"] --> Decode["Decode safe marker"]
    Decode --> Valid{{"Valid marker?"}}
    Valid -->|"No"| TextFallback["Loader fallback"]
    Valid -->|"Yes"| Inline["Inline video disclosure"]
```

## Security And Reliability Controls

The module contains several defensive boundaries:

- MP4 marker decoding accepts only HTTPS URLs.
- External media is passed through `ExternalMediaNotice` when it is not hosted by an approved app media origin.
- Card buttons are excluded from outer navigation interception.
- Missing records do not silently disappear; they become a source-preserving chip or a visible failure card.
- Unknown registry types return no card rather than guessing a renderer.
- Source labels avoid falsely identifying documents as data-room content when provenance is absent.
- Fetched display fields come from the API row, while the destination is resolved through the established host composer.

## Extension Workflow

To add a new chat-inline card type:

1. Implement the compact `size='sm'` presentation branch and its skeleton in the relevant card component.
2. Add one registry entry, or add one configuration entry when the type belongs to an existing family.
3. Set `contentRefType` when the type has a list or entity endpoint.
4. Add `disclosure` only when the type can expose a supported content panel.
5. Use `EntityMingoCard`, `GlyphChatCard`, or `refHydratedEntry` when the new type matches an existing pattern.
6. Ensure the destination resolver and source-icon mappings know the type before relying on its card or chip.
7. Verify that the type's loading, not-found, error, menu, new-tab, and modifier-click paths remain consistent with existing entries.

The registry comment establishes the expected addition pattern: implement presentation, add a registry entry, and keep host-only concerns in `ChatCardDispatchExtras` rather than importing host modules into the library.

## Operational Invariants

Maintainers should preserve these invariants when changing the module:

- `CHAT_CARD_REGISTRY` remains the only dispatch table.
- `useRecordDestination` remains the only destination-resolution path for cards and resolved chips.
- The `isNewTab` value used by an anchor must be the same value used by `RecordNavWrap` for panel-closing behavior.
- Card and chip menus must be built with the same `recordMenuGroups` and `recordMenuActions` helpers.
- Fetch-mode cards must retain a type-specific skeleton and a visible failure state.
- Ref-only records must not acquire a speculative fetch endpoint.
- Card renderers should consume resolved URLs rather than composing URLs independently.
- Buttons inside cards must remain usable without triggering record navigation.
- External media must not bypass the HTTPS and approved-origin checks.

## Related Module Context

The module is part of the `frontend-core-components` package and collaborates with the surrounding chat entity-card, chat runtime, record-action, disclosure, and navigation utilities. The module tree identifies those neighboring areas, but this document links only to the verified implementation source to avoid introducing references to documentation files that may not exist.

## Source Reference

- [Dispatch And Navigation implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/dispatch.tsx)
