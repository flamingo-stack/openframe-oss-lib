# Faq Components

The Faq Components module provides the reusable FAQ presentation layer in the OpenFrame frontend core library. It combines four responsibilities:

- Rendering FAQ questions grouped by category in accessible accordions.
- Loading FAQ data from host-configured endpoints, while supporting server-side hydration.
- Integrating an optional assistant prompt card with page-topic awareness and lazy question selection.
- Building server-safe `FAQPage` JSON-LD from FAQ records.

The module is implemented in the frontend-core artifact and is intended for both standalone FAQ pages and embedded FAQ sections on product, legal, delivery, release, and onboarding surfaces.

## Module Scope

The module contains four primary source files:

| Source file | Responsibility | Core components |
| --- | --- | --- |
| `faq-ask-card.tsx` | Lazy assistant prompt card beside FAQ content | `FaqAskOptions` |
| `faq-document-page.tsx` | Full-page FAQ shell and page-level configuration | `FaqDocumentPageProps` |
| `faq-section.tsx` | Data loading, grouping, navigation, accordions, skeletons, and topic integration | `FaqSectionProps`, `FaqSkeletonGroup` |
| `json-ld.ts` | Pure server-compatible schema construction | `FaqSchemaOptions` |

The module relies on shared frontend-core contracts for FAQ records, assistant runtime state, endpoint configuration, page topics, loading scopes, navigation, and accordion rendering. Those shared contracts are inputs to this module rather than additional FAQ-specific storage or services.

## Architecture Overview

```mermaid
flowchart TD
    HostPage["Host Page"] --> DocumentPage["FaqDocumentPage"]
    HostPage --> Section["FaqSection"]
    ServerData["SSR FAQ Data"] --> Section
    EndpointRuntime["Endpoints Runtime"] --> Section
    TopicRuntime["Page Topic Runtime"] --> Section
    AssistantRuntime["Assistant Runtime"] --> AskCard["FaqAskCard"]
    Section --> AskCard
    Section --> Grouping["Category Grouping"]
    Grouping --> CategoryNav["Category Jump Navigation"]
    Grouping --> Accordions["FAQ Accordions"]
    Section --> Loading["Loading Skeleton"]
    FaqRecords["Faq Records"] --> JsonLd["FAQ JSON-LD Builder"]
    JsonLd --> SearchSchema["FAQPage Schema"]
```

`FaqDocumentPage` is the composition root for the standalone FAQ experience. It supplies the page shell and title layout, then delegates all question behavior to `FaqSection`. Consumers that already own page chrome can use `FaqSection` directly. Server components can use the pure JSON-LD functions without importing the client rendering path.

## Runtime Data Flow

```mermaid
sequenceDiagram
    participant Host as "Host Page"
    participant Section as "FaqSection"
    participant Runtime as "Endpoint Runtime"
    participant Fetch as "Self Fetch"
    participant Group as "FAQ Grouping"
    participant View as "Accordion View"

    Host->>Section: Pass configuration and optional initialFaqs
    Section->>Runtime: Read configured FAQ endpoint
    Section->>Fetch: Request FAQ data when initial data is absent
    Fetch-->>Section: Return faqs response or error
    Section->>Group: Group records by section
    Group-->>View: Supply ordered category groups
    View-->>Host: Render category navigation and accordions
```

The request URL is composed from the endpoint, optional entity scope, optional result count, and the current page topic. Entity-scoped requests use `entityType` and `entityId`; topic filtering is applied to platform-level FAQ requests and is omitted for entity-scoped requests. If the fetch fails or returns no FAQ records, the section renders nothing rather than an error banner or empty shell.

## Faq Section

`FaqSection` is the module's main rendering surface. It supports three common modes:

1. **Standalone FAQ list**: pass `wholeList` and usually provide `initialFaqs` from server-side resolution.
2. **Entity FAQ block**: pass both `entityType` and `entityId` to fetch FAQs associated with an entity.
3. **Page-topic FAQ block**: omit entity scope so the current page topic narrows the request and the assistant card uses the same topic.

