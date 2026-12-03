# Frontend Core Chat Protocol

## Purpose

The Frontend Core Chat Protocol module is the server-safe TypeScript contract for OpenFrame conversations. It defines the message and part model, the UI stream format, attachment boundaries, tool approvals, citations, record links, progress reporting, and the adapters that turn NATS or GraphQL payloads into one consistent chat state. Its implementation is documented by the focused sub-modules linked below.

The module is published as part of `@flamingo-stack/openframe-frontend-core` and is consumed by OpenFrame chat hosts such as Mingo and Fae. It deliberately keeps transport clients, React components, and product-specific authentication outside the protocol layer. Hosts supply those concerns through callbacks, GraphQL clients, or runtime contexts.

## Architecture Overview

The protocol has a canonical data path:

```mermaid
flowchart LR
    Hub["Hub Contracts"] --> Stream["SSE UI Stream"]
    Nats["NATS or GraphQL Events"] --> Decoder["Mingo Decoder"]
    Stream --> ChunkReader["UI Chunk Decoder"]
    Decoder --> ChunkReader
    History["GraphQL History"] --> HistoryReader["Stored Row Reader"]
    ChunkReader --> Reducer["Chunk Reducer"]
    HistoryReader --> Reducer
    Reducer --> Messages["Chat Messages"]
    Messages --> Renderer["Chat UI"]
    Files["Attachment Uploader"] --> Messages
    Records["Record Links and Citations"] --> Messages
```

The central invariant is that live streams, persisted rows, and history are represented as `ChatMessage` values containing ordered `ChatPart` values. `applyChunk` and `applyChunkToMessages` are the canonical reducers; the UI writer uses the same reducer while producing a stream, which keeps server-side persistence aligned with client rendering.

## Module Areas

- [Wire, Decoding, and Reduction](frontend_core_chat_protocol/wire_and_reduction/wire_and_reduction.md) explains SSE framing, `UiChunk`, `MingoDecoder`, `WireState`, and copy-on-write state transitions.
- [Message Model and Tool Approvals](frontend_core_chat_protocol/message_and_approvals/message_and_approvals.md) documents `ChatMessage`, part types, approval state, and approval request extraction.
- [Attachments and Upload Lifecycle](frontend_core_chat_protocol/attachments/attachments.md) documents the hub attachment contract and the OpenFrame Mingo and Fae upload profiles.
- [Citations and Record Links](frontend_core_chat_protocol/citations_and_records/citations_and_records.md) documents source identity, citation numbering, markdown-safe citation chips, and `record://` links.
- [GraphQL and Participant Integration](frontend_core_chat_protocol/graphql_and_participants/graphql_and_participants.md) documents dialog queries, mutations, history pagination, participant lines, progress, and hub-owned fixtures.

## Canonical Message Model

`ChatMessage` contains an `id`, a role of `system`, `user`, or `assistant`, optional metadata, and an ordered `parts` array. There is no parallel `content`, `sources`, or timestamp field. Text, reasoning, files, source references, data cards, escalation state, ticket events, context compaction, suggestions, errors, and dynamic tools are all parts.

### Part Categories

| Category | Representative parts | Protocol responsibility |
| --- | --- | --- |
| Text and reasoning | `ChatTextPart`, `ChatReasoningPart` | Incremental answer text and model reasoning, with streaming state only in memory. |
| Sources and citations | `ChatSourceUrlPart`, `ChatSourceDocumentPart`, `ChatCitation` | Stable source identity and offsets into text. |
| User files | `ChatFilePart`, `ChatAttachment` | Same-origin view-proxy URLs rather than signed storage URLs. |
| Structured data | Record cards, ask cards, suggestions, escalation, ticket events, errors, compaction | Typed UI state carried by `data-*` chunks or stored parts. |
| Tools | `ChatToolPart` | Input, approval, output, denial, and error transitions. |

Stored rows are intentionally smaller than live messages. `storablePartsOf` removes transient reasoning and tool state, merges adjacent text with paragraph-safe separators, deduplicates source parts, and removes streaming flags. `parseStoredParts` validates the supported stored subset rather than trusting a raw cast.

## Stream Lifecycle

The stream follows the AI SDK UI message stream convention: each SSE event contains one JSON chunk and the stream terminates with `data: [DONE]`. `UI_MESSAGE_STREAM_HEADERS` disables intermediary buffering. `createUiChunkDecoder` accepts fragmented UTF-8 and CRLF or LF framing, ignores malformed or unknown chunks, and closes an incomplete stream as interrupted so partial text remains visible.

```mermaid
sequenceDiagram
    participant Host as "Chat Host"
    participant Server as "Chat Server"
    participant Decoder as "UI Chunk Decoder"
    participant Reducer as "Message Reducer"

    Host->>Server: Send message or approval
    Server-->>Host: SSE start
    Server-->>Decoder: text and tool chunks
    Decoder->>Reducer: Validated UiChunk values
    Reducer-->>Host: Updated ChatMessage list
    Server-->>Host: finish or abort
    Server-->>Host: data DONE
    Host->>Reducer: Close open state if transport was cut
```

