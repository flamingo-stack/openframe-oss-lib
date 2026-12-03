# Agent Authors Case Studies

## Overview

The Agent Authors Case Studies module is a focused slice of the OpenFrame frontend component library for presenting customer evidence and the people behind authored content. It combines four related presentation concerns:

- Consistent AI-agent identity marks for authored or conversational surfaces.
- Author profile presentation with responsive loading states and host-controlled content slots.
- Reusable customer-quote panels and horizontally scrolling quote cards.
- A configurable case-study invitation section backed by the shared contact form.

The module is presentation-oriented. It accepts profiles, quotes, and copy as inputs rather than owning a content query or page route. This lets the case-studies hub and embedded hosts use the same visual and interaction contracts while supplying data through their own application layers.

## Module Scope

The module is part of `frontend-core-components` and exposes the following core component contracts:

| Area | Core components | Primary responsibility |
| --- | --- | --- |
| Agent identity | `AgentMarkProps` | Describes the agent slug, optional sizing classes, and glyph color used by an agent mark. |
| Authentication seam | `AuthContextType`, `AuthStubUser` | Provides the minimal user and loading shape expected by shared UI consumers and allows a host auth hook to be registered. |
| Author profile | `AuthorDetailViewProps` | Defines the host-injected author profile, optional image proxy, authored-content slot, and layout class. |
| Quote panel | `EntityQuotesPanelProps` | Defines an optional record quote collection and panel styling. |
| Quote strip | `QuoteCard`, `QuoteCardTileOptions`, `QuoteCardsStripProps` | Defines quote-card data, clone behavior, loading configuration, and strip styling. |
| Experience CTA | `ShareExperienceSectionProps` | Defines overridable copy, contact-form overrides, and section styling for the case-study invitation flow. |

The implementation also uses supporting types and primitives from the surrounding frontend library, including `AuthorProfile`, `EntityQuote`, `ContactFormProps`, the card-strip engine, loading-scope utilities, image shims, social-link rendering, and shared layout primitives.

## Architecture Overview

The module is organized as a data-in, markup-out layer. Hosts provide content and integration overrides; the module supplies consistent presentation, loading behavior, accessibility behavior, and interaction surfaces.

```mermaid
flowchart LR
    Host["Case Studies Hub or Embed Host"] --> Profile["AuthorDetailView"]
    Host --> Quotes["EntityQuotesPanel"]
    Host --> Strip["QuoteCardsStrip"]
    Host --> Share["ShareExperienceSection"]
    Profile --> Identity["AgentMark and Agent Identity"]
    Profile --> AuthorData["AuthorProfile"]
    Quotes --> QuoteData["EntityQuote collection"]
    Strip --> StripEngine["CardsStrip"]
    Strip --> QuoteCard["QuoteCardTile"]
    Share --> Contact["ContactForm"]
    Share --> ReviewCards["Review destination cards"]
    Loading["Loading scope or loading prop"] --> Profile
    Loading --> Quotes
    Loading --> Strip
```

### Runtime Boundaries

The module deliberately leaves several responsibilities to the host:

1. **Data retrieval:** The host fetches the author profile and quote records.
2. **Content rail composition:** `AuthorDetailView` renders its `children` below the profile, allowing a hub to provide a pre-bound authored-content rail or an embed to provide another section.
3. **Authentication:** The auth stub offers a minimal fallback and can delegate to a host-provided hook through `setRealAuthHook`.
4. **Image delivery:** Author images use the image shim and optional runtime proxying. A host-provided `proxyImageUrl` takes precedence over the ambient runtime.
5. **Contact integration:** `ShareExperienceSection` forwards contact-form overrides and relies on the surrounding endpoint runtime for submission behavior.

## Author Identity And Profile Presentation

### Agent Marks

`AgentMarkProps` identifies an AI agent by slug. The shipped agent names are `fae` and `mingo`, while the type also permits an open-ended string for server-defined identities.

The mark resolution sequence is:

1. Read the agent identity through `useAgentIdentityIcon`.
2. If the identity contains an image URL, render that image inside a circular, clipped box.
3. If the identity contains an icon name, resolve the shared icon and create it with the identity's properties.
4. If no icon is available, render an empty box that preserves the caller's dimensions.

This behavior keeps identity data centralized. Callers provide an agent slug rather than selecting a picture or icon themselves, so an identity update can flow to every mark consumer. Glyphs receive the requested color, while identity-specified properties and uploaded pictures retain their own semantics.

The same file also defines the agent-avatar behavior used by the profile and other speaking or acting surfaces. An avatar wraps the mark in a fixed-size round frame and switches to a matching skeleton when the loading scope is active or loading is explicitly requested. This prevents identity resolution from shifting surrounding layout.

### Author Detail View

`AuthorDetailViewProps` describes the profile body:

- `author` is the host-supplied `AuthorProfile`.
- `proxyImageUrl` optionally transforms the avatar URL and overrides ambient image-proxy configuration.
- `children` is the authored-content rail or another host-owned section.
- `className` extends the view's outer layout classes.

The loaded view presents the following sequence:

1. A round avatar, using the proxied image when available and the author's initial as a fallback.
2. The author's full name.
3. A combined job-title and company subtitle using `job title @ company` formatting when both values exist.
4. Compact social links with accessible labels derived from the author's name and platform.
5. A normalized biography when the author has one.
6. Optional expertise badges from `knowsAbout`.
7. The host-provided `children` rail.

The name is rendered as a styled paragraph rather than an `h1`. This is intentional: the hosting page owns heading hierarchy, while the view remains reusable in both full pages and embedded contexts.

### Loading And Embed Behavior

When the loading scope is active, the view draws a structural skeleton for the avatar, name, subtitle, social row, and biography. Optional expertise badges are omitted because their presence is data-dependent. The child rail remains responsible for its own loading state.

The view uses the embed image shim rather than assuming a Next.js host. In a regular embed, the shim can render a plain image; once a host registers the Next image implementation, the same component can use the host's optimized image path. The optional ambient chat runtime contributes an image-proxy prefix, but the absence of that runtime is safe and falls back to the raw URL.

## Quote Presentation

### Entity Quotes Panel

`EntityQuotesPanelProps` accepts a nullable or undefined read-only collection of `EntityQuote` values. The component is intentionally absent when there are no quotes:

- In a loading scope, it returns nothing because a record-specific quote panel may not exist.
- With a missing or empty collection, it returns nothing.
- With quotes, it renders one `StackedRowsPanel` row per quote.

The panel title is formed from the shared `ENTITY_QUOTES_TITLE` value and the quote count. Each row displays the quote in a blockquote and places the optional speaker underneath. The quote key becomes the row identity, preserving stable rendering for updates.

### Quote Cards Strip

`QuoteCard` is the normalized data shape for a customer quote card:

| Field | Meaning |
| --- | --- |
| `key` | Stable identity used by the strip engine. |
| `text` | The customer quote shown as the card's primary content. |
| `attribution` | Customer name and job title, such as `Albert Guerra, Owner`. |
| `logoUrl` | Customer logo or avatar URL, nullable. |
| `href` | Destination opened by the card. |

`QuoteCardsStripProps` accepts the quote collection, an optional loading flag, an optional skeleton count, a deprecated `fold` property, and an optional class name. The strip uses `CardsStrip` in render-prop mode so each card keeps its natural width.

A loaded card combines:

- A panel-style `Card`.
- A large `PersonCell` showing the quote as the primary line and attribution as secondary text.
- A `CardHitLayer` covering the card and linking to the source case study.

The strip disables titles and chevrons and delegates scrolling behavior to the shared strip engine. Cloned loop cards remain clickable but are marked hidden from the accessibility tree. Pointer activation is enabled for non-touch contexts and omitted for touch devices.

When loading is explicit, or when a loading scope has no quotes yet, the strip renders a default four-card skeleton unless `skeletonCount` is supplied. An explicitly loaded empty collection renders nothing. This distinction allows a host to show a useful placeholder while a known query is pending without inventing quote content after the query completes empty.

## Share Experience Flow

`ShareExperienceSectionProps` defines the case-study invitation CTA. Its copy is overridable at every meaningful level:

- `title` controls the main heading.
- `subtitle` controls the lead explanation.
- `howItWorksTitle` controls the process heading.
- `howItWorksBody` controls the process explanation.
- `contactFormProps` forwards host-specific contact-form options.
- `className` extends the outer section.

The default copy and form configuration preserve the case-studies hub behavior. The default form:

- Prefills the reason and message as a case-study request.
- Hides fields that are not needed for this CTA.
- Uses an outline, full-width action.
- Shows a case-study-specific success message.
- Enables the shared case-study rescue configuration.

The section presents four review destinations through shared benefit cards: G2, Capterra, Trustpilot, and GetApp. The cards communicate where a customer can share experience; the contact form collects the host's follow-up request.

The component does not construct a submission URL. `ContactForm` resolves submission through the ambient endpoint runtime, allowing an embedded host behind a reverse proxy to use the same section without per-call-site URL wiring. Host-supplied `contactFormProps` are spread after the defaults, so an embed can override redirect, prefill, hidden fields, callbacks, or copy without forking the section.

```mermaid
sequenceDiagram
    participant Host as "Host page"
    participant Section as "Share Experience Section"
    participant Form as "Contact Form"
    participant Runtime as "Endpoint Runtime"

    Host->>Section: Render with optional copy and form overrides
    Section->>Form: Merge defaults with contactFormProps
    Form->>Runtime: Resolve contact submission endpoint
    Runtime-->>Form: Submit request result
    Form-->>Section: Success or validation state
    Section-->>Host: Updated CTA form state
```

