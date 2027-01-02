# Chat Ref Types

The Chat Ref Types module defines the frontend contract for a record reference used by chat cards, chips, and related entity-rendering surfaces. Its single exported interface, `ChatRef`, carries the identity and presentation metadata for a record named by a `chat-protocol/record-link` URI.

The module is intentionally model-only. It does not enumerate entity types, resolve records, compose links, select icons, or render cards. The host application owns those behaviors and supplies the renderer used by the chat UI.

## Module Scope

Chat Ref Types sits in the chat portion of the `openframe-frontend-core` package. It is a narrow boundary between protocol-derived record references and host-specific presentation logic:

- It preserves the opaque entity type and primary-key value.
- It stores the title and resolved URL available to the chat experience.
- It carries optional values derived in memory, such as source repository, target platform, and ClickUp address.
- It provides optional preview and metadata fields for host renderers.
- It supplies a stable fallback title when a host renderer cannot handle an entity type.

The module has one core component:

| Component | Kind | Responsibility |
| --- | --- | --- |
| `ChatRef` | TypeScript interface | Describes a record reference and the information available for rendering it |

## Architecture Overview

The interface is placed at the boundary between chat protocol handling and the consuming host. The OSS library transports the reference shape but remains agnostic about the host's RAG vocabulary and visual design.

```mermaid
flowchart LR
    Protocol["Chat Protocol Record Link"] --> Resolver["Chat Reference Resolver"]
    Resolver --> ChatRef["ChatRef Contract"]
    ChatRef --> Card["Record Card or Chip"]
    Host["Host Entity Renderer"] --> Card
    ChatRef -.-> Host
    Unknown["Unknown Entity Type"] --> Fallback["Title Fallback"]
    ChatRef --> Unknown
    Fallback --> Card
```

The dashed relationship represents dependency rather than a call performed by the interface. A host renderer reads the `ChatRef` value and decides whether it can produce an entity-specific card. If it cannot, the title remains available for fallback rendering.

## Core Contract

`ChatRef` contains required identity and display fields, plus optional values that enrich rendering when they are known.

```typescript
export interface ChatRef {
  type: string;
  sourceRepo?: string;
  id: string;
  title: string;
  url: string | null;
  targetPlatform?: string | null;
  clickupUrl?: string | null;
  date?: string;
  preview?: string;
  metadata?: Record<string, unknown>;
}
```

### Required Fields

#### `type`

The entity type from the host's RAG configuration, such as `webinar` or `customer_interview`. Chat Ref Types treats this value as opaque. The library must not assume a fixed set of entity types or attach behavior to a particular string.

The host uses `type` to select an entity-specific renderer, formatting policy, or card layout.

#### `id`

The primary-key value for the referenced record. It is an opaque string to downstream consumers and should be passed through without imposing a numeric or provider-specific interpretation.

#### `title`

The display title for the record. It is also the fallback label when a host renderer returns no entity-specific view, for example when the host does not recognize `type`.

#### `url`

The resolved external URL for the record, or `null` when the entity has no public link. Consumers should distinguish an explicitly unavailable URL from a missing field: `url` is always present in the contract, while some other link-related values are optional.

### Optional Fields

#### `sourceRepo`

The `RagTableConfig.id` associated with a known row. It can drive host-owned icon and label lookup. This field is derived in memory and is not carried on the wire.

#### `targetPlatform`

The platform that owns `url`, as answered by the host's composer. It may be absent or explicitly `null`. Like `sourceRepo`, it is derived in memory and is not a wire-level field.

#### `clickupUrl`

The ClickUp task address supplied by the record row. It is intended for a record menu or a task-specific action. It must not be composed from the other fields.

#### `date`

An optional ISO date representing the entity's canonical time. The interface does not prescribe timezone conversion, display formatting, or whether the date is shown.

#### `preview`

Optional PII-sanitized hover text. The producer is responsible for sanitization; consumers should treat the value as display-ready preview content rather than raw record data.

#### `metadata`

An optional keyed map of type-specific extras. The host renderer may read known keys for a particular entity type. Since values are `unknown`, consumers must validate or narrow each value before using it.

## Data Provenance

A `ChatRef` combines values with different origins. Keeping those origins distinct is important when extending the contract or troubleshooting a card.

```mermaid
flowchart TD
    Message["Chat Message"] --> SourcePart["Message Source Part"]
    SourcePart --> TitleUrl["Title and URL"]
    RecordRow["Resolved Record Row"] --> RowValues["ID, Date, Preview, Metadata"]
    RagConfig["Host RAG Configuration"] --> TypeValue["Opaque Type"]
    RagConfig --> RepoValue["Source Repository"]
    Composer["Host URL Composer"] --> PlatformValue["Target Platform"]
    RecordRow --> ClickupValue["ClickUp URL"]
    TypeValue --> Ref["ChatRef"]
    RepoValue --> Ref
    RowValues --> Ref
    TitleUrl --> Ref
    PlatformValue --> Ref
    ClickupValue --> Ref
```

The title and URL are associated with the message's source part for the same URI. If that source part does not provide them, the link label is used as the title fallback. The interface itself does not perform this lookup; it represents the result after the host's resolution process.

## Reference Resolution Flow

