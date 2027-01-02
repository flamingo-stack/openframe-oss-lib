# Dispatch and Registry

The Dispatch and Registry sub-module is the orchestration layer for Chat Entity Cards. It converts a `ChatRef` into the appropriate card without allowing individual card components to make independent decisions about routes, fetches, or chat actions.

## Registry Model

`CHAT_CARD_REGISTRY` maps each document type to a `ChatCardRegistryEntry`. An entry may define:

- `label`, the human-readable fallback and error-card name.
- `contentRefType`, the hydration type used by `useChatCardItem`.
- `skeleton`, the loading representation.
- `bareInline`, which omits the discuss/provenance wrapper.
- `displayAction`, which changes the contextual action from `Ask Mingo` to `Display`.
- `disclosure`, an optional media capability.
- `render`, the type-specific card renderer.

Registry helpers reduce drift across families. `refHydratedEntry` handles ChatRef-shaped API rows, while configuration maps expand GitHub, financial, program, roadmap, and glyph card families.

## Loader Lifecycle

```mermaid
flowchart TD
    Start["ChatRef arrives"] --> Lookup["Look up registry entry"]
    Lookup --> Resolve["Resolve destination once"]
    Resolve --> Fetch["Fetch hydrated row when required"]
    Fetch --> Loading{{"Still loading?"}}
    Loading -->|"Yes"| Skeleton["Render type skeleton"]
    Loading -->|"No"| Present{{"Row available?"}}
    Present -->|"No"| Failure["Render source chip or failure card"]
    Present -->|"Yes"| Render["Render registered card"]
    Render --> Media{{"Disclosure available?"}}
    Media -->|"Yes"| Reserve["Reserve footer action"]
    Media -->|"No"| Complete["Finish card"]
    Reserve --> Complete
```

`useRecordDestination` calls the data hook in a stable order even for ref-only entries. It then computes the destination, source repository, target platform, optional document path, and new-tab decision. `ChatCardLoader` passes those values to the final reference and to `RecordNavWrap`.

## Failure Semantics

The loader intentionally fails loudly. A source-backed missing item can degrade to a `RecordChipBox`, allowing the user to follow the source-provided destination. Other outcomes render `CardLoadFailure` with one of `Failed to load`, `Not loadable`, or `Not found`. This distinguishes an API failure from an unregistered route and from an absent entity.

## Actions and Menus

`recordDiscussAction` creates the shared `Ask Mingo` or `Display` affordance. `recordMenuActions` adds the runtime's tab-opening policy, and `recordMenuGroups` builds the same menu for both a card and its sentence-level chip. Special menu terms cover HubSpot tickets, trust center records, ClickUp tasks, and mirrored roadmap work.

The result is one action model across cards and chips: a new action is added once to the dispatch layer rather than implemented separately by each visual component.

## Extension Checklist

1. Add the entity type and label to the registry.
2. Decide whether the reference is ref-only or requires hydration.
3. Add a stable skeleton for fetch-backed records.
4. Render through the existing destination and menu helpers.
5. Add disclosure metadata only when the record can expose playable content.
6. Keep host-specific URL and data composition in `ChatCardDispatchExtras` or the chat runtime.

## Source

[dispatch.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/dispatch.tsx)
