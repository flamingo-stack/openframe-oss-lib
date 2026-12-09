# Employee And Portrait Cards

The Employee And Portrait Cards module provides reusable React presentation components for employee-authored entries and entity-oriented content rails. It standardizes card anatomy, metadata mapping, lifecycle badges, image fallback behavior, loading states, author presentation, and whole-card navigation across dashboard, related-content, chat, and portrait surfaces.

The module is implemented in `openframe-frontend-core/src/components/chat/entity-cards` and is part of the frontend entity-card component family. It contains two complementary patterns:

- **Employee-entry cards** present people-hub content such as prompts, work sessions, and shipped entries.
- **Portrait cards** present a compact media, title, and person composition for content rails.
- **Author cards** present publication metadata and author identity in a responsive metadata grid.
- **Image placeholders** provide a safe cover-image wrapper for compact blog-card render paths.

## Responsibilities

The module has four primary responsibilities:

1. **Normalize entity-specific data into shared card anatomy.** Specialized cards map their date and badge fields into `EmployeeEntryCard` rather than duplicating layout logic.
2. **Keep loading and loaded states geometrically compatible.** Shared skeletons preserve the same media, title, metadata, footer, and action-row dimensions as loaded cards.
3. **Apply consistent image fallback rules.** Cards prefer real media, then caller-provided branded or Open Graph placeholders, and finally a clean background or hidden image when no usable source remains.
4. **Support both interactive and read-only surfaces.** Dashboard cards can render owner actions, while related-content cards can make the entire card a link. These modes are intentionally not combined.

## Architecture Overview

The module is organized around shared presentation engines and thin entity-specific bindings.

```mermaid
flowchart TD
    Host["Dashboard, related rail, chat, or content surface"] --> Binding["Entity-specific card binding"]
    Binding --> Entry["EmployeeEntryCard"]
    Entry --> Admin["AdminContentCard"]
    Entry --> Status["StatusBadge and EmployeeEntryBadge"]
    Entry --> Author["Proxied author avatar and date metadata"]
    Binding --> Portrait["EntityPortraitCard"]
    Portrait --> Cover["Cover image fallback and edge-color handling"]
    Portrait --> Person["Portrait person footer"]
    Host --> AuthorCard["EntityAuthorCard"]
    AuthorCard --> Metadata["Metadata value cells and author cell"]
    Host --> BlogPlaceholder["BlogImagePlaceholder"]
```

The shared engines own the visual contract. The bindings own only the semantic differences between entity types, such as which source field supplies the date or which extra badge is displayed.

## Component Inventory

### Employee Entry Card

`EmployeeEntryCardData` defines the common row shape used by people-hub entries:

- `title` and `summary` provide the primary content.
- `status` supplies the lifecycle badge.
- `featured_image` and `main_video_thumbnail` provide candidate cover images.
- `author.full_name` and `author.avatar_url` provide author metadata.

`EmployeeEntryCard` renders this shape through `AdminContentCard`. Its canonical mapping is:

- Cover: `featured_image`, falling back to `main_video_thumbnail`.
- Title: the entry title, or a configurable untitled label.
- Summary: truncated to 140 characters, or `No description` when empty.
- Status: mapped to the standard badge color scheme.
- Author: proxied avatar plus author name.
- Date: supplied by the entity-specific binding as an already-formatted `dateLabel`.
- Actions: optional owner controls for dashboard use.
- Navigation: optional whole-card anchor for read-only related-content use.

The `EmployeeEntryCard` loading branch uses `AdminContentCard` in loading mode. It also respects `useLoadingScope`, so a parent loading scope can switch the card without every caller passing `loading` explicitly.

### Employee Entry Status Mapping

The shared status mapping avoids introducing a separate palette for each content type:

| Status | Badge scheme |
| --- | --- |
| `published` | `success` |
| `draft` | `warning` |
| `archived` | `default` |
| `in_review` | `warning` |
| `approved` | `success` |
| `building` | `success` |
| `shipped` | `success` |
| `abandoned` | `default` |
| Unknown or unmapped status | `default` |

