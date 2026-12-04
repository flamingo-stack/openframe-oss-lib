# Card Registry

The Card Registry is the typed dispatch boundary for the related-content rail in the OpenFrame frontend core library. It converts untrusted list-API rows into card-specific row models, selects the correct loading skeleton, and renders the corresponding content card with shared navigation, sizing, media, and host configuration.

The implementation is in [`card-registry.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/related-content/card-registry.tsx).

## Purpose and Scope

The related-content rail receives one row for each content reference. Because the fetch layer exposes each row as `unknown`, the runtime shape depends on the reference type. Card Registry provides a single registry with type-specific decoding and rendering while preserving concrete types inside each registry branch.

Its primary responsibilities are:

- Associate each supported content type with a loading skeleton and renderer.
- Decode untrusted rows without allowing malformed values to reach card props unchecked.
- Supply complete entity-shaped objects when a card expects a full model but the list endpoint returns a projection.
- Share link, size, placeholder, priority, and host-supplied configuration through `RelatedCardContext`.
- Keep heterogeneous row types behind a homogeneous `Record<string, RelatedCardRegistryEntry>`.
- Preserve additional program-specific columns needed by podcast, webinar, and event cards.

The module is a presentation and boundary layer. It does not fetch rows, construct list URLs, or decide which references belong in the rail.

## Position in the Related-Content Flow

The section-level dispatcher resolves a content reference, obtains its registry entry, and invokes the entry's skeleton or renderer. Card Registry owns the final transition from an untyped row to a concrete card component.

```mermaid
flowchart LR
    Ref["Content Reference"] --> Dispatcher["Related Content Dispatcher"]
    Dispatcher --> Registry["RELATED_CARD_REGISTRY"]
    Registry --> Decode["Type Specific Decoder"]
    Decode --> Render["Card Renderer"]
    Render --> Card["Sized Content Card"]
    Dispatcher --> Context["RelatedCardContext"]
    Context --> Render
    Registry --> Skeleton["Loading Skeleton"]
    Skeleton --> Rail["Related Content Rail"]
    Card --> Rail
```

## Architecture Overview

Each registry entry contains two operations:

- `skeleton(size, extras)`: creates a card-shaped loading placeholder that matches the eventual card density.
- `render(row, context)`: accepts an unknown row at the registry boundary, decodes it, and renders the card with shared context.

The generic `cardEntry<Row>` helper is the type-safety mechanism. The `Row` type is bound inside the definition object, so a branch can use its own concrete model without forcing all content types into a shared, inaccurate row type.

```mermaid
flowchart TD
    Unknown["Unknown API Row"] --> Entry["cardEntry<Row>"]
    Entry --> Decoder["decode(row)"]
    Decoder --> Typed["Concrete Row"]
    Typed --> Branch["Entry render(row, context)"]
    Branch --> Component["Card Component"]
    Context["RelatedCardContext"] --> Branch
    Size["Card Size"] --> Skeleton["Entry skeleton"]
    Extras["Host Extras"] --> Skeleton
    Skeleton --> Loading["Loading Card"]
```

This design replaces the former shared `item: any` pattern. Runtime input remains unknown at the boundary, but each card receives values normalized for the fields it reads.

## Core Contracts

### Card Link Anchor Props

`CardLinkAnchorProps` describes the navigation surface passed to cards that render an anchor. It contains:

- `href`: the destination URL.
- `target`: optionally `_blank`.
- `rel`: either `noopener` for trusted platform links or `noopener noreferrer` for third-party links.
- `onClick`: an optional anchor click handler.

A null link context means the host did not provide a URL. Entries preserve that distinction so a card can remain non-clickable instead of rendering a dead anchor.

### Related Card Context

`RelatedCardContext` contains values computed once by the rail dispatcher and reused by the selected card:

| Field | Role |
| --- | --- |
| `size` | Original content density: `lg`, `default`, or `sm`. |
| `legacySize` | Compatibility size limited to `default` or `sm`. Large cards collapse to `default`. |
| `href` | Resolved card destination. |
| `targetPlatform` | Platform associated with the destination, when known. |
| `linkProps` | Full anchor bundle, or null when the card has no URL. |
| `anchorAttrs` | Separate `target` and `rel` values for cards with individual props. |
| `placeholderUrl` | Branded image fallback for rows without a featured image. |
| `priority` | Whether the first card should load its image eagerly. |
| `extras` | Host-provided dispatch and program configuration. |

### Related Card Registry Entry

`RelatedCardRegistryEntry` erases the branch-specific row type at storage time:

- `skeleton` receives card size and optional dispatch extras.
- `render` receives an unknown row and shared context.

Only `cardEntry` constructs entries in normal use. It invokes the decoder immediately before the branch renderer, keeping row inspection localized to decoder functions.

## Registered Content Types

The registry currently supports the following keys:

| Registry key | Card implementation | Decoder strategy |
| --- | --- | --- |
| `blog_post_existing` | `BlogCard` | `decodeBlogRow` |
| `case_study` | `CaseStudyCard` | `decodeCaseStudyRow` |
| `customer_interview` | `CustomerInterviewCard` | `decodeCustomerInterviewRow` |
| `product_release` | `ProductReleaseCard` | Record normalization plus host/default prop builder |
| `podcast` | `ProgramCard` | Shared program decoder with podcast configuration |
| `webinar` | `ProgramCard` | Shared program decoder with webinar configuration |
| `event` | `ProgramCard` | Shared program decoder with event configuration |
| `investor_update` | `InvestorUpdateCard` | `decodeInvestorUpdateRow` |
| `onboarding_guide` | `OnboardingGuideCard` | `decodeOnboardingGuideRow` |
| `what_i_shipped` | `WhatIShippedCard` | Shared employee-entry decoder |
| `how_i_work` | `HowIWorkCard` | Shared employee-entry decoder |
| `ai_prompt` | `AiPromptCard` | Shared employee-entry decoder |
| `roadmap_item` | `RoadmapCard` | Shared roadmap decoder |
| `delivery_item` | `RoadmapCard` | Shared roadmap decoder with `cardType` |
| `internal_task` | `RoadmapCard` | Shared roadmap decoder with `cardType` |

### Blog, Case Study, and Customer Interview Entries

These entries use their respective full card models. The decoders read only fields used by the card and normalize nested data where necessary:

- Blog rows normalize identifiers, text, images, publication metadata, author fields, categories, tags, and view counts.
- Case study rows merge decoded title and presentation fields with `CASE_STUDY_ROW_DEFAULTS`, then decode optional MSP and user joins.
- Customer interview rows merge decoded presentation fields with `CUSTOMER_INTERVIEW_ROW_DEFAULTS`, then decode optional MSP and user joins.

`decodeUserProfile` and `decodeMsp` deliberately return partial hydrated joins with safe defaults. Missing joins remain undefined, allowing the card's existing fallback behavior to apply.

### Product Release Entry

Product releases use a host seam, `buildProductReleaseCardProps`, which can be replaced through `extras`. The registry itself guarantees the required `title` and `version` strings and passes an optional summary. The builder supplies the remaining card props.

The anchor is passed only when `linkProps` exists. This prevents a truthy object containing an undefined URL from producing an unusable anchor.

### Program Entries

Podcast, webinar, and event references share `ProgramCard`, but each uses a distinct configuration key. `programEntry` creates the common skeleton and renderer logic.

The program decoder spreads the original object before normalizing base fields. This is intentional: program-specific columns such as duration, location, or start time are needed by the generic card and must not be discarded. Gallery data is independently filtered by `decodeProgramMedia`; only entries with a usable identifier and media URL are retained.

If the host does not provide the configuration for the selected program type, the renderer returns null. The skeleton can still reserve the expected layout while configuration is unresolved, avoiding an incorrect card or a visual flicker.

### Investor Updates and Onboarding Guides

Investor update rows use `INVESTOR_UPDATE_ROW_DEFAULTS` and normalize the title, identifier, update number, period, content, strategic update, and featured image.

Onboarding guides use `ONBOARDING_GUIDE_ROW_DEFAULTS` and preserve the catalog variant of `OnboardingGuideCard`. The decoder also handles author data, video thumbnails, duration, section, and step order.

### Employee Entry Cards

`what_i_shipped`, `how_i_work`, and `ai_prompt` share `decodeEmployeeEntryRow`. The decoder reads the common presentation fields, author, department, and date fields required by the three card data contracts.

All three cards are read-only in this rail. The registry supplies an anchor when a valid URL exists, rather than exposing owner actions or editing controls from the dashboard-oriented card implementations.

### Roadmap, Delivery, and Internal Task Entries

The three ClickUp-backed keys share `RoadmapCard` and `decodeRoadmapRow`. The key difference is `cardType`, which controls the compact icon treatment.

The decoder normalizes status, status color, links, screenshots, target version, vote counts, quarter, custom item identifier, and assignees. Missing numeric vote counts fall back to zero, matching the card's zero-vote display.

## Data Normalization Strategy

Runtime row inspection is intentionally concentrated in small helpers:

- `asRecord` converts null, primitive, or otherwise invalid input into an empty record.
- `rowString` returns a string only when the value has the expected type.
- `str` returns an empty string for an invalid or missing string.
- `strOrNull` returns null for an invalid or missing string.
- `numOrNull` returns null unless the value is a number.
- `arrayOf` and `stringList` protect array traversal and retain `unknown` element types.
- `namedSlugList` accepts only named tag or category entries and supplies an empty slug when it is absent.

This behavior is defensive rather than validating a complete API schema. Each decoder reads the fields its card renders and supplies safe values for the remainder of a full entity model.

```mermaid
flowchart TD
    Input["Unknown Row"] --> ObjectGuard["asRecord"]
    ObjectGuard --> FieldGuard["Type Guarded Field Reads"]
    FieldGuard --> NestedGuard["Nested Join and Array Decoders"]
    NestedGuard --> Defaults["Entity Defaults Where Required"]
    Defaults --> SafeRow["Card Specific Row"]
    SafeRow --> Card["Renderer"]
```

## Rendering and Loading Behavior

Skeleton and card sizes are selected per entry rather than globally:

- Most cards map `sm` to `sm` and all larger values to `default`.
- Product releases and onboarding guides retain a large or catalog presentation.
- Program cards use the shared program configuration and a compatible legacy size.
- Employee-entry cards use their own loading presentation without a size argument.
- The first card can receive `priority` so its likely hero image is fetched immediately.

The renderer also passes `placeholderUrl` to cards that support branded image fallbacks. Anchor-bearing cards receive either the complete `linkProps` bundle or separate `anchorAttrs`, depending on the card API.

## Request-to-Card Process

```mermaid
sequenceDiagram
    participant Rail as Related Content Rail
    participant Registry as Card Registry
    participant Decoder as Row Decoder
    participant Card as Card Component
    Rail->>Registry: Resolve entry by content type
    Registry-->>Rail: Skeleton or renderer
    Rail->>Registry: Render unknown row with context
    Registry->>Decoder: Decode row for selected type
    Decoder-->>Registry: Typed, normalized row
    Registry->>Card: Render row with context
    Card-->>Rail: Sized card output
```

## Adding a New Content Type

A new type requires a coordinated change rather than only a new registry key:

1. Identify the row fields returned by the type's public list API.
2. Define a decoder that treats the input as `unknown` and reads only validated field types.
3. Add a type-annotated defaults object if the card expects a full entity model but the list endpoint returns a projection.
4. Add one `cardEntry<Row>` definition containing the skeleton, decoder, and renderer.
5. Pass link, size, placeholder, priority, and host extras according to the card's actual prop contract.
6. Preserve extra columns when a generic card branches on type-specific program data.
7. Update the chat-side `CHAT_CARD_REGISTRY` and the list-URL builder as required by the lockstep contract described by the implementation.
8. Verify that the type key, API response shape, chat registry, and related-content registry agree.

Do not solve a new type by widening the registry row to `any`. The purpose of this module is to keep each branch concrete while allowing the stored registry to remain heterogeneous.

## Failure and Fallback Behavior

The module favors a safe, renderable fallback over an exception when data is incomplete:

- Null, primitive, or malformed rows decode as empty records.
- Missing strings become empty strings or null according to the card contract.
- Missing numbers become null, zero, or the model default according to the field's display semantics.
- Invalid nested arrays are treated as empty arrays.
- Nameless program hosts are dropped.
- Invalid program media entries are dropped.
- Missing program configuration causes the program renderer to return null.
- Missing URLs keep cards in non-anchor mode.
- Missing images can use the branded placeholder supplied by the dispatcher.

These fallbacks prevent errors such as undefined version labels, blank required headings caused by unchecked `any` values, and dead links created from incomplete anchor objects.

## Dependency Boundaries

The module depends on card implementations and shared frontend types, but it intentionally imports card components through deep paths rather than the chat barrel. The source comment identifies this as a bundle boundary: the barrel would statically reach React Query, while deep imports keep this module's source graph free of that runtime dependency.

Its important dependency categories are:

- Content models such as blog posts, case studies, customer interviews, users, MSPs, and authors.
- Chat-side card components reused in the related-content rail.
- Program and roadmap entity types used by shared card implementations.
- Product release prop construction, with a host override through `extras`.
- Dispatch extras, imported as a type, so they do not add a runtime dependency on the chat dispatcher.

## Maintenance Guidance

When changing a card's required prop type, update the corresponding defaults object or decoder in the same change. Type-annotated defaults are intentionally used as compile-time alarms for newly required fields.

When changing a card's link behavior, verify both paths:

- Cards that accept `href`, `targetPlatform`, and separate anchor attributes.
- Cards that accept one `anchorProps` object and must receive no object at all when there is no real URL.

When changing program cards, retain unknown program-specific columns and review the configuration that controls gallery and host rendering. When changing a registry key, update every producer that emits that key, including the chat-side registry and URL builder.

## Summary

Card Registry is the typed, defensive boundary between heterogeneous related-content API rows and reusable frontend cards. Its registry structure centralizes skeleton selection and rendering, while per-entry decoders provide runtime checks, model defaults, nested-join handling, and preservation of type-specific data. The result is a single dispatch surface that supports many card families without sacrificing card-specific type safety or navigation behavior.
