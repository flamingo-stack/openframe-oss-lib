# Types Faq

The Types Faq module defines the shared TypeScript contract for written frequently asked questions in OpenFrame's frontend library. Its single exported interface, `Faq`, models content that can be rendered as an FAQ or represented in FAQPage structured data.

The module is intentionally a data-only boundary. It does not fetch content, render accordions, implement assistant behavior, or define routing. Consumers receive FAQ records and decide how to present, filter, order, or serialize them.

## Module Scope

The Types Faq module is located at `openframe-frontend-core/src/types/faq.ts` and contains one core component:

- `Faq`: the canonical shape of a written question and answer.

The module distinguishes written FAQ content from assistant prompts. A question answered by the assistant, including an “Ask Mingo” quick action, is not represented by `Faq`; that surface is sourced through `AssistantRuntime.askPromptsUrl` instead.

## Architecture Overview

Types Faq sits in the shared frontend type layer. It provides a stable contract between content-producing code and presentation or metadata-producing consumers.

```mermaid
flowchart LR
    ContentSource["FAQ Content Source"] --> FaqRecord["Faq Record"]
    FaqRecord --> FaqSurface["FAQ Accordion"]
    FaqRecord --> StructuredData["FAQPage JSON-LD"]
    FaqRecord --> TopicFilter["Topic Filtering"]
    AssistantPrompts["Assistant Ask Prompts"] --> AssistantSurface["Ask Mingo Surface"]
    FaqRecord -. "separate content model" .-> AssistantSurface
```

### Responsibilities

The module is responsible for:

- Defining the identity of an FAQ through `id`.
- Defining written content through `question` and `answer`.
- Carrying optional placement metadata through `section` and `topics`.
- Preserving editorial ordering with `display_order`.
- Marking publication eligibility with `is_active`.
- Carrying creation and modification timestamps.
- Making the distinction between written FAQ content and assistant prompt content explicit in the source documentation.

The module is not responsible for:

- Loading records from an API or content system.
- Validating HTML, Markdown, or other formatting inside `answer`.
- Sorting or filtering records at runtime.
- Rendering an accordion or generating JSON-LD.
- Resolving topic URLs or section anchors.
- Providing assistant quick actions.

## Faq Interface

`Faq` is a TypeScript interface with required content, lifecycle, and ordering fields plus optional placement metadata.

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

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `number` | Yes | Stable identifier for the FAQ record. |
| `question` | `string` | Yes | The question shown to the reader. |
| `answer` | `string` | Yes | The written answer associated with the question. |
| `section` | `string \| null` | No | Optional section placement. A missing value or `null` means that no section is assigned. |
| `topics` | `string[]` | No | Optional page or page-section topics for which the FAQ is written. An empty array means it is written for no place. |
| `display_order` | `number` | Yes | Editorial ordering value used by consumers when presenting a group of FAQs. |
| `is_active` | `boolean` | Yes | Publication-state flag indicating whether the record is active. |
| `created_at` | `string` | Yes | Creation timestamp in the source representation. |
| `updated_at` | `string` | Yes | Most recent update timestamp in the source representation. |

### Optional Placement Metadata

`section` and `topics` describe where an FAQ belongs, but they serve different purposes:

- `section` is a single optional section value. It may be absent or explicitly `null`.
- `topics` is a list of topic identifiers or paths. The source contract describes values such as `/pricing`, `/careers`, `/`, and section-qualified locations such as `/pricing#ai-token-rates`.
- An omitted `topics` value means the producer did not provide the list. An empty `topics` array is documented as meaning that the FAQ is written for no place.

Consumers should preserve these distinctions when transforming data. In particular, they should not silently convert `null`, an omitted property, and an empty array into the same semantic value if placement behavior depends on that difference.

## Content And Presentation Flow

The normal flow starts with a content record and ends in one or more presentation surfaces. The interface itself remains passive throughout the flow.

```mermaid
flowchart TD
    Source["Written FAQ Record"] --> Shape["Faq Interface"]
    Shape --> ActiveCheck{{"Active?"}}
    ActiveCheck -->|"No"| Exclude["Exclude From Published Surface"]
    ActiveCheck -->|"Yes"| TopicCheck{{"Topic Match?"}}
    TopicCheck -->|"No"| OtherContext["Use In Another Context"]
    TopicCheck -->|"Yes"| Order["Order By display_order"]
    Order --> Accordion["Render Question And Answer"]
    Order --> JsonLd["Build FAQPage JSON-LD"]
```

The checks and transformations in this flow belong to consuming modules. `Faq` only makes the required inputs available.

## Component Interaction

The component interaction model is deliberately small. The shared type is consumed by written-content surfaces, while assistant prompt surfaces use a separate contract.