`EmployeeEntryBadge` uses the same `StatusBadge` dimensions as the lifecycle badge, which keeps entity-specific badges aligned with status badges.

### Ai Prompt Card

`AiPromptCardData` extends `EmployeeEntryCardData` with:

- `published_at`, which becomes the shared date label.
- `department`, which becomes a `DepartmentBadge`.
- `step_count`, which becomes an additional badge when greater than one.

`AiPromptCard` formats `published_at` with `formatDateUTC`. It labels entries without a title as `Untitled prompt`. A prompt with one or zero steps does not receive a step-count badge; a prompt with more than one step receives a label such as `3 steps`.

The card is deliberately a thin binding. Dashboard callers can pass `actions`, while related-content callers can pass `anchorProps` and a placeholder URL.

### How I Work Card

`HowIWorkCardData` adds:

- `session_date`, mapped to the common date row.
- `discipline`, rendered as an extra badge.

`HowIWorkCard` formats the session date with `formatDateUTC`. Discipline values are converted from underscored identifiers to title-style labels, so a value such as `customer_success` is shown as `Customer Success`. The card uses `Untitled session` when the title is absent.

### What I Shipped Card

`WhatIShippedCardData` adds `entry_month`. `WhatIShippedCard` maps that value through `formatEntryMonthUTC` with the `short` format and delegates all other rendering to `EmployeeEntryCard`.

Unlike the other bindings, this card does not add an entity-specific badge. Its distinguishing metadata is the reporting month.

## Employee Entry Rendering Flow

```mermaid
flowchart LR
    Row["Entity row"] --> Binding["Prompt, How I Work, or What I Shipped binding"]
    Binding --> Date["Format entity date"]
    Binding --> Badges["Build entity-specific badges"]
    Binding --> Shared["Pass normalized props"]
    Shared --> LoadingCheck{{"Loading scope or loading prop?"}}
    LoadingCheck -->|"Yes"| Skeleton["AdminContentCard loading form"]
    LoadingCheck -->|"No"| Cover["Select featured image or video thumbnail"]
    Cover --> Content["Render title, summary, status, author, date, and actions"]
    Content --> Navigation{{"anchorProps provided?"}}
    Navigation -->|"Yes"| Linked["Wrap the whole card in a link"]
    Navigation -->|"No"| Static["Render the card without navigation"]
```

## Interaction And Navigation Contract

Employee-entry cards support two mutually exclusive usage modes:

- **Dashboard mode:** pass `actions` to render owner controls while leaving the card itself non-navigational.
- **Related-content mode:** pass `anchorProps` to make the complete card clickable.

Callers should not pass both. Combining an action row with a whole-card link would create nested interactive elements and ambiguous click behavior. The component API documents this constraint, but the host surface remains responsible for choosing the correct mode.

The `Link` wrapper receives `className="block h-full"`, allowing the card to fill the grid or rail cell while preserving the shared card height.

## Image Behavior

### Employee Entry Images

`EmployeeEntryCard` passes the preferred image and a caller-computed placeholder to `AdminContentCard`. The caller owns placeholder construction because the dashboard and related-content rail may use different host-specific placeholder helpers.

The image priority is:

1. `featured_image`.
2. `main_video_thumbnail`.
3. `placeholderUrl`, when supplied.
4. The underlying `AdminContentCard` fallback or background behavior.

Author avatars are passed through `useProxiedImageUrl` with direct HTTPS disabled. This centralizes image proxy behavior and avoids embedding the raw author URL directly in the card markup.

### Portrait Images

`EntityPortraitCard` uses `useCoverImageFallback` to advance from the real cover to the supplied placeholder after an image error. It measures the natural image dimensions after loading:

- Images with an aspect ratio of at least `1.3` are treated as wide and rendered with `object-cover`.
- Narrow or square images are rendered with `object-contain`.
- Narrow images use `useImageEdgeColor` to sample a surrounding background color instead of displaying a flat filler.
- The measurement is associated with the current source URL, so changing from a real cover to a fallback triggers fresh layout classification.

