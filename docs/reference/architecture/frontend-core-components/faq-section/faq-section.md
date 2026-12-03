# Faq Section

The Faq Section module provides the reusable FAQ presentation layer for OpenFrame frontend surfaces. It combines server-hydrated or client-fetched FAQ data, category grouping, accordion rendering, in-page navigation, assistant prompts, loading placeholders, topic scoping, and optional FAQPage JSON-LD.

The module is implemented in the `openframe-frontend-core` package and is designed for both standalone FAQ pages and embedded FAQ blocks. Its central design choice is a single rendering path: `FaqDocumentPage` supplies page chrome, while `FaqSection` owns the FAQ content surface without assuming a host application shell.

## Purpose and Scope

Faq Section solves the following integration problems:

- Presents FAQs as category sections, each with its own accordion.
- Supports SSR hydration through `initialFaqs` and client self-fetching through `/api/faqs`.
- Scopes requests to an entity or to the current page topic.
- Provides crawlable category anchors and deep links to individual questions.
- Keeps FAQ layout stable during loading with configurable skeleton shapes.
- Optionally places an assistant question card beside the FAQ content.
- Emits safe `FAQPage` JSON-LD when the host explicitly enables it.
- Degrades silently when the request fails or returns no FAQs, preventing empty shells from disfiguring host pages.

The consuming application must provide an FAQ endpoint. The module does not own persistence, authorization, or the server implementation of `GET /api/faqs`.

## Architecture Overview

```mermaid
flowchart LR
    HostPage["Host Page"] --> DocumentPage["FaqDocumentPage"]
    HostEmbed["Embedded Host"] --> Section["FaqSection"]
    DocumentPage --> Section
    Section --> Runtime["Page Topic and Runtime Contexts"]
    Section --> Fetch["FAQ Fetch or Initial Data"]
    Fetch --> Grouping["Category Grouping"]
    Grouping --> Accordion["Grouped Accordion List"]
    Grouping --> Nav["Category Jump Navigation"]
    Section --> Ask["FaqAskCard"]
    Ask --> Assistant["Assistant Ask Prompts"]
    Section --> Skeleton["FaqSectionSkeleton"]
    Section --> Schema["FAQPage JSON-LD"]
```

## Module Components

### `FaqSection`

`FaqSection` is the primary content component. It resolves the effective endpoint, builds a request URL, obtains data through `useSelfFetch`, groups loaded records, and chooses between the loading, empty, error, and loaded states.

Its important responsibilities are:

1. Read the current page topic and optional endpoint configuration from runtime contexts.
2. Prefer `initialFaqs` when supplied, allowing a server-resolved page to avoid a duplicate first fetch.
3. Build entity-scoped or topic-scoped requests.
4. Render the default heading or accept a host-provided heading node.
5. Select the assistant card or an explicit `aside` block.
6. Render grouped FAQ sections and category navigation.
7. Optionally serialize the FAQ data as JSON-LD.

The section itself renders a bare content section. Page backgrounds, outer width, and application navigation remain the host's responsibility unless `FaqDocumentPage` is used.

### `FaqDocumentPage`

`FaqDocumentPage` is the standalone `/faqs` composition. It wraps `FaqSection` with `PageShell` and `PageLayout`, provides a canonical page title, supports a subtitle and back button, and lets hosts disable the shell when another application layout already owns the page container.

The default document outline is intentionally hierarchical:

- `PageLayout` owns the page-level `h1`.
- `FaqSection` receives `heading={null}`.
- FAQ categories therefore render as `h2` elements.

For an embedded section with its own heading, categories render as `h3` elements instead.

### `FaqAskCard`

`FaqAskCard` adapts `AssistantAskPrompts` to the FAQ layout. It is enabled only when the assistant runtime can open a chat and has a name suitable for the card's copy. It also requires a page topic when selected automatically by `FaqSection`.

