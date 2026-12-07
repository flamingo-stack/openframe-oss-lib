# Related Content

## Overview

The Related Content module is a reusable React and TypeScript rail for displaying content references beside a host entity. It is implemented in the OpenFrame frontend core library and is designed for both first-party pages and third-party embeds.

The module separates three concerns:

- **Reference selection**: controlled references, server-backed suggestions, or author-scoped content.
- **Entity hydration**: one list request per visible content type and page.
- **Presentation**: a typed card registry, host-injected integrations, responsive grouping, links, pagination, and loading states.

The module is intentionally independent of React Query. It uses the library's `useSelfFetch` hook and deep card imports so an embedding application does not need to provide a `QueryClientProvider`.

## Module Structure

The module has two source files:

- [Card Registry](card-registry.md) — runtime-safe row decoding, card registration, skeleton pairing, and card-specific rendering context.
- [Section Runtime](section-runtime.md) — public section props, selection modes, fetching, grouping, pagination, navigation injection, and loading behavior.

The source components are part of the `@flamingo-stack/openframe-frontend-core` package, published by OpenFrame OSS Library. The module consumes shared content-reference types, content-group configuration, URL builders, navigation utilities, card components, and loading primitives from the same frontend core package.

## Architecture Overview

```mermaid
flowchart TD
    Host["Host Page"] --> Section["Related Content Section"]
    Section --> Mode{{"Selection Mode?"}}
    Mode -->|"Controlled refs"| Controlled["Use supplied ContentRef items"]
    Mode -->|"Entity scope"| Suggest["Fetch related-content suggestions"]
    Mode -->|"Author scope"| Author["Fetch authored content"]
    Controlled --> Group["Group refs by content type"]
    Suggest --> Group
    Author --> Group
    Group --> Page["Select one page per type"]
    Page --> List["Fetch type-specific list rows"]
    List --> Decode["Decode unknown rows"]
    Decode --> Registry["Related card registry"]
    Registry --> Cards["Sized content cards"]
    Cards --> Links["Host or default link provider"]
```

## Selection Modes

### Controlled Mode

When `contentRefs` is defined, including when it is an empty array, the section renders exactly those references and does not request suggestions. This mode is appropriate for curated rails such as an investor update or a page that already owns its ordering.

The client applies `excludeTypes` after receiving the references. The original reference order is preserved within each group.

### Suggestion Mode

When `contentRefs` is omitted and both `entityType` and `entityId` are present, the section requests suggestions from the related-content endpoint. The request can include:

- `count`, from `minResults`.
- `sameTypeCount`, from `sameTypeMinResults`.
- `types`, from `includeTypes`.
- `excludeTypes`, from `excludeTypes`.

The server controls the candidate set and policy gates. `includeTypes` is an allow-list request, not a way to bypass server-side eligibility rules. The returned `reason` metadata is retained in the response shape but is not rendered by this presentation module.

### Author Mode

When `authorId` is present and `contentRefs` is omitted, author mode takes precedence over entity suggestions. The section requests all published content authored by that profile, groups the results by type, and paginates each type independently. `includeTypes` and `excludeTypes` still apply.

### SSR-Hydrated Mode

`initialItems` can provide the result of a server-side suggestion request. The first client suggestion request is skipped when the supplied data is applicable. `initialRows` can additionally seed the first list page for each type, allowing the server-rendered cards to match the first client render without a second request per group.

## Request And Rendering Flow

```mermaid
sequenceDiagram
    participant Host as "Host page"
    participant Section as "Related content section"
    participant Suggestion as "Suggestion endpoint"
    participant List as "Type list endpoint"
    participant Registry as "Card registry"

    Host->>Section: Provide refs or entity scope
    Section->>Section: Apply include and exclude type rules
    alt Suggestion or author mode without hydrated refs
        Section->>Suggestion: GET related-content with scope and filters
        Suggestion-->>Section: ContentRef items with optional reasons
    else Controlled or hydrated mode
        Section->>Section: Use supplied references
    end
    Section->>Section: Group refs and order types
    loop Each visible type page
        Section->>List: GET rows for visible IDs
        List-->>Section: Unknown row collection
        Section->>Registry: Decode and render by type
        Registry-->>Section: Sized card or host-injected card
    end
    Section-->>Host: Loading region with grouped cards
```

## Grouping And Ordering

Grouping is controlled by `CONTENT_REF_GROUPS`, which is the shared configuration source for layout and card density. A group can use a vertical list or a responsive grid. Grid groups use either two or three desktop columns, according to the section's `columns` prop.

The section orders registered types using the shared content-reference ordering utility, appending unregistered types afterward. When `entityType` is known, its canonicalized type is moved to the front. This gives a host entity a same-type boost in the visual order without duplicating candidate-selection logic in the client.

Each group is independently paginated with `GROUP_PAGE_SIZE`. Only the IDs on the active page are sent to the type-specific list API. Pages are cached by URL during the component lifetime, so returning to an already fetched page does not issue another request.

## Card Registry

The registry is a homogeneous `Record<string, RelatedCardRegistryEntry>` at runtime while preserving a concrete row type inside each entry. The `cardEntry` helper pairs three operations:

1. A skeleton renderer sized for the card.
2. A decoder from `unknown` to the row shape expected by that card.
3. A renderer that receives the decoded row and shared `RelatedCardContext`.

This design replaces an unchecked shared `any` row with a type-local decoder. Runtime data is still treated as untrusted: strings, numbers, arrays, joins, hosts, media, and nested records are checked before they reach a card.