This ensures branded wide artwork fills the media slot while square or portrait artwork remains intact.

### Blog Image Placeholder

`BlogImagePlaceholder` is a small, client-side wrapper for compact blog-card paths. It renders nothing when `imageUrl` is null. When an image is available, it renders a lazy, contained image with a title-derived alternative description. If the image fails, the image element is hidden so the parent background remains clean rather than showing a broken-image indicator.

The wrapper uses a phrasing-compatible outer element so it can be placed inside a markdown paragraph produced by a compact chat-card fallback.

## Entity Portrait Card

`EntityPortraitCard` is the shared rail or strip anatomy for mixed content types. Its fixed zones are:

1. **Media zone:** a `1200/630` slot with the cover or fallback image.
2. **Title zone:** a fixed 72-pixel area. A type chip is optional; when present, the title is clamped to two lines, otherwise it can use three lines.
3. **Person zone:** a fixed 60-pixel footer containing an optional avatar, name, subtitle, and optional icon overlay.

The surface, padding, gap, border treatment, and hover behavior come from shared card-frame classes. Entity-specific callers map their records into `href`, image, title, type, and person props without recreating the anatomy.

```mermaid
flowchart TD
    Record["Content record"] --> Props["Map to portrait props"]
    Props --> Media["Media zone"]
    Props --> Type["Optional content-type chip"]
    Props --> Title["Fixed title zone"]
    Props --> Person["Optional person footer"]
    Media --> Wide{{"Image ratio at least 1.3?"}}
    Wide -->|"Yes"| CoverFill["Wide cover fill"]
    Wide -->|"No"| Contained["Contained image on sampled edge color"]
    Media --> Fallback["Fallback chain on image error"]
    Type --> Title
    Title --> Link["Whole card link"]
    Person --> Link
    CoverFill --> Link
    Contained --> Link
    Fallback --> Link
```

The portrait card always renders as a link through the embedded Next-compatible link shim. `target` and `rel` are available for external destinations, and `priority` can be used when the media is likely to be the largest above-the-fold paint.

## Author And Publication Metadata

`EntityAuthorCard` composes a responsive bordered grid containing optional value cells, an optional publication cell, and an author cell. It is intended for content detail or catalog surfaces that need consistent author and publication metadata.

### Cell Composition

- `EntityMetadataValueCell` renders a large value and a secondary label.
- `EntityMetadataAuthorCell` renders a square avatar, author name, and role or job title.
- `EntityAuthorCard` composes the cells and chooses a one-, two-, three-, or four-column layout at the medium breakpoint.

Extra cells are inserted before the publication cell. They can contain plain text or a React node such as a badge. Optional cells are marked for loading-layout purposes and are not drawn in the loading skeleton, while their reserved column count is retained.

### Author Resolution

The normal loaded state requires a trimmed author name. If no name exists and `renderEmptyAuthor` is false, `EntityAuthorCard` returns no output. When `renderEmptyAuthor` is true, it uses `EMPTY_AUTHOR_PLACEHOLDER` with the visible name `—` and role `Unknown`.

An author link is rendered only when both `authorHref` and a trimmed real name are available. This prevents placeholder or unknown author labels from becoming misleading links.

Publication dates are formatted with `formatDate`. Invalid dates are treated as empty rather than displayed as the literal text `Invalid Date`. A valid date adds a publication cell; an absent or invalid date removes that cell in the loaded state.

## Loading And Skeleton Behavior

Loading behavior is part of the component contract rather than an afterthought:

- `EmployeeEntryCard` uses the `AdminContentCard` loading form with the same action-row decision as the loaded card.
- `AiPromptCard`, `HowIWorkCard`, and `WhatIShippedCard` preserve the binding's action and class props while loading.
- `EntityPortraitCard` renders the same media, title, chip, and person zones in skeleton form.
- `EntityAuthorCard` derives its skeleton cells from the requested extra cells and from whether the caller supplied `publishedAt`, even when its value is null.
- Loading scopes apply consistently through `useLoadingScope`, allowing parent components to switch descendants into loading mode.