## Component Interaction Patterns

### Data Flow

```mermaid
flowchart TD
    Input["Host data and configuration"] --> AuthorInput["Author profile"]
    Input --> QuoteInput["Quote records"]
    Input --> ContactInput["CTA copy and form overrides"]
    AuthorInput --> AuthorView["Author detail view"]
    QuoteInput --> Panel["Entity quotes panel"]
    QuoteInput --> StripView["Quote cards strip"]
    ContactInput --> ShareView["Share experience section"]
    AuthorView --> Slot["Authored content slot"]
    StripView --> CaseStudy["Case study destination"]
    ShareView --> Submission["Contact form submission"]
```

### Loading Strategy

The module uses two complementary loading mechanisms:

- **Ambient loading scope:** A parent can place several components in one scope. Components then draw their own shape-preserving skeletons or intentionally omit optional sections.
- **Local loading props:** `QuoteCardsStrip` and its tile support explicit loading when the host query state is local or when the component is used outside a loading scope.

The result is stable geometry during asynchronous identity, author, and quote reads. Components do not expose fabricated content while data is absent, and optional content does not reserve space unless the host knows that content exists.

## Accessibility And Interaction Notes

- Agent marks and avatars are decorative and use hidden alternative text because the surrounding surface supplies the agent or person label.
- Author social links receive labels containing the author's name and platform.
- Quote cards expose the full quote and attribution through the hit-layer label.
- Loop-cloned quote cards are marked decorative and excluded from the accessibility tree while preserving their interaction behavior.
- Quotes use semantic blockquotes and preserve the optional speaker as secondary text.
- The author view avoids imposing an `h1`, allowing the host page to define document heading structure.
- Loading content uses dedicated loading primitives rather than presenting incomplete author or customer data as if it were final.

## Integration Guidance

### Case-Studies Hub

A case-studies hub can fetch `AuthorProfile` and quote data, render `AuthorDetailView` with a pre-bound content rail, place `QuoteCardsStrip` near the case-study collection, and render `ShareExperienceSection` between search controls and the card grid. The hub can pass application-resolved user and form values through `contactFormProps`.

### Embedded Author Or Case-Study Page

An embed should provide the profile or quote data directly, optionally provide `proxyImageUrl`, and use `children` to place its own content rail beneath the author identity. It can use the default CTA copy or provide brand-neutral strings and contact-form behavior. No module component requires a page route or a specific Next.js runtime.

### Host Authentication

Consumers that need the minimal auth shape can use `AuthContextType` and `AuthStubUser`. The stub returns a deterministic mock user for UI-kit contexts. A host application can call `setRealAuthHook` with its auth hook; `useAuth` then prefers a valid real user and falls back safely if the real hook is unavailable or throws.

## Dependency Roles

| Dependency role | Used for |
| --- | --- |
| Agent identity and icon utilities | Resolving server-defined agent pictures or glyphs. |
| Image shim and image sizing utilities | Keeping avatar and mark rendering portable across Next.js and embed hosts. |
| Loading-scope primitives | Coordinating skeletons and preserving component geometry. |
| Author and video-processing types | Defining profile and quote data contracts. |
| Cards and hit-layer primitives | Providing consistent quote-card layout and navigation behavior. |
| Person and social components | Rendering attribution, logos, avatars, and author links consistently. |
| Contact and form-rescue utilities | Submitting and recovering case-study requests through host runtime configuration. |
| Layout and benefit-card primitives | Rendering the share-experience CTA with standard OpenFrame styling. |

## Maintenance Considerations

- Preserve the distinction between absent optional content and content that is still loading. This is central to layout stability.
- Keep author data retrieval outside `AuthorDetailView`; the `children` slot and data-in, markup-out contract are what make the view reusable.
- Add new agent identity support through the identity provider and icon registry rather than hard-coding pictures in `AgentMark`.
- Treat changes to `QuoteCard` fields and `AuthorDetailViewProps` as public API changes because the frontend package is published for downstream consumers.
- Keep contact-form defaults hub-compatible, and place embed-specific behavior in `contactFormProps` rather than branching inside the shared section.
- Preserve accessible labeling when changing card content, social-link rendering, or decorative clone behavior.

## Source Components

The documented implementation is located in the OpenFrame frontend core package:

- [`agent-mark.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/agent-mark.tsx)
- [`auth-stub.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/auth-stub.tsx)
- [`authors/author-detail-view.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/authors/author-detail-view.tsx)
- [`case-studies/entity-quotes-panel.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/case-studies/entity-quotes-panel.tsx)
- [`case-studies/quote-cards-strip.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/case-studies/quote-cards-strip.tsx)
- [`case-studies/share-experience-section.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/case-studies/share-experience-section.tsx)
