# Types Faq

The Types Faq module defines the canonical TypeScript model for a published frequently asked question in OpenFrame Frontend Core. Its single exported interface, `Faq`, carries the content, placement, ordering, publication state, and timestamps needed by FAQ presentation surfaces.

The model is intentionally focused on written FAQ content. It is not the contract for conversational prompts: the source documentation explicitly distinguishes a written FAQ from an “Ask Mingo” quick action, which is obtained through the assistant runtime.

## Module Scope

The Types Faq module contains one core component:

- `Faq` — the record shape for a question and its Markdown answer.

The interface is consumed by the broader frontend package and can support the FAQ component family, including FAQ sections, FAQ document pages, and FAQ JSON-LD generation. Those presentation components decide how a record is rendered; `Faq` describes the data they receive.

## Architecture Overview

Types Faq sits at the boundary between FAQ data sources and multiple frontend representations. A single record can be used to render an accordion-style section, a document-oriented FAQ page, and structured FAQ metadata without changing the underlying shape.

```mermaid
flowchart LR
    Source["FAQ Data Source"] --> Model["Faq Interface"]
    Model --> Section["FAQ Section"]
    Model --> Document["FAQ Document Page"]
    Model --> JsonLd["FAQ JSON-LD"]
    Assistant["Assistant Runtime"] --> Ask["Ask Mingo Quick Actions"]
    Model -.->|"Separate Concern"| Ask
```

The dashed relationship is deliberate: a written `Faq` record is not an assistant prompt. Conversational “ask” behavior is configured through the assistant runtime rather than represented by this interface.

## Data Model

The `Faq` interface is defined in `openframe-frontend-core/src/types/faq.ts`:

```typescript
export interface Faq {
  id: number;
  question: string;
  answer: string;
  section?: string | null;
  topics?: string[];
  display_order: number;
  is_active: boolean;
  created_at: string;
  updated_at: string;
}
```

### Field Reference

| Field | Type | Required | Description |
| --- | --- | --- | --- |
| `id` | `number` | Yes | Stable identifier for the FAQ record. |
| `question` | `string` | Yes | The question shown to readers. |
| `answer` | `string` | Yes | The written answer, expressed as Markdown. |
| `section` | `string \| null` | No | Optional section label or grouping value. It may be omitted or explicitly set to `null`. |
| `topics` | `string[]` | No | Optional page-topic associations. A topic can identify a page such as `/pricing`, `/careers`, or `/`, or a section such as `/pricing#ai-token-rates`. |
| `display_order` | `number` | Yes | Ordering value used to arrange FAQs within a presentation context. |
| `is_active` | `boolean` | Yes | Publication-state flag indicating whether the record is active. |
| `created_at` | `string` | Yes | Creation timestamp in the source-system representation. |
| `updated_at` | `string` | Yes | Most recent update timestamp in the source-system representation. |

## Content Semantics

### Question And Answer

`question` is the reader-facing prompt. `answer` is the corresponding written response and supports Markdown, so consumers should treat it as authored content rather than plain text.

Because the answer is Markdown, a rendering surface should apply its normal Markdown pipeline and security policy. The type does not itself sanitize, parse, or render the answer.

### Sections And Topics

`section` and `topics` provide two different kinds of placement metadata:

- `section` is a local grouping value for organizing records within a page or FAQ collection.
- `topics` identifies the page or page section for which the FAQ is written.

`topics` is optional and can be an empty array. An empty array means the FAQ is written for no place, while omitted topics indicate that the field was not supplied by the source. Consumers should avoid treating the two states as automatically equivalent if they preserve source-level semantics.

A topic may be a path or a path with a hash fragment. The interface does not constrain topic syntax beyond `string[]`; routing and matching rules belong to the consumer.

### Publication And Ordering

`is_active` allows consumers to distinguish published or enabled records from inactive records. The interface does not prescribe where filtering occurs. A data-access layer may filter inactive records before delivery, or a presentation layer may filter them before rendering.

`display_order` is an explicit ordering value. Consumers should sort by it when presenting a sequence and use `id` only as a stable identifier, not as an implicit ordering substitute.

## Data Flow

The following flow shows how a source record becomes visible written FAQ content while preserving the module’s separation from assistant prompts.

```mermaid
flowchart TD
    Fetch["Fetch FAQ Records"] --> Normalize["Normalize Faq Values"]
    Normalize --> Active{{"Is Active?"}}
    Active -->|"No"| Exclude["Exclude From Published View"]
    Active -->|"Yes"| Topic["Match Page Topics"]
    Topic --> Order["Sort By Display Order"]
    Order --> Render["Render Markdown Answer"]
    Render --> Surface["Display FAQ Surface"]
    Surface --> Metadata["Build FAQ Structured Metadata"]
    AskPrompt["Read Assistant Ask Prompts"] --> Chat["Render Conversational Quick Action"]
```

