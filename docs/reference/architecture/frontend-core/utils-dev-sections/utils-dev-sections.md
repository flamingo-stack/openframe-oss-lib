# Utils Dev Sections

The Utils Dev Sections module is the canonical metadata registry for OpenFrame's developer-center surfaces. It defines the shared presentation, routing, URL state, search, and filtering configuration used by the homepage navigator and destination pages for the roadmap, delivery updates, releases, onboarding guides, and support tickets.

The module is intentionally configuration-first: adding or changing a developer-center section is normally a single registry edit rather than a coordinated change across multiple page components.

## Purpose And Scope

Utils Dev Sections provides one typed source of truth for:

- Section routes and icons.
- Short homepage navigator copy.
- Longer destination-page hero copy.
- Whether records are mirrored from an external system.
- Search input placeholders and URL parameter names.
- Filter labels, URL parameter names, defaults, and options.
- Special behavior for sections whose controls are supplied by their host page.

The module does not fetch records, render controls, perform navigation, or implement the underlying roadmap, delivery, release, onboarding, or ticket views. Those responsibilities belong to the consuming page and data components. This module supplies the contract those consumers use to remain consistent.

## Module Location And Public Surface

The implementation is located at [`openframe-dev-sections.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/dev-sections/openframe-dev-sections.ts).

Its public surface contains:

| Export | Role |
| --- | --- |
| `OpenframeDevSection` | Structural contract for one section's metadata. |
| `ROADMAP_STATUS_OPTIONS` | Static roadmap status choices: all, completed, and in progress. |
| `DELIVERY_TASK_TYPE_OPTIONS` | Static delivery choices: all, bug-fix, and enhancement. |
| `TICKET_STATUS_OPTIONS` | Static help-center choices: all, open, and closed. |
| `OPENFRAME_DEV_SECTIONS` | Registry containing the five supported developer-center sections. |
| `OpenframeDevSectionKey` | Union of registry keys inferred from `OPENFRAME_DEV_SECTIONS`. |

The registry uses `as const satisfies Record<string, OpenframeDevSection>`. This preserves literal values and readonly option tuples while checking that every entry conforms to the shared interface.

## Architecture Overview

The module sits between page-level consumers and the shared URL and domain configuration used by those pages. Icons come from `lucide-react`; release filter choices come from the shared types barrel; and common URL parameter names come from the sibling `dev-section-param-keys` utility.

```mermaid
flowchart TD
    ConsumerPages["Developer-center page consumers"] --> Registry["OPENFRAME_DEV_SECTIONS"]
    Registry --> Navigator["Homepage navigator cards"]
    Registry --> Hero["Destination-page hero"]
    Registry --> Search["Search controls and URL state"]
    Registry --> Filters["Filter controls and URL state"]
    Registry --> SectionViews["Shared section-page chrome"]
    Icons["lucide-react icons"] --> Registry
    ParamKeys["Shared developer-section parameter keys"] --> Registry
    ReleaseTypes["Release status options"] --> Registry
```

## Section Registry

`OPENFRAME_DEV_SECTIONS` contains five entries. Each entry uses a stable key for programmatic lookup and an `href` for user-facing navigation.

| Key | Route | Icon | Mirrored | Search | Filter |
| --- | --- | --- | --- | --- | --- |
| `roadmap` | `/roadmap` | `MapIcon` | Yes | Roadmap items | Status |
| `delivery` | `/bug-fixes-and-enhancements` | `Wrench` | Yes | Tasks | Type |
| `releases` | `/releases` | `Rocket` | No | Releases | Status |
| `onboarding` | `/onboarding-guides` | `GraduationCap` | No | Host-provided | Host-provided |
| `tickets` | `/tickets` | `LifeBuoy` | No | Tickets | Status |

The `mirrored` value describes how the page communicates record synchronization. Roadmap and delivery records are mirrored from ClickUp. Releases and onboarding guides are authored by the host. Tickets are sourced from HubSpot, but the ticket page does not present the records as synchronized, so its registry entry remains `false`.

## Metadata Contract

### Routing And Identity

- `href` is the canonical route used by navigator cards and internal cross-link composition.
- The registry key, represented by `OpenframeDevSectionKey`, provides a type-safe identity for code that selects a section.
- `icon` stores a `LucideIcon` component reference. The module imports icon functions but does not render them while the module is loaded, which keeps the utility safe for server bundles.

### Navigator And Hero Copy

Each section has two copy surfaces:

- `navigator.title` and `navigator.description` provide concise homepage-card text.
- `hero.title` and `hero.description` provide the longer destination-page introduction.

Keeping both forms in the registry prevents the homepage and destination page from drifting apart when a section is renamed or repositioned.

### Synchronization State

The `mirrored` flag is consumed by page infrastructure that can show a synchronization line while externally mirrored records are loading or loaded. It is not a data-source adapter and does not itself invoke synchronization.

A particularly important distinction is the `tickets` entry: the records originate in HubSpot, but the Help Center list does not state that relationship in its page UI. Therefore, `tickets.mirrored` is deliberately `false`.

### Search Configuration

A searchable section supplies a `search` object with:

- `placeholder`: text shown inside the search input.
- `paramKey`: URL parameter written by the input and read by the list.
- `clearParamKeys`: optional companion parameters removed when the search is cleared.

A `null` search value means the host page owns search behavior rather than using the shared local text-search control.

### Filter Configuration

A filterable section supplies a `filter` object with:

- `label`: text displayed next to the filter controls.
- `paramKey`: URL parameter written by the pills and read by the list.
- `defaultValue`: value representing no active filter.
- `options`: readonly value-label pairs used to render the filter choices.

The default option is represented by removing the parameter rather than writing a redundant `all` value. The explicit `defaultValue` makes that behavior stable even if the option order changes later.

## Section Details

### Roadmap

The roadmap section represents the public development plan.

- Route: `/roadmap`.
- Icon: `MapIcon`.
- Records: mirrored.
- Search placeholder: `Search roadmap items...`.
- Filter: `Status`.
- Status values: `all`, `completed`, and `in_progress`.
- Navigator message: upcoming work and community voting.
- Hero message: work in flight, planned work, and community-voted work.

The roadmap filter values are wire-level values and should not be replaced with display labels when constructing requests or URL state.

### Delivery

The delivery section represents shipped fixes and improvements, including work still in progress.

- Route: `/bug-fixes-and-enhancements`.
- Icon: `Wrench`.
- Records: mirrored from ClickUp.
- Search placeholder: `Search tasks...`.
- Filter: `Type`.
- Type values: `all`, `Bug`, and `Request`.

`Bug` and `Request` correspond to ClickUp custom item types. The UI labels intentionally present them as `Bug-fix` and `Enhancement`.

### Releases

The releases section presents product versions and release notes.

- Route: `/releases`.
- Icon: `Rocket`.
- Records: authored by the host.
- Search placeholder: `Search releases...`.
- Filter: `Status`.
- Options: imported from `releaseStatusOptions` in the shared types surface.

Because the release options are imported rather than duplicated, the release registry stays aligned with the release domain model. The exact option set is therefore owned by that imported definition.

### Onboarding

The onboarding entry exists to drive the homepage navigator card and identify the onboarding destination.

- Route: `/onboarding-guides`.
- Icon: `GraduationCap`.
- Records: authored by the host.
- Search: `null`.
- Filter: `null`.

This is an intentional exception. The onboarding route is owned by `OnboardingGuidesCatalogView`, not the shared `DevSectionView` chrome. Its search is RAG-backed through `useRecordSearch`, and its section pills are dynamic rather than the static options used by the other surfaces. Hosts that do not provide the onboarding route should exclude this entry, for example by checking its `href` before iterating the registry.

### Tickets

The tickets section provides the Help Center experience.

- Route: `/tickets`.
- Icon: `LifeBuoy`.
- Records: sourced from HubSpot, but not displayed as mirrored by the page.
- Search placeholder: `Search your tickets...`.
- Filter: `Status`.
- Status values: `all`, `open`, and `closed`.

Ticket status values are lowercase wire values. They match the accepted status values of the ticket-search route after that route normalizes and allowlists the request value.

The ticket search configuration also declares `TICKET_OPEN_PARAM` in `clearParamKeys`. Chat-card deep links can supply both a search value and a ticket drawer parameter. Clearing the search must remove both values so the page does not retain a stale ticket context.

## URL State And Control Flow

Search and filter controls use the registry to translate user interactions into URL state. The registry does not own browser history or request execution; it supplies the parameter names and values that the consuming view interprets.

```mermaid
sequenceDiagram
    participant User as User
    participant View as Section View
    participant Registry as Dev Section Registry
    participant Url as URL State
    participant List as Section List

    User->>View: Enter search or choose filter
    View->>Registry: Read search or filter metadata
    Registry-->>View: Return parameter key and options
    View->>Url: Write or remove query parameter
    Url-->>View: Provide current section state
    View->>List: Fetch records using normalized state
    List-->>View: Return filtered records
    View-->>User: Render results and active controls
```

When a search is committed as empty, the consumer should remove the configured search parameter and any `clearParamKeys`. When a filter returns to `defaultValue`, the consumer should remove the filter parameter instead of encoding an active filter.

## Data And Configuration Flow

The registry combines local presentation metadata with shared domain choices and parameter constants.

```mermaid
flowchart LR
    LocalOptions["Local status and type options"] --> Registry["OPENFRAME_DEV_SECTIONS"]
    ReleaseOptions["Shared release status options"] --> Registry
    ParamConstants["DEV_SECTION_PARAM_KEYS and TICKET_OPEN_PARAM"] --> Registry
    IconReferences["Lucide icon references"] --> Registry
    Registry --> Card["Navigator card"]
    Registry --> Page["Destination page"]
    Registry --> QueryState["Query-string state"]
    QueryState --> DataRequest["Section data request"]
```

This arrangement keeps values that must stay synchronized close together while allowing domain-owned values, such as release statuses, to remain in their existing shared module.

## Extension Workflow

To add a sixth developer-center section:

1. Add any section-specific option tuple near the existing option constants.
2. Add a new entry to `OPENFRAME_DEV_SECTIONS`.
3. Provide `href`, icon, navigator copy, hero copy, `mirrored`, and either shared or host-owned search and filter configuration.
4. Add or reuse parameter keys through the shared parameter-key utility rather than inventing inconsistent URL names.
5. Decide explicitly whether an empty search must clear companion parameters.
6. Ensure the host page actually supports the configured controls and route.
7. Update consumers only where the new route requires behavior outside the shared contract.

Do not add a fifth-style special case to every page. The design goal is that ordinary sections require one registry edit, while host-owned sections explicitly use `null` controls and their own page-level slots.

## Compatibility And Safety Invariants

- Registry keys and routes should remain stable because navigator cards and internal links depend on them.
- Query parameter values are contracts with list readers and backend routes; display labels must not replace wire values.
- `defaultValue` must continue to describe the no-filter state.
- `onboarding` must not be passed to a shared section view that assumes non-null search and filter controls.
- Ticket deep-link clearing must remove both the search parameter and `TICKET_OPEN_PARAM`.
- Icon imports must remain references only at module load time; rendering belongs to consuming components.
- Option arrays should remain readonly so consumers cannot mutate shared configuration.
- Release options should continue to come from the shared release type surface rather than being silently forked here.

## Integration Boundaries

Utils Dev Sections is a frontend-core utility consumed by developer-center navigation and page chrome. Its immediate boundaries are:

| Boundary | Responsibility |
| --- | --- |
| Homepage navigator | Reads route, icon, and concise copy. |
| Shared developer-section page | Reads hero, search, filter, and synchronization metadata. |
| Onboarding host view | Owns RAG search and dynamic pills instead of shared controls. |
| Ticket and chat-card integration | Uses search state and clears linked ticket-opening state together. |
| Shared URL parameter utility | Supplies canonical parameter names. |
| Shared release types | Supplies release-specific status options. |
| Data and list layers | Interpret URL state and retrieve records. |

## Testing And Maintenance Considerations

Tests or reviews for changes to this module should verify both the data shape and the user-visible contracts:

- Every registry entry has a valid route, icon, navigator block, hero block, and synchronization flag.
- Searchable sections expose the expected placeholder and parameter key.
- Filterable sections expose a default value that exists among their options.
- The default option is removed from URL state rather than serialized as an active filter.
- Roadmap, delivery, and ticket values preserve their exact wire spelling and casing.
- Onboarding remains compatible with its host-owned control strategy.
- Clearing a ticket search also clears the linked ticket-opening parameter.
- Changing copy or routes updates both navigator and destination-page expectations.

## Summary

Utils Dev Sections is the metadata contract for OpenFrame's developer-center surfaces. `OPENFRAME_DEV_SECTIONS` centralizes navigation identity, copy, synchronization semantics, search behavior, and filter behavior for five sections while preserving deliberate exceptions for onboarding and ticket deep links. Its type-safe readonly registry lets page consumers share consistent behavior without coupling this utility to rendering, data fetching, or route-specific business logic.