### Configuration

`FaqSectionProps` exposes the following behavior:

- `initialFaqs`: SSR-hydrated records. When supplied, the initial client request is skipped according to the `useSelfFetch` contract.
- `entityType` and `entityId`: paired entity filters. A partial pair falls back to the general FAQ endpoint.
- `heading`: `undefined` renders the default FAQ heading, `null` indicates that the host owns the page heading, and a React node allows a host-defined heading.
- `id` and `className`: identify and style the rendered section.
- `showTopic`: controls whether the page-topic label is shown below the heading. The section also writes the topic to `data-faq-topic`.
- `wholeList`: prevents page-topic filtering for the complete FAQ hub list.
- `minResults`: maps to the endpoint's `count` parameter.
- `apiBaseUrl`: prefixes the default `/api/faqs` route for reverse-proxy or third-party embed scenarios.
- `aside`: supplies a custom block beside the questions and takes precedence over the assistant card.
- `ask`: enables, disables, or configures the assistant card.
- `skeletonShape` and `skeletonNav`: describe the loading layout before the FAQ records arrive.

The host application must implement `GET /api/faqs` unless it provides an alternate endpoint through the endpoint runtime or `apiBaseUrl`.

### Endpoint Selection

The endpoint is selected in this order:

1. `apiBaseUrl` plus `/api/faqs`, when `apiBaseUrl` is explicitly provided.
2. `EndpointsRuntime.faqsUrl`, when configured by the host.
3. The same-origin `/api/faqs` path.

The resulting request is built with the shared suggestion URL helper. The response shape is expected to contain a `faqs` array of `Faq` records.

### Grouping and Ordering

FAQ records are grouped by the trimmed `faq.section` value. The grouping behavior has several deliberate guarantees:

- Named categories retain the first-seen order from the server response.
- Questions retain their order within each category.
- Records without a non-empty section are collected into one uncategorized group.
- The uncategorized group is rendered last and has no category heading or navigation pill.
- Each named category receives its own accordion and section anchor.

This makes the server's display order the source of truth while keeping category navigation deterministic.

### Category Navigation and Deep Links

When two or more named categories exist, `FaqSection` renders a category navigation row. Each category is represented by an in-page link whose slug is derived from the category name.

Category navigation supports:

- Crawlable hash links that work without JavaScript.
- Same-page navigation with a sticky-header offset.
- URL hash synchronization using replacement history, so category clicks do not create unnecessary browser history entries.
- Scroll-spy highlighting for the category currently near the top of the viewport.
- Back, forward, and manually edited hash values.

FAQ item hashes can identify a question directly. When an item hash is detected, the matching accordion is remounted with that question in its default-open set. The scroll-to-hash behavior waits for fetched content and accordion expansion so the final position accounts for the expanded answer.

```mermaid
flowchart TD
    UrlHash["URL Hash"] --> ParseHash["Parse FAQ Hash"]
    ParseHash --> SectionHash{{"Category Hash?"}}
    SectionHash -->|"Yes"| CategoryTarget["Select Category and Scroll"]
    SectionHash -->|"No"| ItemHash{{"Question Hash?"}}
    ItemHash -->|"Yes"| OpenQuestion["Open Matching Accordion"]
    OpenQuestion --> QuestionTarget["Scroll to Expanded Question"]
    ItemHash -->|"No"| NoAction["Keep Current View"]
    CategoryTarget --> ActivePill["Update Active Category Pill"]
```

### Layout Modes

Without an aside, the category navigation appears above the stacked question groups. With an aside, the heading and category navigation occupy the left column, the questions occupy the right column on large content layouts, and the aside appears below the left column. On narrow layouts the content collapses to one column.

The loaded layout and loading layout share the same structural arrangement. This minimizes movement when data arrives and keeps assistant or custom aside content in a stable position.