The card uses a `600px` viewport root margin. It waits until the card approaches the viewport before selecting prompts, avoiding a request for visitors who never reach the FAQ. Selection occurs once per mounted card through the `reached` state.

`FaqAskOptions` allows a host to configure:

- Questions to exclude.
- Prompt count.
- Title and description, including assistant-name interpolation.
- The callback used to open or route the question into a chat.

An explicit `aside` replaces the assistant card. Passing `ask={false}` disables the automatic card.

### `json-ld`

The JSON-LD module is framework-independent and safe to import from server components through the FAQ subpath export. It defines `FaqSchemaOptions`, supplies defaults for the schema name and description, and converts FAQ records into a schema.org `FAQPage` with `Question` and `Answer` entries.

`FaqSection` uses `serializeJsonLd` rather than inserting raw `JSON.stringify` output. This protects the generated script element when an administrator-entered answer contains a closing script sequence.

## Data and Request Contract

The FAQ record type is imported from the frontend core FAQ types. The section expects each record to provide at least an identifier, question, answer, and optional section name. The endpoint response is shaped as an object containing a `faqs` array.

```typescript
interface FaqsResponse {
  faqs: Faq[];
}
```

The endpoint is selected in this order:

1. `apiBaseUrl` plus `/api/faqs`, when `apiBaseUrl` is explicitly provided.
2. `EndpointsRuntime.faqsUrl`, when configured by the host runtime.
3. Same-origin `/api/faqs`.

The request builder applies these rules:

- When both `entityType` and a non-empty `entityId` are present, the request is entity-scoped.
- Entity-scoped requests do not add the page topic, because the entity owns the FAQ set.
- Non-entity requests add the current page topic when one is available.
- `minResults` becomes the request's `count` parameter.
- Partial entity configuration falls back to the bare FAQ endpoint rather than producing a partially scoped query.

```mermaid
flowchart TD
    Start["Resolve FaqSection inputs"] --> Initial["Was initialFaqs supplied?"]
    Initial -->|"Yes"| Hydrate["Use SSR data as initial response"]
    Initial -->|"No"| Endpoint["Resolve endpoint"]
    Endpoint --> Entity["Are entityType and entityId complete?"]
    Entity -->|"Yes"| EntityUrl["Build entity-scoped FAQ URL"]
    Entity -->|"No"| TopicUrl["Build topic-scoped or bare FAQ URL"]
    Hydrate --> Render["Group and render FAQs"]
    EntityUrl --> Fetch["Self-fetch FAQ response"]
    TopicUrl --> Fetch
    Fetch --> Result["Response contains FAQs?"]
    Result -->|"No or error"| Empty["Render nothing"]
    Result -->|"Yes"| Render
```

## Grouping and Ordering

`groupFaqsBySection` groups records by the trimmed value of `faq.section`.

- The first-seen category order is preserved.
- The server's row order is preserved within each category.
- Blank or missing sections are collected into one uncategorized group.
- The uncategorized group is rendered last and has no category heading or jump pill.
- Named categories receive a slug through `faqSectionSlug`.
- A category navigation row appears only when there are at least two named categories.

Each category is rendered as its own `FaqAccordion`. This prevents a category's open state from being mixed with another category and gives each section a stable deep-link target.

## Headings and Document Outline

The `heading` prop controls both the visible heading and the semantic level of category headings:

| `heading` value | Section heading | Category heading |
| --- | --- | --- |
| Omitted | Default `h2`, “Frequently Asked Questions” | `h3` |
| `null` | No section heading | `h2` |
| React node | Host-provided heading | `h3` |

`FaqDocumentPage` uses `heading={null}` because its `PageLayout` already owns the page `h1`. This keeps standalone FAQ pages SEO-friendly without rendering duplicate top-level headings.

When `showTopic` is enabled, `PageTopicLabel` is displayed beneath the section heading and the section always exposes the topic through `data-faq-topic`. The default for `showTopic` comes from the page-topics provider's display preference.