### Registered Content Types

| Content type | Card family | Important behavior |
|---|---|---|
| `blog_post_existing` | Blog card | Decodes title, summary, image, author, categories, and tags. |
| `case_study` | Case study card | Decodes customer and MSP joins with typed defaults. |
| `customer_interview` | Customer interview card | Decodes video summary, image, customer, and MSP data. |
| `product_release` | Product release card | Uses a host-overridable prop builder and explicit title and version guards. |
| `podcast` | Program card | Preserves extra program columns such as duration and media. |
| `webinar` | Program card | Uses the webinar program configuration. |
| `event` | Program card | Supports hosts, venue-related fields, and event media. |
| `investor_update` | Investor update card | Decodes period, update number, summary, and featured image. |
| `onboarding_guide` | Onboarding guide card | Uses the catalog-sized variant and author data. |
| `what_i_shipped` | Employee entry card | Uses a read-only anchored card. |
| `how_i_work` | Employee entry card | Shares the employee-entry decoder and anchor contract. |
| `ai_prompt` | AI prompt card | Shares the employee-entry decoder and anchor contract. |
| `roadmap_item` | Roadmap card | Uses the roadmap presentation type. |
| `delivery_item` | Roadmap card | Uses the delivery presentation type. |
| `internal_task` | Roadmap card | Uses the internal-task presentation type. |
| `marketing_campaign` | Host-injected card | Rendered only when an `AdminCampaignCardSlot` is provided. |

Program types share a card implementation but select different host-supplied configurations. A missing program configuration causes the type to render no loaded card rather than inventing a configuration. The admin campaign type is deliberately outside the library registry because its row type and card belong to the host application.

## Runtime Data Safety

Rows returned by list APIs are treated as `unknown`. The registry uses small decoders to enforce the following rules:

- Non-object rows become empty records instead of throwing.
- String and numeric fields are accepted only when their runtime types match.
- Missing required card fields receive explicit type-annotated defaults.
- Nested joins such as users, MSPs, authors, hosts, and media are decoded independently.
- Arrays are filtered so invalid entries do not become nameless authors, invalid media, or malformed tags.
- Program rows preserve additional columns because the shared program card branches on type-specific fields.
- Roadmap vote counts fall back to zero, matching the card's zero-vote presentation.

The defaults are intentionally annotated with the full entity type. If a shared entity gains a required field, the decoder's defaults become a compile-time review point rather than allowing an undefined value to flow silently into a card.

## Links And Host Integrations

`CardLinkProvider` is a render-prop component contract. It receives the resolved URL and target platform and returns either anchor props or `null` for non-anchor mode. The default provider uses the chat runtime's navigation decision and computes target and relationship attributes with the shared navigation helpers.

Hosts can override link resolution with `resolveHref`. This is useful when a hub needs to recompute platform URLs for development and production environments. Hosts can also provide a custom `LinkProvider` backed by their own navigation runtime.

`extras` reuses the chat card dispatcher's integration bundle. It can provide program configurations, branded Open Graph placeholder URLs, and a product-release prop-builder override. The section does not call hooks inside the card dispatcher; hook ownership remains with the injected provider component.

## Loading, Skeletons, And Empty States

The section uses a loading region for the complete rail and for each group. Skeletons are selected from the same registry entry as the resolved card and receive the same density. This keeps reserved height aligned with the final card and minimizes layout shift.

Loading is coordinated at two levels:

- Suggestion or author loading renders a section-level skeleton when references are not available yet.
- Group list loading renders one skeleton for each reference on the active page and announces loading once for the rail.

By default, an empty rail returns `null`. Hosts can set `showWhenEmpty` to keep the section shell and provide either `emptyStateText` or a custom `emptyState` node. An explicit `includeTypes: []` disables suggestion fetching and ignores hydrated suggestion items, representing an intentional no-types configuration.

## Accessibility And Presentation Behavior

The rail is rendered as a labeled section and its groups use semantic headings. Loading and card placeholders are marked as loading items for the surrounding loading-region infrastructure. Card images can be marked as priority for the first card of the first group, which improves the largest-paint path for pages that open directly on the rail.

The module does not render suggestion reasons. Reasons remain data-only so card presentation stays consistent with controlled references and the same card can be reused across surfaces.

## Extension Guidelines

To add a fetch-mode content type:

1. Add the type to the shared content-reference vocabulary and group configuration.
2. Add a list-URL mapping so the section can hydrate IDs for that type.
3. Add a decoder and a registry entry with a matching skeleton.
4. Add the corresponding compact entry to the chat-side card registry when the type is also rendered in chat.
5. Add host configuration or an injection seam when the card depends on application-owned data.
6. Verify that missing rows, malformed fields, missing links, and absent images degrade safely.

The chat-side and rail-side registries are intentionally separate: chat uses compact cards and chat runtime wiring, while Related Content uses larger cards, grouped layout, and independent list fetching. New fetch-mode types must therefore be registered in both dispatchers when both surfaces support them.

## Published Library Context

Related Content is distributed as part of the `@flamingo-stack/openframe-frontend-core` npm artifact from OpenFrame OSS Library. The repository publishes version `0.0.108` in the recorded ecosystem metadata. The OpenFrame OSS Frontend is a downstream consumer of the frontend core artifact through its preview package edge. Changes to exported props, registry behavior, or card contracts should therefore be treated as library API changes and reviewed for downstream compatibility.