## Loading Behavior

`FaqSection` renders a loading skeleton while its request is pending or while the surrounding loading scope suppresses fetching. It returns no visible section when the request fails or when the final FAQ list is empty.

`FaqSkeletonGroup` describes one loading group:

- `heading` indicates whether the group has a category heading placeholder.
- `rows` controls the number of accordion rows.
- `phoneLines` controls the repeating line pattern used by phone-sized row skeletons.

A `FaqSkeletonShape` is an ordered list of these groups. When no shape is supplied, the section uses one unnamed group with a typical number of FAQ rows. When `skeletonNav` is enabled, the loading state includes a single non-wrapping row of category-pill placeholders even before the loaded category count is known.

The skeleton preserves the heading, topic label, question stack, category navigation position, and aside position of the eventual content. This is especially important for standalone pages and embeds where layout shift would otherwise move surrounding content.

## Faq Ask Card

`FaqAskCard` adapts the shared assistant prompt surface into a card displayed beside FAQ questions. It is shown only when both conditions are true:

- The assistant runtime provides an available chat, including a name and opener.
- The current page has a topic.

A custom `aside` replaces the card, and `ask={false}` disables it.

`FaqAskOptions` controls:

- `exclude`: question IDs that must not be offered. `null` means the card waits rather than excluding a set.
- `count`: the number of suggested questions, otherwise the assistant runtime or library default is used.
- `title` and `description`: card copy, with `{assistant}` available in the title for assistant-name substitution.
- `onOpen`: the callback used to open the relevant chat from this card.

The card uses an intersection observer with a `600px` root margin. It enables prompt selection once the card approaches the viewport and only enables that selection once. Consequently, visitors who never reach the FAQ do not cause an unnecessary suggestion request, while the card has time to load before it becomes visible.

```mermaid
stateDiagram-v2
    [*] --> Waiting
    Waiting --> NearViewport: Card enters 600px preload margin
    NearViewport --> Selecting: Mark card as reached
    Selecting --> ShowingPrompts: Assistant prompt request resolves
    ShowingPrompts --> ShowingPrompts: User opens assistant
```

## Faq Document Page

`FaqDocumentPage` is the complete `/faqs` page composition. It prevents hosts from having to assemble page chrome around a bare FAQ section.

Its responsibilities are:

- Render `PageShell` by default, or render only the content padding box when `shell={false}`.
- Render the page title and optional subtitle through `PageLayout`.
- Apply the host-provided help-center title size.
- Configure a default back button labeled `Back to home`, unless the host hides it or supplies custom text and a route.
- Pass SSR-resolved FAQ records and section configuration through to `FaqSection`.
- Set `heading={null}` so category headings become `h2` elements directly beneath the page title's `h1`.
- Use the canonical FAQ title when no custom title is supplied.

The page owns the document-level heading. Embedded sections generally use the default section heading and render categories as nested headings instead. This keeps the document outline appropriate in both contexts without changing the visual category styling.

## FAQ JSON-LD

`json-ld.ts` is intentionally independent of React and client-only dependencies. It can be imported from a server component through the FAQ subpath without pulling the client component graph into the server bundle.

`FaqSchemaOptions` supports optional schema `name`, `description`, and `url` overrides. `baseFaqSchema` creates the common `FAQPage` object, while `buildFaqJsonLdFromFaqs` adds one `Question` entity per FAQ record.

FAQ answers are stored as Markdown. Before being placed in JSON-LD, each answer is converted to plain text so the schema describes the text a reader sees rather than exposing Markdown syntax.

```json
{
  "@context": "https://schema.org",
  "@type": "FAQPage",
  "name": "Frequently asked questions",
  "description": "Answers to common questions.",
  "mainEntity": [
    {
      "@type": "Question",
      "name": "Example question",
      "acceptedAnswer": {
        "@type": "Answer",
        "text": "Plain text answer"
      }
    }
  ]
}
```