## Category Navigation and Deep Linking

For grouped FAQs, the category navigation uses real hash links. This preserves crawlable, JavaScript-independent anchors while enhancing clicks with smooth, sticky-header-aware scrolling.

Supported hash forms include:

- `#faq-item-<id>` for a specific question.
- `#faq-<section-slug>` for a category.

The grouped list coordinates several behaviors:

1. Category clicks use `navigateSamePageHash` with history replacement, so category browsing does not add a browser-history entry for every pill click.
2. `IntersectionObserver` updates the active category pill while the visitor scrolls.
3. Item hashes remount only the affected accordion key so the cited question opens through `defaultOpenIds`.
4. `useScrollToHash` waits for self-fetched content and accordion expansion before applying the sticky-header offset.
5. Back, forward, direct hash edits, and soft same-page navigation are supported.

```mermaid
sequenceDiagram
    participant User as "Visitor"
    participant Nav as "Category Navigation"
    participant Browser as "Browser Hash"
    participant List as "Grouped FAQ List"
    participant Accordion as "FAQ Accordion"

    User->>Nav: Click category pill
    Nav->>Browser: Replace hash
    Browser-->>List: Hash change notification
    List->>List: Update active pill
    List->>List: Scroll with sticky-header offset
    User->>Browser: Open item hash directly
    Browser-->>List: Parse item target
    List->>Accordion: Remount matching group
    Accordion-->>List: Expand cited question
    List->>List: Scroll to final expanded position
```

## Loading, Empty, and Error States

The component intentionally has a quiet failure policy:

- While a request is pending, it renders `FaqSectionSkeleton`.
- When a request fails, it returns `null`.
- When the response contains no FAQ records, it returns `null`.
- When a loading scope suppresses fetching, it renders the skeleton instead.

This behavior lets host pages include FAQ blocks opportunistically without showing a broken panel when content is unavailable.

`FaqSkeletonShape` allows the host to describe the expected content before the request completes. Each `FaqSkeletonGroup` can declare whether it has a category heading and how many question rows it contains. `skeletonNav` forces a one-line category-pill skeleton when the host knows that the loaded data is categorized, preventing the assistant card or surrounding content from shifting when the real navigation appears.

The default skeleton uses one unnamed group with `FAQ_SECTION_SKELETON_QUESTIONS` rows. Named groups produce matching heading bars, and more than one named group produces a category navigation skeleton unless `skeletonNav` explicitly controls the row.

## Layout and Aside Behavior

Without an aside, the category navigation appears above the question stack. With an aside, the layout becomes a large-screen two-column grid:

- The left column contains the heading and category navigation.
- The right column contains the question groups.
- The aside appears below the left-column navigation.
- Narrow layouts collapse to a single column, with the aside following the questions in document order.

This same arrangement is used by loaded and skeleton states so the page does not reflow when content becomes available.

An explicit `aside` takes precedence over the automatic assistant card. This supports host-specific calls to action, custom support content, or an embedded chat opener.

## JSON-LD Behavior

Schema output is opt-in through `emitJsonLd`. It should generally be enabled by the standalone page when that page owns the canonical FAQ document and disabled for embedded instances to avoid duplicate structured data.

```typescript
<FaqDocumentPage
  initialFaqs={faqs}
  emitJsonLd
  jsonLd={{
    name: 'OpenFrame Frequently Asked Questions',
    description: 'Answers for OpenFrame users.',
    url: canonicalFaqUrl,
  }}
/>
```

The example demonstrates the shape of the configuration; the host should provide its real canonical URL rather than the placeholder URL shown in documentation.

The generated schema contains:

- `@context: https://schema.org`
- `@type: FAQPage`
- Configurable `name`, `description`, and optional `url`
- One `Question` entity per FAQ
- An `Answer` entity whose text is the FAQ answer

## Integration Patterns

### Standalone FAQ Page