A typical reference lifecycle proceeds from a protocol link to a rendered card or chip.

```mermaid
sequenceDiagram
    participant Message as Chat Message
    participant Resolver as Host Resolver
    participant Ref as ChatRef Value
    participant Renderer as Host Renderer
    participant UI as Chat Card or Chip
    Message->>Resolver: Read record-link URI
    Resolver->>Resolver: Match source part with the same URI
    Resolver->>Resolver: Resolve row and host-specific fields
    Resolver->>Ref: Build ChatRef
    Ref->>Renderer: Provide opaque reference data
    alt Renderer supports the entity type
        Renderer->>UI: Render entity-specific view
    else Renderer returns null
        Renderer->>UI: Render title fallback
    end
```

The renderer is deliberately outside the interface. This allows a host to add support for new entity types without changing the OSS library's type vocabulary.

## Rendering Responsibilities

### Responsibilities of the Host

The host application or consuming product is responsible for:

1. Defining the vocabulary represented by `type`.
2. Resolving a record-link URI against message source data and available rows.
3. Supplying the renderer to the chat message surface.
4. Interpreting `sourceRepo` for icon and label lookup.
5. Validating and interpreting keys in `metadata`.
6. Deciding how to display `date`, `preview`, and platform-specific links.
7. Handling unsupported or deleted entity types.

### Responsibilities of Chat Ref Types

The module is responsible for declaring a shared, serializable-in-memory shape that carries those values between chat resolution and rendering. It does not validate host-specific values at runtime and does not make network requests.

## Field Semantics And Invariants

The following invariants should be preserved by producers and consumers:

| Field | Invariant or interpretation |
| --- | --- |
| `type` | Opaque host-defined string; do not hard-code the entity catalog in the library |
| `sourceRepo` | Optional in-memory lookup identifier; absence does not imply an unknown record |
| `id` | Opaque primary-key string; do not coerce it to a number |
| `title` | Always available for display and fallback rendering |
| `url` | Always present; `null` means no public URL is available |
| `targetPlatform` | Optional and nullable host-composer result |
| `clickupUrl` | Optional and nullable row-provided task address; never synthesize it |
| `date` | Optional ISO date; formatting is a consumer concern |
| `preview` | Optional sanitized hover text |
| `metadata` | Optional type-specific values requiring consumer-side narrowing |

The distinction between optional and nullable fields is intentional. `url` is required because every reference has a known URL outcome, even when that outcome is no public link. The in-memory enrichment fields may be omitted when the relevant resolution step did not produce a value, and nullable fields can explicitly represent an unavailable value.

## Consumer Pattern

A renderer should branch on the opaque type, validate any type-specific data, and retain the title fallback. The following example illustrates the expected shape without defining an entity vocabulary for the library.

```typescript
function renderChatRef(ref: ChatRef): CardView | null {
  const specializedView = renderKnownEntity(ref.type, ref);

  if (specializedView !== null) {
    return specializedView;
  }

  return renderFallbackCard({
    title: ref.title,
    url: ref.url,
    preview: ref.preview,
  });
}
```

A consumer should avoid assuming that `metadata` has the same shape for every value of `type`:

```typescript
function readOptionalLabel(ref: ChatRef): string | undefined {
  const value = ref.metadata?.label;
  return typeof value === "string" ? value : undefined;
}
```

These examples show consumer behavior only. The Chat Ref Types module does not export `CardView`, `renderKnownEntity`, or `renderFallbackCard`.

## Compatibility And Evolution

`ChatRef` is a public frontend contract within the `openframe-frontend-core` package. Changes should preserve the host boundary:

- Add new enrichment fields as optional unless every producer can provide them.
- Keep host-specific entity names in `type` rather than turning them into a library-owned union.
- Use `unknown` for new type-specific maps when the library cannot guarantee a common shape.
- Preserve `title` and `url` semantics so unsupported entities remain usable.
- Do not remove or rename fields without checking consumers across the frontend package and downstream applications.
- Treat fields marked as in-memory-only as derived values, not protocol requirements.

Making `type` a closed union would couple the OSS library to one host's RAG configuration and would prevent consumers from introducing new record kinds independently. The current string-based contract is therefore a deliberate extensibility mechanism.

## Testing And Validation Guidance

Tests around Chat Ref Types should focus on contract behavior at the boundaries where values are assembled and consumed:

- A record with a public URL preserves the URL and its optional platform information.
- A record without a public URL retains `url: null` and remains renderable by title.
- A missing specialized renderer still produces a title-based fallback.
- Source-part values are preferred when resolving a title and URL for the matching URI.
- `sourceRepo`, `targetPlatform`, and `clickupUrl` remain optional in-memory enrichments.
- Metadata consumers safely narrow `unknown` values before use.
- New opaque entity types can pass through without modifying the library interface.
- Preview text is treated as sanitized display content.

## Operational Summary

Chat Ref Types is a small but important contract module. It lets the chat system carry a record reference from protocol resolution to a host-owned card or chip renderer while keeping entity knowledge outside the OSS library. Its required fields guarantee identity and fallback display, while its optional fields preserve the contextual information needed for richer host experiences.

The key design principle is separation of concerns: Chat Ref Types defines what is known about a referenced record, and the host decides what that record means and how it should look.