The schema builder does not fetch data. The host is responsible for resolving the platform-scoped FAQ records and passing them to `buildFaqJsonLdFromFaqs`.

## Component Interaction Rules

The following rules summarize the intended integration contract:

1. Use `FaqDocumentPage` when the module should own the full FAQ page shell.
2. Use `FaqSection` when the host already owns the page container or needs an embedded FAQ block.
3. Supply `initialFaqs` when the host has already resolved server-side, platform-scoped data and wants to avoid a duplicate client request.
4. Supply both entity scope fields for entity-attached FAQs.
5. Use `wholeList` for the complete FAQ hub so the current page topic does not narrow the list.
6. Let the section derive its topic from the page-topic runtime when rendering page-specific FAQs.
7. Prefer `aside` for a host-owned companion block; otherwise configure `ask` for the assistant card.
8. Define `skeletonShape` when the host knows the category and row structure in advance and wants the loading state to match it.
9. Build FAQ JSON-LD on the server from the same resolved records used to hydrate the standalone page.

## Accessibility and SEO Considerations

- Category navigation uses labeled in-page navigation and current-state indication for the active category.
- Category headings provide semantic grouping rather than relying on visual labels alone.
- The standalone page owns one document-level `h1`; category headings are nested beneath it.
- Embedded sections can provide their own heading, causing category headings to nest below that heading.
- FAQ item deep links can open the referenced question automatically.
- The JSON-LD builder emits a standard `FAQPage` structure with plain-text answers.
- Loading regions expose a loading label while content is being fetched.
- Empty and failed requests degrade silently, avoiding misleading empty or broken FAQ containers.

## Data and Dependency Boundaries

Faq Components is a presentation and integration module. It does not define the FAQ persistence model, API handler, assistant backend, or page-topic registry. Those responsibilities remain with the host application and shared frontend-core services.

The module consumes:

- `Faq` records containing question, answer, identifier, and optional section data.
- A host FAQ endpoint returning a `faqs` array.
- Endpoint runtime configuration for alternate FAQ URLs.
- Page-topic runtime state for page-specific filtering and labels.
- Assistant runtime state for chat availability and opening behavior.
- Shared accordion, loading, navigation, and Markdown-to-plain-text utilities.

This separation lets the same module run in the standalone FAQ hub, reverse-proxy embeds, entity pages, and page-specific FAQ placements without duplicating rendering logic.

## Failure and Edge Cases

- **No endpoint configured**: the same-origin `/api/faqs` path is used.
- **Only one entity scope field supplied**: the request is treated as a general FAQ request.
- **No page topic**: topic filtering and the assistant card are unavailable, but the FAQ list can still render.
- **No assistant runtime**: the FAQ remains a single-column list unless a custom aside is supplied.
- **No FAQ records**: the section returns `null` and does not leave an empty shell.
- **Fetch error**: the section returns `null` and does not expose an error banner.
- **Uncategorized records**: they render last without a category heading or jump-navigation pill.
- **Hash points to a missing item or section**: normal FAQ rendering remains intact and no matching accordion is opened.
- **Empty skeleton shape**: the default skeleton shape is used to ensure a visible loading structure.

## Testing and Maintenance Guidance

Changes to this module should preserve the shared rendering path between standalone and embedded FAQ surfaces. In particular, verify that:

- SSR hydration does not trigger a duplicate initial request.
- Changing topics does not display the previous topic's records while the new request is pending.
- Category order and question order remain stable.
- Category and item hashes work on initial load, soft navigation, and browser back or forward navigation.
- Accordion state remains stable when category navigation changes, while item-hash changes remount only the necessary accordion state.
- The loading skeleton maintains the loaded layout's major dimensions.
- The assistant card does not request suggestions until it approaches the viewport.
- Server-side JSON-LD imports remain free of client-only dependencies.
- Markdown answers are converted to plain text before entering structured data.