The flow does not require every consumer to implement every step. For example, a back-office editor may display inactive records, while a public FAQ page generally presents only active records.

## Component Interaction

The core interaction is data-oriented: the `Faq` record is passed to specialized presentation components, each of which selects the fields it needs.

```mermaid
sequenceDiagram
    participant Data as FAQ Data Source
    participant Model as Faq Model
    participant Section as FAQ Section
    participant Page as FAQ Document Page
    participant SEO as FAQ JSON-LD
    Data->>Model: Provide question, answer, placement, and state
    Model->>Section: Supply active ordered records
    Section->>Section: Render question and Markdown answer
    Model->>Page: Supply records for a document view
    Page->>Page: Group records by section or topic
    Model->>SEO: Supply question and answer pairs
    SEO->>SEO: Emit structured FAQ metadata
```

The interface does not own these interactions. It provides a shared compile-time contract so the presentation surfaces can agree on the shape of FAQ data.

## Processing Rules

A typical consumer can process records using the following rules:

1. **Identify the record** with `id`.
2. **Filter publication state** according to the surface’s visibility policy and `is_active`.
3. **Select placement** using `topics` and, where applicable, `section`.
4. **Order records** by `display_order`.
5. **Render `question`** as the visible question label.
6. **Render `answer`** through the application’s Markdown renderer.
7. **Use timestamps** for cache invalidation, synchronization, auditing, or freshness displays as needed.

```mermaid
flowchart TD
    Start["Receive Faq Record"] --> State["Check is_active"]
    State -->|"Inactive"| Hidden["Keep Out Of Public Surface"]
    State -->|"Active"| Placement["Resolve section And topics"]
    Placement --> Sequence["Apply display_order"]
    Sequence --> Question["Display question"]
    Question --> Answer["Render Markdown answer"]
    Answer --> Complete["FAQ Entry Ready"]
```

## Example Record

The following example illustrates a topic-scoped FAQ with Markdown content.

```typescript
const faq: Faq = {
  id: 42,
  question: 'How are AI token rates calculated?',
  answer: 'Rates are based on the selected model and its input and output token prices.',
  section: 'Pricing',
  topics: ['/pricing', '/pricing#ai-token-rates'],
  display_order: 3,
  is_active: true,
  created_at: '2025-01-15T10:30:00Z',
  updated_at: '2025-02-01T14:00:00Z',
};
```

A record without a section can still be valid:

```typescript
const ungroupedFaq: Faq = {
  id: 43,
  question: 'Where can I learn more?',
  answer: 'Read the product documentation for additional details.',
  section: null,
  topics: [],
  display_order: 4,
  is_active: true,
  created_at: '2025-01-16T10:30:00Z',
  updated_at: '2025-01-16T10:30:00Z',
};
```

## Validation And Integration Guidance

The interface provides compile-time structure, but it does not perform runtime validation. Integrations should validate external data before treating it as a `Faq`, especially when records come from an API, CMS, or persisted store.

Recommended checks include:

- `id` is a number and is stable for the record’s lifetime.
- `question` and `answer` are strings.
- `section` is absent, a string, or `null`.
- `topics`, when present, is an array of strings.
- `display_order` is numeric and suitable for sorting.
- `is_active` is a boolean.
- `created_at` and `updated_at` are present strings in the source system’s timestamp format.

The timestamp fields are typed as `string`, not as `Date`. Consumers should parse them only at the boundary where date operations are required and should preserve the original string when passing data between typed layers.

## Relationship To Nearby Types

Types Faq is one of the domain type modules in OpenFrame Frontend Core. It is narrower than the FAQ component contracts: the `Faq` interface represents content data, while component prop types describe rendering configuration and UI behavior.

The module tree also identifies an FAQ component family with contracts for FAQ sections, FAQ document pages, and JSON-LD. Those components can use `Faq` records as input, but their props and rendering concerns should remain separate from the persisted or transported FAQ shape.

Likewise, assistant-related runtime types and chat quick-action types describe conversational behavior. They should not be extended into `Faq` merely because both may be phrased as questions.

## Design Constraints

- Keep `answer` as Markdown content and do not silently reinterpret it as plain text.
- Preserve the distinction between an omitted `section` and an explicit `null` when source fidelity matters.
- Treat `topics` as optional placement metadata, not as a routing implementation.
- Use `is_active` for publication state rather than inferring activity from timestamps.
- Use `display_order` for presentation order rather than relying on `id`.
- Keep written FAQ records separate from assistant quick actions.
- Do not add rendering, fetching, routing, or sanitization behavior to the data interface.

## Summary

Types Faq is a small but central contract for written FAQ content. Its `Faq` interface unifies question-and-answer data with optional grouping, page targeting, ordering, publication state, and lifecycle timestamps. This makes the same record suitable for FAQ presentation and structured metadata while preserving a clear boundary between static written content and conversational assistant prompts.
