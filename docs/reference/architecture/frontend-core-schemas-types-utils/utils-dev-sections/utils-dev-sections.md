# Utils Dev Sections

The Utils Dev Sections module is the canonical metadata registry for OpenFrame development-center surfaces. It gives the homepage navigator and destination pages one shared description of each section, including its route, icon, copy, synchronization behavior, search configuration, and filter options.

The module is implemented in `openframe-frontend-core/src/utils/dev-sections/openframe-dev-sections.ts`. It is a TypeScript utility module with one public section contract, three reusable option sets, a five-entry registry, and a derived key type.

## Purpose And Scope

Utils Dev Sections prevents section-specific configuration from being duplicated across navigator cards, hero headers, search controls, filter controls, and list pages. A new development-center section can be added by extending the registry rather than editing each consuming page independently.

The registry currently describes these surfaces:

| Registry Key | Route | Surface | Mirrored Records | Search | Filter |
| --- | --- | --- | --- | --- | --- |
| `roadmap` | `/roadmap` | Development Roadmap | Yes | Yes | Status |
| `delivery` | `/bug-fixes-and-enhancements` | Bug-fixes & Enhancements | Yes | Yes | Type |
| `releases` | `/releases` | Product Releases | No | Yes | Status |
| `onboarding` | `/onboarding-guides` | Onboarding Guides | No | Host-provided | Host-provided |
| `tickets` | `/tickets` | Help Center | Yes | Yes | Status |

The module does not render components, fetch records, or own page-specific search implementations. It supplies stable metadata to those consumers.

## Architecture Overview

```mermaid
flowchart TD
    Registry["OPENFRAME_DEV_SECTIONS registry"] --> Navigator["Homepage navigator"]
    Registry --> Page["Destination page"]
    Registry --> Hero["Section hero"]
    Registry --> Search["Search control"]
    Registry --> Filter["Filter control"]
    Registry --> Sync["Mirrored-record sync state"]
    ParamKeys["DEV_SECTION_PARAM_KEYS"] --> Search
    ParamKeys --> Filter
    ReleaseOptions["releaseStatusOptions"] --> Filter
    Icons["lucide-react icon components"] --> Registry
```

The registry is the integration boundary between shared page chrome and individual development-center surfaces. Consumers should treat the metadata as declarative: route and copy come from the registry, while data loading and rendering remain in the host application.

## Core Contract

`OpenframeDevSection` defines the shape every registry entry must satisfy.

### Navigation Metadata

- `href` is the route used by the navigator card and internal cross-links.
- `icon` is a `LucideIcon` component reference.
- `navigator.title` and `navigator.description` provide compact homepage card content.
- `hero.title` and `hero.description` provide the longer destination-page introduction.

The icon is stored as a component reference. The module does not render it while being imported, which keeps the utility safe for server bundles that consume metadata during route or page setup.

### Record Synchronization

`mirrored` indicates whether a section's records originate in another system and are synchronized into the application.

- `true` is used by the roadmap, delivery, and ticket surfaces. A host can use this flag to show a synchronization line while records are loading or after they load.
- `false` is used by releases and onboarding guides. These records are authored by the host, so no mirrored-record status should be shown.

This flag describes presentation behavior; it does not perform synchronization or identify a particular backend provider.

### Search Configuration

A searchable section has a `search` object with:

- `placeholder`, the text displayed in the search input.
- `paramKey`, the URL parameter written by the search control and read by the list.
- `clearParamKeys`, an optional readonly list of linked parameters to remove when the search is cleared.

A section with no shared local search sets `search` to `null`. Onboarding uses this form because its host supplies a RAG-backed document search rather than the local text-filter behavior used by the other sections.

### Filter Configuration

A filterable section has a `filter` object with:

- `label`, the visible label for the filter row.
- `paramKey`, the URL parameter written by the pills and read by the list.
- `defaultValue`, the value representing no active filter.
- `options`, a readonly list of `{ value, label }` choices.

When the default option is selected, consumers can remove the parameter instead of writing the default value. A section with host-owned controls sets `filter` to `null`.

## Option Sets

The module exports three readonly option sets. `as const` preserves literal values and readonly tuple typing across the registry boundary.

### Roadmap Status Options

`ROADMAP_STATUS_OPTIONS` exposes:

- `all` — All
- `completed` — Completed
- `in_progress` — In Progress

The roadmap filter uses the shared status parameter from `DEV_SECTION_PARAM_KEYS`.

### Delivery Task Type Options

`DELIVERY_TASK_TYPE_OPTIONS` exposes:

- `all` — All
- `Bug` — Bug-fix
- `Request` — Enhancement

The `Bug` and `Request` values represent ClickUp custom item labels. The user-facing labels intentionally present those values as Bug-fix and Enhancement.

### Ticket Status Options

`TICKET_STATUS_OPTIONS` exposes:

- `all` — All
- `open` — Open
- `closed` — Closed

The wire values are lowercase because the ticket search route accepts lowercase status values and normalizes and allowlists them before passing them to ticket lookup.

Release filtering is supplied by the imported `releaseStatusOptions` type and option set rather than being duplicated locally.

## Registry Entries

### Roadmap

The roadmap entry describes the public development roadmap. It is mirrored, uses the map icon, searches with `Search roadmap items...`, and filters by roadmap status. Its hero copy presents planned, in-flight, and community-voted work.

### Delivery