```mermaid
sequenceDiagram
    participant Producer as Content Producer
    participant Contract as Faq Contract
    participant Renderer as FAQ Renderer
    participant Metadata as Structured Data Builder
    participant Assistant as Ask Mingo Surface
    Producer->>Contract: Provide question, answer, placement, and lifecycle fields
    Contract-->>Renderer: Describe written FAQ record
    Contract-->>Metadata: Describe FAQPage source record
    Renderer->>Renderer: Filter active records and order them
    Metadata->>Metadata: Serialize written questions and answers
    Assistant->>Assistant: Read assistant prompts from AssistantRuntime.askPromptsUrl
    Note over Assistant: Assistant prompts are not Faq records
```

## Lifecycle And Publication Semantics

The lifecycle fields support publication-aware consumers:

1. A producer creates a record with `created_at` and `updated_at` timestamps.
2. Editorial or operational code changes the written content or placement metadata.
3. The producer updates `updated_at` to reflect the latest change.
4. Consumers inspect `is_active` before exposing the record on a published FAQ surface.
5. Consumers use `display_order` to produce a deterministic editorial sequence.

The interface does not define timestamp parsing, timezone rules, update mechanics, or the policy for inactive records. Those decisions must remain in the producer or consumer that owns the workflow.

## FAQ Versus Assistant Prompts

The source contract makes an important domain distinction:

- A written FAQ has a question and a written answer and is suitable for an accordion or FAQPage JSON-LD.
- An assistant prompt is an action or prompt offered to a conversational assistant. It is read from `AssistantRuntime.askPromptsUrl` and is not a written FAQ.

This distinction prevents presentation code from treating every question-like string as indexable FAQ content. It also keeps structured FAQ metadata limited to content that has an authored answer.

## Consumer Guidance

### Rendering An FAQ List

A consumer should generally:

1. Select records appropriate to the current page or topic.
2. Exclude records where `is_active` is false.
3. Sort the remaining records by `display_order`.
4. Render `question` as the question label and `answer` as the written response.
5. Preserve stable identity using `id` when a UI framework requires a list key.

The interface does not require a particular rendering technology or answer format. Treat `answer` according to the content rules of the consuming surface rather than assuming that it is plain text.

### Building FAQPage Metadata

When generating FAQPage JSON-LD, consumers should use only active written FAQ records and map each record's `question` and `answer` into the metadata structure required by the page. Topic and section fields can help select records, but they are not themselves the question-answer payload.

Consumers should also ensure that the structured data matches content visible to users. The `Faq` interface supplies the source values but does not perform schema validation or escaping.

### Selecting By Topic

Topic selection should account for the documented topic forms:

- A page topic such as `/pricing`.
- A root topic such as `/`.
- A section topic such as `/pricing#ai-token-rates`.

Because `topics` is optional, consumers should define an explicit policy for records without topics. The type does not imply that an unscoped FAQ belongs on every page.

## Example Record

The following example illustrates the shape without prescribing a specific API transport or storage format.

```typescript
const faq: Faq = {
  id: 42,
  question: 'How are AI token rates calculated?',
  answer: 'Rates are calculated from the configured model pricing and token usage.',
  section: 'ai-token-rates',
  topics: ['/pricing', '/pricing#ai-token-rates'],
  display_order: 2,
  is_active: true,
  created_at: '2025-01-15T10:00:00Z',
  updated_at: '2025-02-03T14:30:00Z',
};
```

## Validation Considerations

The interface expresses shape, not business validation. Implementations should establish validation rules at the content or API boundary for concerns such as:

- Whether `question` and `answer` may be empty.
- Whether `id` is unique within a collection.
- Whether `display_order` must be non-negative or unique.
- Which timestamp format is accepted.
- Whether topic values must be valid paths or section anchors.
- Whether inactive records may be returned to administrative tooling.
- Whether answer content requires sanitization before rendering.

These rules are intentionally absent from the type so that the shared contract can be used by multiple consumers without embedding a particular backend or presentation policy.

## Dependencies And Packaging

Types Faq has no declared runtime dependencies and no child modules in the supplied module tree. It belongs to the frontend type and schema area of the OpenFrame OSS Library and is published as part of the `@flamingo-stack/openframe-frontend-core` npm package.

The module can therefore be treated as a leaf contract: consumers depend on its data shape, while it does not depend on FAQ rendering, assistant runtime behavior, or a content transport implementation.

## Maintenance Notes

When changing `Faq`, consider the compatibility impact on every consumer that renders written FAQ content or generates structured data. In particular:

- Preserve the distinction between optional and nullable `section`.
- Preserve the documented meaning of omitted versus empty `topics`.
- Avoid renaming serialized fields without coordinating producers and consumers.
- Treat changes to `question`, `answer`, and publication fields as content-contract changes.
- Do not add assistant prompt fields to `Faq`; keep assistant behavior in its own runtime contract.

The source implementation is the TypeScript file `openframe-frontend-core/src/types/faq.ts` in the OpenFrame OSS Library.