`UiMessageWriter` is the matching server-side writer. It closes open text before a later non-text part, emits at most one terminal chunk, emits `[DONE]` once, and accumulates parts through `applyChunk`. A continuation can suppress its own start and finish while forwarding metadata and content into an existing stream.

## Tools and Approvals

Tool calls move monotonically through `input-available`, `approval-requested`, `approval-responded`, `output-available`, `output-error`, or `output-denied`. Batch identity can live in an approval descriptor or tool metadata. A response is associated by approval id, tool call id, or batch id, and `applyChunkToMessages` searches messages newest first so an approval card can be resolved by a later message.

`pendingApprovalPartsOf` returns the unresolved tool parts in wire order. `approvalResponsesOf` reads only `approval-responded` parts, deduplicates proposals, preserves edited arguments, and produces the request-side `ToolApprovalResponse` values used by GraphQL or server handlers.

## Attachments

There are two related attachment contracts. The hub contract uses a `ChatAttachment` represented in a standard `file` part whose URL points through `/api/storage/view/chat-attachments/`. The OpenFrame host contract uses an `OpenFrameAttachmentUploader`: create a presigned upload, PUT bytes with the signed headers, complete the upload, poll until ready or rejected, and delete abandoned drafts when possible.

Mingo and Fae share a 20 MiB, 10-files-per-message, and 20-files-per-chat profile. Fae accepts images, PDF, and text formats. Mingo adds DOCX and XLSX. Archives and video are explicitly disabled by default. Server statuses and client checks use stable error codes such as `TOO_LARGE`, `TYPE_NOT_ALLOWED`, `BLOCKED`, and `UPLOAD_FAILED`.

## Record Identity and Citations

Records use one canonical identity: `record://<type>/<id>`. The same normalized URI is used in record links, source ids, citation sources, and record cards. `record-link.ts` parses links from CommonMark and GFM ASTs, so links in code spans or code blocks are not treated as records. Unknown records can be unlinked back to their original markdown label before rendering.

Citation numbers are derived in reading order and are not stored as numbers. `textWithCitationChips` creates ordinary markdown fragment links such as `[3](#citation-3)` and avoids code, links, tables, fences, raw HTML blocks, and unsafe block boundaries.

## GraphQL and Transport Boundaries

`mingo-graphql.ts` owns the shared GraphQL documents for dialog lists, dialog details, paginated messages, message sending, stopping generation, approval resolution, mode switching, rename, archive, unarchive, and compaction. Optional email and attachment selections are requested only when the backend supports them. GraphQL aliases prevent incompatible fields from violating GraphQL response-shape rules.

The protocol does not create an HTTP or NATS client. A host supplies authentication and transport, then passes decoded entries to the protocol reducer. The published package currently consumes `async_nats` 0.53.1 indirectly through the repository ecosystem, while the frontend package is published as `@flamingo-stack/openframe-frontend-core` version 0.0.108.

## Configuration and Test Contracts

The hub-owned fixtures in `src/chat-protocol/__fixtures__/hub-contracts.ts` are test support only. With `FLAMINGO_HUB_BASE_URL` and `FLAMINGO_HUB_SECRET`, tests fetch `chat-wire.json` and `record-link-vectors.json`, verify the manifest SHA-256 digest, and exercise the same contract values used by the hub. Without those variables, contract-dependent tests are skipped unless `FLAMINGO_HUB_CONTRACTS_REQUIRED` makes missing configuration an error.

## Implementation Guidance

1. Decode at the transport boundary and discard malformed or unknown input; do not cast external payloads directly to protocol types.
2. Create one stateful `MingoDecoder` and one reducer state per dialog stream. Reset both together when replaying history.
3. Feed every chunk through `applyChunkToMessages`; do not independently append text, tools, or approval results in a component.
4. Preserve record URI normalization and source ids when mapping backend records.
5. Treat transient participant, token-usage, dialog-closed, and progress chunks as runtime signals, not stored message parts.
6. Use the uploader callbacks for OpenFrame files and never add credentials to a presigned PUT.
7. Keep the hub contract fixtures server-owned; do not copy their JSON into the package.

## Source Layout

The core implementation is under `openframe-frontend-core/src/chat-protocol/`. The main contracts are in `chat-message.ts` and `ui-chunks.ts`; reduction is in `apply-chunk.ts`; transport adaptation is in `message-decoder.ts`, `mingo-graphql.ts`, and `ui-writer.ts`; file handling is in `attachment.ts`, `attachment-profiles.ts`, and `attachment-uploader.ts`; and identity and rendering helpers are in `record-link.ts` and `citations.ts`.