The delivery entry represents Bug-fixes & Enhancements. It is mirrored, uses the wrench icon, searches with `Search tasks...`, and filters by task type. Its filter distinguishes ClickUp bug items from enhancement requests.

### Releases

The releases entry represents Product Releases. It is not mirrored, uses the rocket icon, searches with `Search releases...`, and filters by release status. Release status choices come from the shared type definitions imported from the frontend core types barrel.

### Onboarding

The onboarding entry represents Onboarding Guides and exists primarily for the homepage navigator. It is not mirrored, uses the graduation-cap icon, and has no shared search or filter configuration.

The host owns the `/onboarding-guides` page through `OnboardingGuidesCatalogView`. Its document search and dynamic section pills are injected through host controls, so a generic consumer of the shared development-section page must skip this entry unless it also hosts that route.

### Tickets

The tickets entry represents the Help Center. It is mirrored, uses the life-buoy icon, searches with `Search your tickets...`, and filters by ticket status.

Its search configuration declares `TICKET_OPEN_PARAM` in `clearParamKeys`. Chat-card deep links can provide both a ticket identifier and a search value. Clearing the search must therefore clear the linked ticket parameter as well, preventing a stale drawer or ticket context from remaining active.

## Request And Data Flow

The registry does not issue requests. It defines the URL contract that page-level controls and list loaders share.

```mermaid
sequenceDiagram
    participant User
    participant Control as "Section controls"
    participant URL as "URL search parameters"
    participant List as "Section list"
    participant Source as "Section data source"

    User->>Control: Enter text or select a filter
    Control->>URL: Write configured paramKey
    URL-->>List: Provide search and filter state
    List->>Source: Fetch or query records
    Source-->>List: Return matching records
    List-->>User: Render filtered section
    User->>Control: Clear search
    Control->>URL: Remove search and clearParamKeys
```

The route-specific data source is outside this module. The registry only ensures that controls and lists agree on parameter names and default values.

## Host Integration Rules

A consumer integrating a shared development-center page should follow these rules:

1. Select the entry by `OpenframeDevSectionKey` or by a validated registry key.
2. Use `href`, navigator copy, and hero copy directly rather than recreating them.
3. Render the configured icon as a component reference; do not call it during module initialization.
4. Render the shared search control only when `search` is not `null`.
5. Remove every key in `clearParamKeys` when a search commit becomes empty.
6. Render the shared filter row only when `filter` is not `null`.
7. Treat `defaultValue` as the no-filter state and remove the URL parameter when appropriate.
8. Use `mirrored` to decide whether synchronized-record messaging is applicable.
9. Skip onboarding in generic `DevSectionView` consumers unless the host implements its custom route and controls.

## Type Safety And Extension

The registry is declared with `as const satisfies Record<string, OpenframeDevSection>`. This combination provides two guarantees:

- `satisfies` checks that every entry conforms to the contract without widening away useful literal values.
- `as const` preserves literal routes, labels, option values, and readonly nested structures for consumers.

`OpenframeDevSectionKey` is derived as `keyof typeof OPENFRAME_DEV_SECTIONS`, so consumers can use the exact set of registry keys without maintaining a second union manually.

### Adding A Section

To add a fifth shared development-center surface:

1. Add or import its icon component.
2. Add any section-specific option set near the existing option sets.
3. Add one registry entry with route, copy, mirror behavior, search configuration, and filter configuration.
4. Set `search` or `filter` to `null` when the host owns those controls.
5. Add companion-parameter cleanup to `clearParamKeys` when deep links couple search with another URL parameter.
6. Confirm that the page host supports the route and the declared control behavior.

A host-owned page should not be forced into the shared search or filter contract merely to appear in the navigator. The onboarding entry demonstrates the intended extension point.

## Dependency Boundaries

The module has four small dependency boundaries:

| Dependency | Role |
| --- | --- |
| `lucide-react` | Supplies icon component references for registry entries. |
| Frontend core types | Supplies the release-status option set used by Product Releases. |
| `dev-section-param-keys` | Supplies shared URL parameter names and the ticket-open companion parameter. |
| Page hosts and list views | Consume the registry to render controls, copy, routes, and synchronized-record states. |

The module does not depend on a database client, network transport, React state, or a specific list implementation. This keeps the metadata reusable in server-side route metadata and client-side navigation surfaces.

## Operational Considerations

### URL State Is Part Of The Contract

Changing a `paramKey` can break links, browser history behavior, list loaders, and chat-card deep links. Parameter changes should be treated as an API-compatible change and coordinated with every consumer of the affected section.

### Mirroring Is Presentation Metadata

The `mirrored` field does not prove that a source is currently available or that synchronization succeeded. It tells the host which loading and loaded states may display source synchronization messaging.

### Onboarding Is Intentionally Asymmetric

Onboarding differs from the other entries by design. Its null search and filter values do not indicate missing configuration; they identify a custom host-owned experience with dynamic controls.

### Server-Bundle Safety

The module imports Lucide icon functions as values but does not render them at import time. This allows server-bundle consumers to import the registry safely. Any future module-level code should preserve that property and avoid browser-only execution during initialization.

## Summary

Utils Dev Sections is the single source of truth for OpenFrame development-center section metadata. Its typed registry coordinates homepage navigation, destination-page presentation, URL-driven search and filtering, mirrored-record messaging, and exceptional host-owned experiences. The design keeps page implementations focused on rendering and data access while making section additions localized, type-checked, and consistent across the application.