Use `FaqDocumentPage` when the module should provide the page shell and title. Resolve platform-scoped FAQs on the server and pass them as `initialFaqs` to avoid a duplicate client request.

```typescript
<FaqDocumentPage
  title="Frequently Asked Questions"
  subtitle="Find answers about OpenFrame."
  initialFaqs={initialFaqs}
  emitJsonLd
  skeletonNav
/>
```

### Embedded FAQ Section

Use `FaqSection` when the host already owns the page shell or embeds FAQs inside another page. Omit `initialFaqs` to use the module's self-fetching behavior, or provide it when the host already has the data.

```typescript
<FaqSection
  heading={<h2>Device Management Questions</h2>}
  entityType="device"
  entityId={deviceId}
  minResults={5}
/>
```

### Page-Owned FAQ Block

`SharedPageFaq` is a small integration component for host pages that expose `EndpointsRuntime.faqsUrl`. When that runtime endpoint is absent, it renders nothing. When present, it creates a page FAQ section using the current page topic and the standard `faq` section identifier.

## Context Dependencies

Faq Section reads host-provided runtime context rather than defining application policy itself:

- `AssistantRuntimeContext` supplies assistant availability, name, prompt configuration, and chat opening behavior.
- `EndpointsRuntime` supplies an optional FAQ endpoint.
- `PageTopicsProvider` supplies the page topic and topic-label preference.
- `useLoadingScope` allows a parent loading boundary to control whether the section fetches.
- Navigation and fetch hooks provide browser-safe behavior for embedded and standalone surfaces.

These dependencies make the module portable across host applications while keeping endpoint ownership, page-topic mapping, and assistant configuration outside the FAQ implementation.

## Accessibility and SEO Considerations

- Category navigation is exposed as a labeled `nav` element.
- Category pills are actual links with hash destinations.
- The active category is exposed through `aria-current`.
- Category and question anchors remain useful without JavaScript.
- Heading levels are selected to match the surrounding document outline.
- The standalone page can provide FAQPage structured data.
- Loading navigation is hidden from assistive technology with `aria-hidden` because it is decorative progress UI.

## Operational Guidance

When integrating Faq Section:

1. Implement `GET /api/faqs` or configure `EndpointsRuntime.faqsUrl`.
2. Return an object with a `faqs` array, not a bare array.
3. Preserve the desired display order in the response.
4. Provide stable FAQ identifiers for item deep links and accordion keys.
5. Use `initialFaqs` for SSR-resolved standalone pages.
6. Enable JSON-LD only for the canonical surface.
7. Pass both entity fields together when entity scoping is intended.
8. Set `skeletonShape` and `skeletonNav` when the host knows the category structure before loading.
9. Provide an explicit `aside` when the host needs to replace the assistant card.
10. Keep the host's page shell outside `FaqSection` unless using `FaqDocumentPage`.

## Failure Modes and Safeguards

| Condition | Result |
| --- | --- |
| FAQ request errors | The section renders nothing. |
| FAQ response has zero records | The section renders nothing. |
| `entityType` is supplied without a valid `entityId` | The request falls back to non-entity behavior. |
| No assistant runtime or no page topic | The automatic ask card is omitted. |
| `ask={false}` | The automatic ask card is disabled. |
| Explicit `aside` is supplied | The aside replaces the ask card. |
| Only one named category exists | No category jump navigation is rendered. |
| Uncategorized records exist | They render last without a category heading. |
| FAQ answer contains a script-closing sequence | JSON-LD serialization protects the script element. |

## Summary

Faq Section is a host-controlled FAQ content system rather than a data service. `FaqSection` owns fetching, grouping, navigation, loading, and rendering; `FaqDocumentPage` adds standalone page chrome; `FaqAskCard` connects contextual FAQ content to the assistant; and `json-ld` provides reusable structured-data generation. Together they allow the same FAQ data and interaction model to be used consistently across standalone pages, entity views, and page-specific embeds.