# Chat Protocol Core

The Chat Protocol Core module is the transport-neutral contract and state machinery for OpenFrame chat. It defines the message and part model, validates and decodes incoming streams and persisted history, accumulates UI chunks into immutable message state, writes compatible Server-Sent Event streams, and supplies shared contracts for citations, record links, tools, approvals, playbooks, progress, and attachments.

The module lives under `openframe-frontend-core/src/chat-protocol` and is consumed by the surrounding frontend chat components, hooks, NATS integration, and host-specific chat runtimes. It is server-safe: the core protocol files do not require React or browser APIs, except where stream encoding and decoding use standard `TextEncoder` and `TextDecoder` APIs.

The published frontend package is `@flamingo-stack/openframe-frontend-core` version `0.0.108`. The repository also publishes the Rust and Maven artifacts described by the repository ecosystem metadata, but this module is part of the frontend package.

## Purpose and Responsibilities

Chat Protocol Core establishes one canonical interpretation of a chat turn across several boundaries:

- **Wire transport:** AI SDK-compatible UI message chunks encoded as SSE events.
- **Live transports:** hub streams, Mingo NATS chunks, and GraphQL-backed persisted rows.
- **History:** stored message rows and paginated GraphQL connections.
- **State reduction:** immutable message updates with sequence-based replay protection.
- **Product features:** citations, record links, approvals, playbooks, progress, ticket events, memory, and attachments.
- **Rendering inputs:** normalized parts and metadata that chat UI components can consume without reimplementing protocol rules.

The central invariant is that a stored row and a live message are assembled using the same part semantics. The UI can therefore render a message after a reload in the same conceptual form that it displayed while the answer streamed.

## Architecture Overview

```mermaid
flowchart LR
    Hub["Hub UI Stream"] --> Decoder["UI Chunk Decoder"]
    Nats["Mingo NATS Events"] --> MingoDecoder["Mingo Decoder"]
    Graphql["GraphQL History Rows"] --> MingoDecoder
    MingoDecoder --> Entry["Chat Stream Entry"]
    Decoder --> Chunks["UI Chunks"]
    Entry --> Chunks
    Chunks --> Accumulator["Chunk Accumulator"]
    Accumulator --> Messages["Chat Messages"]
    History["Stored Parts"] --> StoredReader["Stored Message Reader"]
    StoredReader --> Messages
    Writer["UI Message Writer"] --> Sse["SSE Response"]
    Writer --> StoredParts["Storable Parts"]
    Messages --> Render["Chat UI and Hooks"]
    Protocol["Hub Contracts"] -.-> Decoder
    Protocol -.-> MingoDecoder
```

### Canonical Data Flow

A live answer typically follows this sequence:

1. A host opens a stream or subscribes to Mingo events.
2. The transport decoder validates raw input and emits `UiChunk` values.
3. The reducer applies each entry to the message identified by the wire state.
4. Text, reasoning, sources, tool calls, approvals, and data parts are merged according to their type-specific rules.
5. Transient chunks update working UI state but are not persisted as message parts.
6. On completion, `storablePartsOf` removes live-only state and joins adjacent text parts where appropriate.
7. History readers parse the stored representation back into the same `ChatMessage` shape.

```mermaid
sequenceDiagram
    participant Host as "Chat Host"
    participant Transport as "Transport"
    participant Decoder as "Protocol Decoder"
    participant Reducer as "Chunk Reducer"
    participant View as "Chat View"
    participant Store as "History Store"
    Host->>Transport: Send message or subscribe
    Transport->>Decoder: Raw SSE, NATS, or GraphQL data
    Decoder->>Reducer: Validated UiChunk values
    Reducer->>View: Immutable ChatMessage updates
    Reducer->>Store: Storable parts on completion
    Store-->>Decoder: Persisted rows on reload
    Decoder-->>View: Reconstructed ChatMessage history
```

## Core Contracts

### Chat Messages and Parts

`chat-message.ts` defines `ChatMessage`, `ChatPart`, and the feature-specific part types. A message has an `id`, a role, optional metadata, and an ordered `parts` array. There is intentionally no parallel `content`, `segments`, or top-level source collection.

The part union represents:

- Text and model reasoning.
- URL and document sources.
- User files.
- Record cards, suggestions, questions, email envelopes, ticket events, escalation offers, errors, and context compaction.
- Dynamic tool calls in input, approval, output, denied, and error states.
- Playbook forms and run plans.
- Applied Mingo rules and session notes.

Text citations use UTF-16 offsets into a text part. Record identity uses normalized `record://<type>/<id>` URIs, which are shared by links, cards, sources, and citations. Metadata carries transport information, usage, routing, author information, attachment summaries, stream sequence coverage, and memory needed by the UI.

The source definition is available in [`chat-message.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/chat-protocol/chat-message.ts).

### UI Chunks and SSE

`ui-chunks.ts` defines the supported subset of the AI SDK UI message stream. Standard lifecycle chunks include `start`, `finish`, `abort`, and `error`. Content chunks delimit text and reasoning, identify sources, represent tool transitions, and carry `data-*` application parts.

Transient chunks are deliberately separate from persisted message parts:

- `data-chat-progress` reports retrieval stages.
- `data-chat-participant` represents a person or system line.
- `data-token-usage` updates dialog-level token counters.
- `data-dialog-closed` signals dialog closure.

The SSE format is `data: <json>` events terminated by `data: [DONE]`. The decoder tolerates fragmented byte boundaries, ignores unsupported or malformed events, and closes open text or reasoning segments as interrupted when a connection ends without a terminal signal. Stream headers disable intermediary transformation and buffering.

The writer follows the inverse contract. It applies every emitted chunk locally, closes open text before content that must follow it, sends exactly one terminal signal, and emits `[DONE]` once. This makes its in-memory parts suitable for persistence.

See [`ui-chunks.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/chat-protocol/ui-chunks.ts) and [`ui-writer.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/chat-protocol/ui-writer.ts).

## Decoding and State Reduction

### Transport Decoding

`message-decoder.ts` provides the single decoder boundary for Mingo data. `createMingoDecoder` accepts NATS chunks and persisted GraphQL entries, maintaining state for open text, reasoning, compaction, tools, answered calls, and the highest consumed sequence. A sequence at or below the last accepted sequence is treated as a redelivery and produces no chunks.

The decoder also translates backend-specific message kinds into protocol chunks. Examples include:

- Text and thinking events into delimited text or reasoning chunks.
- Record rows into normalized source parts.
- Tool execution and result rows into tool input, approval, and output chunks.
- Approval results into response and denial chunks.
- Ticket events, escalation, context compaction, and errors into data parts.
- Playbook results into form or progress parts.
- Participant messages and token usage into transient chunks.

Stored history uses `messageOfStoredRow`, which validates roles and identifiers, parses only supported stored parts, and marks internal continuation or empty user rows as hidden.

### Chunk Accumulation

`apply-chunk.ts` is the one accumulator for a stream. Its `WireState` tracks text offsets, paragraph boundaries, the message currently being written, transient handling, message ID creation, and optional call timing.

Important reduction rules include:

- Text deltas append to the active text part and citations are rebased when a wire text ID closes.
- Sources are inserted at the head of the body and deduplicated by normalized source ID.
- Reasoning remains in arrival order and is closed independently from text.
- Data parts with matching IDs replace the existing part in place.
- Tool states never move backward, and unknown tool calls do not create unrelated output rows.
- Approval responses can settle multiple tool rows when they share a batch.
- Finish, abort, and error close streaming state and clear text offset bookkeeping.
- Copy-on-write preserves object identity when a redelivered chunk changes nothing.

The list-level rule, supplied by the surrounding protocol implementation, selects the message named by wire state or falls back to the trailing assistant message. This separation keeps part reduction independent from message-list management.

### Stored Representation

`storablePartsOf` removes transient state, drops empty text, keeps unique sources first, and merges adjacent text left by reasoning or tool parts. Citation offsets are rebased while text is joined. `parseStoredParts` performs the inverse supported read, rejecting malformed parts rather than allowing invalid data to reach renderers.

This asymmetry is intentional: live state can contain streaming markers and tool metadata that are useful during a turn, while stored rows retain only the durable representation needed for history.

## Feature Protocols

### Citations and Sources

Sources are represented as URL or document source parts. A text part cites a source with optional start and end offsets. `citations.ts` derives stable one-based citation numbers in reading order and inserts ordinary markdown fragment links such as `[1](#citation-1)` into a render-only copy of the text.

The citation placement algorithm avoids code spans, fenced and indented code, raw HTML blocks, links, tables, list markers, and unsafe paragraph boundaries. Copying a message uses plain text helpers and therefore never includes citation chips.

See [`citations.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/chat-protocol/citations.ts).

### Record Links

`record-link.ts` defines the shared record grammar. A record link is ordinary markdown with a `record://` destination, for example `record://onboarding_guide/mac-guide`. The parser uses CommonMark and GFM rather than a regular expression, so links inside code are not treated as record references.

The module normalizes encoded and unencoded IDs, distinguishes collections from records, extracts links from parsed markdown, supports streaming links whose destination is not complete yet, and can unlink records that were not offered to the model. The same URI is used for sources, citations, cards, and rendered record chips.

`record-search.ts` defines the corresponding search result shape: a nullable source ID, title, optional URL, file or folder type, snippet, and match type.

### Tools and Approvals

Tool parts model the progression from input to approval request, approval response, available output, error output, or denial. `approval-response.ts` reads only `approval-responded` parts and produces server-facing `ToolApprovalResponse` values with proposal ID, tool call ID, approval decision, optional reason, and optional edited arguments.

Approval semantics include:

- Pending approvals are read in message order.
- A proposal is settled once, even if duplicate parts name it.
- Batch IDs group multiple calls under one approval request.
- A rejected or cancelled proposal is not treated as an executed action.
- An approved call may still fail or have an unknown outcome after interruption.
- Mingo memory can attach standing approval scopes and edited rule or note inputs.

The reducer joins approval cards with later stored tool results while preserving the original call input and metadata.

### Playbooks

`playbook.ts` defines command parsing, chip starts, form inputs, options, and run step states. A playbook can begin from a chip, a slash command, a record, search, typed input, or an MCP integration. The request carries a `ref` and optional answers while the visible message remains the person-facing text.

A playbook can add two durable data parts:

- `data-playbook-inputs` asks once for missing values.
- `data-playbook-steps` records a run plan and its step states.

`playbook-run.ts` associates tool calls with the active run, moves a continuing plan to the message that owns the latest question, merges duplicate plan updates, and reconstructs one plan per run across history pages. Step states distinguish pending, active, waiting, completed, explained, stopped, and failed work.

### Progress and Participant Lines

`progress.ts` defines the fixed retrieval vocabulary: searching, searching again, and reading. Progress chunks are transient and replace the current working line rather than becoming message content. Counts and source labels are included only when supplied by the server.

`participant-lines.ts` converts whole Mingo participant events and stored participant rows into author-tagged lines for direct conversations, remote-session side chats, and ticket feeds. Assistant responses are excluded from this line-oriented view.

### Applied Memory

`applied-rules.ts` represents the rules and session notes used by an answer. It reads the cited revision rather than current mutable entry content, preserving what the model actually followed. The `data-applied-rules` part includes the answer message ID and an optional last stream sequence so delayed memory data can be associated with the correct answer.

### Attachments

The module contains two related but separate attachment contracts.

**Hub attachments** in `attachment.ts` use a storage path and server-issued view token. Files are represented as standard `file` parts whose URL goes through a view proxy, not as signed storage URLs. The contract limits files to 25 MiB and five per message, excludes SVG, and defines the supported image and video MIME types.

**OpenFrame product attachments** in `attachment-profiles.ts` and `attachment-uploader.ts` support Mingo and Fae. Both profiles allow up to 20 MiB per file, ten files per message, and twenty files per chat. Fae accepts images, PDF, and text formats; Mingo additionally accepts DOCX and XLSX. Archives and video remain disabled unless a profile explicitly enables them.

The uploader lifecycle is:

1. Request a presigned upload target.
2. PUT bytes using the supplied signed headers and no additional credentials.
3. Complete the upload.
4. Poll statuses until ready, blocked, or failed.
5. Delete an unsent draft when the user removes it or abandons the composer.

Attachment error codes distinguish client checks, server readability and size limits, malware blocking, missing files, and upload failures. The host maps its backend to these shared codes.

## GraphQL Integration

`mingo-graphql.ts` is the shared GraphQL document and type layer for OpenFrame chat hosts. It defines queries for dialog history, dialog lists, dialog detail, token usage, and optional capabilities such as email, attachments, applied memory, approval rule scopes, and playbook commands.

The history query selects exactly the fields consumed by the decoder. Aliases prevent GraphQL response-shape conflicts where different persisted part types expose incompatible fields with the same source name. `historicalMessageOfNode` restores the decoder's expected names, and `mingoMessagesPage` reverses newest-first pages into thread order.

Mutations cover dialog creation, sending, stopping generation, resolving approvals, changing dialog mode, renaming, archiving, unarchiving, and compaction. User errors are normalized through `MingoUserError`; attachment admission errors can be mapped back to individual staged files.

## Hub-Owned Contract Fixtures

`__fixtures__/hub-contracts.ts` does not export runtime application contracts. Tests fetch the authoritative chat wire, playbook wire, and record-link vectors from the configured hub, validate each response against the hub manifest's SHA-256 digest, and skip loudly when contract credentials are not configured outside CI.

The fixtures cover stored parts, request bodies, history responses, answer streams, collection citations, tool failures, turn failures, aborts, approvals, approval batches, and card continuation. This prevents the frontend protocol from silently drifting from the hub, the Java agent, or other wire-speaking repositories.

Required test configuration is:

```bash
FLAMINGO_HUB_BASE_URL=https://hub.example
FLAMINGO_HUB_SECRET=your-secret
```

In real CI, use the deployment's fleet secret or personal API key. A partial configuration fails rather than silently running against an incomplete contract.

See [`hub-contracts.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/chat-protocol/__fixtures__/hub-contracts.ts).

## Operational Invariants

Maintainers should preserve these invariants when extending the module:

1. **One message shape:** new durable content belongs in `ChatPart` and its stored reader, not in an unrelated top-level field.
2. **One chunk union:** transport-specific events must decode into `UiChunk`; the reducer should not know whether data came from SSE, NATS, or GraphQL.
3. **Unknown input is safe:** malformed or future chunk types are ignored where possible, while known malformed durable values are rejected rather than cast through.
4. **Sequence idempotency is transport-wide:** a decoder must live as long as the reducer sequence state and must drop redeliveries before changing open text state.
5. **Transient means non-durable:** progress, participant notifications, token usage, and closure notices must not become ordinary stored message parts.
6. **Record identity is canonical:** normalize record URIs before comparing sources, citations, cards, or links.
7. **Approval state is monotonic:** a tool result cannot reopen or downgrade a settled approval.
8. **Persistence is deterministic:** stored parts must reconstruct the same readable text, source order, and durable data after reload.
9. **Links are validated before rendering:** model-produced URLs such as playbook open links and record links must pass their dedicated safety and grammar checks.
10. **Server parity matters:** changes to wire shapes require corresponding hub contracts and conformance coverage.

## Testing and Change Guidance

When changing a protocol type or chunk:

- Update the type union and its parser or stored reader together.
- Add live and persisted examples to the hub contract fixtures when the wire shape changes.
- Verify redelivery, interrupted streams, partial chunks, and history reconstruction.
- Test citation offset rebasing when text parts are joined or resumed.
- Test approval batches and rejected, cancelled, failed, and unknown outcomes separately.
- Test record links in ordinary text, code spans, code blocks, links, and streamed incomplete destinations.
- Test attachment limits, status transitions, cancellation, and server error mapping.
- Keep optional GraphQL selections behind feature flags so older compatible backends can continue using the base document.

## Module Relationship Summary

Chat Protocol Core is the protocol foundation rather than a visual component layer. The surrounding chat engine and transport modules supply subscriptions, request orchestration, and React integration; Chat Protocol Core supplies the stable types and transformations those layers share. The NATS integration supplies live delivery, while GraphQL supplies dialog and history operations. Chat components consume the resulting message parts, metadata, and transient state to render the conversation.

For package and dependency context, consult the repository's published ecosystem metadata. For operational deployment or backend route details, refer to the host service documentation rather than assuming that a protocol type is itself an endpoint.
