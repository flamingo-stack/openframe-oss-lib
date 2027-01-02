# Navigation and Loading

The Navigation and Loading sub-module provides the contracts that let cards work both inside a full chat runtime and in portable embeds. It covers anchor attributes, runtime navigation, record chips, generated placeholders, and stable loading behavior.

## Runtime-Aware Links

`useEntityCardLink` resolves target and `rel` from the chat runtime and target platform. Explicit target or relation props take precedence. A new-tab target receives a safe relation when one was not supplied. Without a runtime, the hook keeps same-tab behavior compatible with embed shims.

`useContentCardLink` combines host URL composition, `useEntityCardLink`, and `executeNavigation`. The visible anchor remains useful for previews and modifier clicks while the primary click follows runtime rules.

## Record Chips

`RecordChip` chooses among a runtime-free inline chip, a host-owned record chip, and a resolved record chip. In a chat runtime, resolved chips use the same destination and action menu as the corresponding entity card. This prevents the common failure where a chip opens correctly but its card uses a different URL or tab policy.

## Generated Covers

`useEntityCardPlaceholder` gives an explicit `placeholderUrl` priority, including an explicit `null`, over the runtime-derived generated cover. URL construction remains in the shared cover hook. This allows dispatch to pre-resolve a host-specific image while keeping standalone cards portable.

## Loading Stability

Loading scopes are not just visual placeholders. They are part of the layout contract:

- compact cards keep title, metadata, and trailing icon slots;
- ticket rows keep their fixed height and status slot;
- portrait cards keep media, title, and person zones;
- disclosure actions reserve their footer position before content is known;
- optional fields do not force every skeleton to pretend data exists.

```mermaid
flowchart TD
    Input["Card props or loading scope"] --> Scope{{"Loading?"}}
    Scope -->|"Yes"| StableSkeleton["Same frame and reserved slots"]
    Scope -->|"No"| LinkDecision["Resolve href, target, and rel"]
    LinkDecision --> Runtime{{"Chat runtime available?"}}
    Runtime -->|"Yes"| RuntimeNav["Runtime navigation and host route"]
    Runtime -->|"No"| BrowserNav["Embed-shim or browser navigation"]
    StableSkeleton --> Loaded["Replace data slots without moving frame"]
    RuntimeNav --> Loaded
    BrowserNav --> Loaded
```

## Source Files

- [use-entity-card-link.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/use-entity-card-link.ts)
- [use-content-card-link.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/use-content-card-link.ts)
- [record-chip.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/record-chip.tsx)
- [use-entity-card-placeholder.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/entity-cards/use-entity-card-placeholder.ts)