The shared fixed heights and reserved rows prevent layout shift in grids and related-content rails. In particular, employee-entry cards reserve their rows so loaded cards and `AdminContentCard` skeletons align box for box.

## Data And Dependency Relationships

```mermaid
flowchart LR
    Format["Date formatting utilities"] --> EntryBindings["Employee entry bindings"]
    EntryBindings --> EntryCard["EmployeeEntryCard"]
    Badge["Status and department badges"] --> EntryCard
    Proxy["Proxied image utility"] --> EntryCard
    Admin["AdminContentCard"] --> EntryCard
    Cover["Cover fallback utility"] --> Portrait["EntityPortraitCard"]
    Edge["Image edge-color hook"] --> Portrait
    Frame["Shared content-card frame"] --> Portrait
    Skeleton["Unified skeleton primitives"] --> Portrait
    Skeleton --> AuthorCard["EntityAuthorCard"]
    AuthorTypes["Entity author type"] --> AuthorCard
    LinkShim["Next-compatible link shim"] --> EntryCard
    LinkShim --> Portrait
    LinkShim --> AuthorCard
```

The module depends on shared frontend primitives rather than service-specific APIs. Hosts are responsible for fetching or hydrating rows, resolving routes, constructing placeholder URLs, and choosing whether a card is actionable or linked.

## Integration Guidance

When adding another employee-authored entity card:

1. Extend `EmployeeEntryCardData` only with fields the new entity actually needs.
2. Create a thin binding that formats its date using the appropriate shared formatter.
3. Convert entity-specific dimensions into `EmployeeEntryBadge` or an existing shared badge component.
4. Pass the host-provided placeholder URL through unchanged.
5. Preserve the mutually exclusive `actions` and `anchorProps` modes.
6. Use an entity-specific untitled label when the default `Untitled entry` is not descriptive enough.
7. Keep layout, status mapping, image selection, and loading behavior in the shared engine.

When adding another portrait entity:

1. Map the record into `EntityPortraitCardProps`.
2. Pass `typeLabel` only for mixed-content rails that need content-type identification.
3. Provide the real cover and a branded fallback when available.
4. Use `person` for the author or responsible person and reserve `iconOverlayUrl` for a meaningful secondary identity.
5. Override `titleClassName` only for typography identity; do not recreate the title zone or card surface.

## Operational Invariants

The following invariants are important for maintainers:

- A real cover takes precedence over a placeholder.
- A featured image takes precedence over a video thumbnail for employee entries.
- Entity-specific cards delegate layout to shared cards rather than duplicating markup.
- Whole-card navigation must not contain owner action controls.
- Date-only values use UTC-aware formatting where the binding calls `formatDateUTC` or `formatEntryMonthUTC`.
- Unknown employee-entry statuses use the default badge scheme rather than failing rendering.
- Author links require a real, trimmed author name.
- Loading skeletons preserve the loaded component's major geometry.
- Portrait image aspect classification is tied to the current image source, including fallback sources.
- Missing blog placeholder URLs render no placeholder component.

## Source Components

The implementation is split across these source files:

- `openframe-frontend-core/src/components/chat/entity-cards/employee-entry-card.tsx`
- `openframe-frontend-core/src/components/chat/entity-cards/ai-prompt-card.tsx`
- `openframe-frontend-core/src/components/chat/entity-cards/how-i-work-card.tsx`
- `openframe-frontend-core/src/components/chat/entity-cards/what-i-shipped-card.tsx`
- `openframe-frontend-core/src/components/chat/entity-cards/entity-author-card.tsx`
- `openframe-frontend-core/src/components/chat/entity-cards/entity-portrait-card.tsx`
- `openframe-frontend-core/src/components/chat/entity-cards/blog-image-placeholder.tsx`

Together these files define the reusable card contracts for employee entries, content portraits, author metadata, and cover-image fallback presentation.
