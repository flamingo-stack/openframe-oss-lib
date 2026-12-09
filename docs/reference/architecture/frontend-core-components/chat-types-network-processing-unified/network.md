# Network

The Network module defines the shared TypeScript contracts for chat transport and communication. It provides the vocabulary used by NATS message delivery, WebSocket communication, chunk retrieval, retry behavior, and API responses.

The module is type-oriented: it does not open connections, decode messages, fetch data, or implement reconnection. Instead, it gives transport implementations and chat consumers a consistent set of shapes, status values, configuration defaults, and error contracts.

## Source Location

The implementation is in `openframe-frontend-core/src/components/chat/types/network.types.ts`.

## Responsibilities

The Network module is responsible for:

- Describing NATS message categories and connection states.
- Identifying the source of a NATS connection.
- Centralizing timeout, retry, polling, ping, and message-limit defaults.
- Representing streamed chat chunks, including text, tool execution, approval, model, and provider metadata.
- Associating buffered chunks with their transport message type.
- Describing WebSocket messages and optional lifecycle callbacks.
- Defining the function contract for retrieving chunks from a dialog.
- Standardizing successful, failed, and paginated network responses.
- Providing a structured error shape for transport and API failures.

It intentionally leaves business behavior to the chat engine, stream processing, NATS context, API clients, and feature modules that consume these contracts.

## Architectural Position

Network sits below chat transport and processing code. NATS and WebSocket adapters produce network messages, while chunk decoders and stream processors interpret `ChunkData`. API-facing code can use `NetworkResponse` and `PaginatedResponse` without depending on a specific transport.

```mermaid
flowchart LR
    NatsAdapter["NATS Adapter"] -->|"NatsMessageType and connection status"| NetworkTypes["Network Types"]
    WebSocketAdapter["WebSocket Adapter"] -->|"WebSocketConfig and WebSocketMessage"| NetworkTypes
    NetworkTypes -->|"ChunkData"| ChunkDecoder["Chunk Decoder"]
    ChunkDecoder -->|"decoded chunks"| StreamProcessor["Stream Processor"]
    NetworkTypes -->|"FetchChunksFunction"| ChatState["Chat State"]
    NetworkTypes -->|"NetworkResponse and errors"| ApiClient["API Client"]
    ApiClient -->|"data and status"| ChatState
```

## Type Inventory

The file contains the following public contracts and constants:

| Contract | Purpose |
| --- | --- |
| `NatsMessageType` | Distinguishes regular messages from administrative messages. |
| `NatsConnectionStatus` | Models the lifecycle of a NATS connection. |
| `NatsConnectionSource` | Identifies whether a connection belongs to a client, agent, or dashboard. |
| `NETWORK_CONFIG` | Supplies immutable operational defaults. |
| `NetworkConfig` | Derives the configuration type from `NETWORK_CONFIG`. |
| `ChunkData` | Represents one streamed chat or tool-processing chunk. |
| `BufferedChunk` | Couples a chunk with its NATS message category. |
| `WebSocketMessage` | Wraps an arbitrary WebSocket payload with optional metadata. |
| `WebSocketConfig` | Configures a WebSocket endpoint and lifecycle callbacks. |
| `FetchChunksFunction` | Defines the contract for loading dialog chunks. |
| `NetworkResponse` | Wraps an optional result or error. |
| `PaginatedResponse` | Extends `NetworkResponse` with pagination metadata. |
| `NetworkError` | Provides a structured error record. |

## NATS Contracts

### Message Categories

`NatsMessageType` currently supports two values:

- `message`: a normal chat or transport message.
- `admin-message`: a message associated with administrative or control behavior.

`BufferedChunk` retains this category while a chunk waits for processing. This prevents buffering from losing the distinction between normal and administrative traffic.

### Connection Lifecycle

`NatsConnectionStatus` models the expected lifecycle of a NATS connection:

- `connecting`: the initial connection attempt is in progress.
- `connected`: the transport is available.
- `disconnected`: the connection is not currently available.
- `reconnecting`: a subsequent connection attempt is in progress.
- `closed`: the connection has been intentionally or permanently closed.
- `error`: the transport encountered an error state.

`NatsConnectionSource` identifies the participant using the connection:

- `client`: an end-user or frontend client.
- `agent`: an AI or automation agent.
- `dashboard`: an administrative or monitoring dashboard.

```mermaid
stateDiagram-v2
    [*] --> connecting
    connecting --> connected
    connecting --> error
    connected --> disconnected
    connected --> closed
    disconnected --> reconnecting
    reconnecting --> connected
    reconnecting --> error
    error --> reconnecting
    error --> closed
```

The type definitions do not enforce these transitions. A NATS context or connection manager is responsible for applying the state machine and deciding whether an error is recoverable.

## Network Configuration

`NETWORK_CONFIG` is an `as const` object, so consumers receive literal values and `NetworkConfig` remains synchronized with the object without duplicating a separate interface.

| Setting | Value | Intended use |
| --- | ---: | --- |
| `SHARED_CLOSE_DELAY_MS` | `3000` | Delay before closing a shared transport. |
| `CONNECT_TIMEOUT_MS` | `10000` | Maximum time allowed for a connection attempt. |
| `RECONNECT_TIME_WAIT_MS` | `2000` | Wait between reconnect attempts. |
| `PING_INTERVAL_MS` | `30000` | Interval for transport liveness pings. |
| `MAX_PING_OUT` | `3` | Maximum unanswered pings tolerated before treating a connection as unhealthy. |
| `DEFAULT_MESSAGE_LIMIT` | `50` | Default number of messages for a normal retrieval operation. |
| `POLL_MESSAGE_LIMIT` | `10` | Smaller batch size for polling operations. |
| `RETRY_INITIAL_DELAY_MS` | `1000` | Starting delay for retry backoff. |
| `RETRY_MAX_DELAY_MS` | `30000` | Upper bound for retry delay. |
| `RETRY_BACKOFF_MULTIPLIER` | `2` | Multiplier applied between retry attempts. |

A typical exponential retry sequence begins at one second and doubles until it reaches the thirty-second cap. The module only publishes the parameters; retry ownership and attempt limits belong to the consuming transport or service.

```mermaid
flowchart TD
    Start["Operation fails"] --> Initial["Use initial delay"]
    Initial --> Retry["Retry operation"]
    Retry -->|"Success"| Complete["Complete"]
    Retry -->|"Failure"| Multiply["Multiply delay by backoff factor"]
    Multiply --> Cap["Cap delay at maximum"]
    Cap --> Retry
```

## Chunk Data Model

`ChunkData` is the central wire-facing contract for incremental chat output. Most fields are optional because different chunk types carry different payloads. The required `type` field identifies the chunk kind, while the remaining fields provide type-specific data.

### Ordering And Stream Identity

- `sequenceId` is an optional application-level sequence identifier.
- `streamSeq` is an optional JetStream stream sequence. It is populated from JetStream message metadata when delivery occurs through JetStream.
- `streamState` is deprecated and may be `IDLE` or `STREAMING`. Consumers should use the GraphQL dialog stream state instead of relying on this chunk field.

The distinction is important: `streamSeq` identifies delivery position, while stream state describes whether a dialog is actively streaming.

### Content And Tool Fields

The chunk can carry several classes of content:

- `text`: user-visible or assistant-generated text.
- `integratedToolType` and `toolFunction`: identify an integrated tool operation.
- `title`: human-readable title for execution chunks.
- `toolExplanation`: human-readable explanation for an executing tool.
- `parameters`: structured tool input.
- `result`: tool output.
- `success`: whether an operation completed successfully.
- `toolExecutionRequestId`: identifier for a tool execution request.
- `error` and `details`: failure or diagnostic information.
- `toolCalls`: opaque batch-approval rows that remain backend-specific.
- `payload`: additional opaque data attached beside text.

### Approval And Command Fields

Approval-related chunks may use:

- `approvalRequestId` to identify the approval request.
- `approvalType` to identify the approval category.
- `command` and `explanation` to show what is being approved and why.
- `approved` to record the decision.
- `resolvedByName` to show who resolved the request.

### Model And Provider Metadata

The following fields expose model and ownership information when supplied by a backend:

- `modelName`
- `providerName`
- `provider`
- `contextWindow`
- `ownerType`
- `displayName`

The index signature, `[key: string]: unknown`, deliberately permits chunk kinds and fields that this library does not yet model. Consumers that handle backend-specific chunk kinds should validate unknown properties before using them.

```mermaid
flowchart TD
    Transport["NATS or WebSocket delivery"] --> Chunk["ChunkData"]
    Chunk --> Text["Text content"]
    Chunk --> Tool["Tool execution"]
    Chunk --> Approval["Approval workflow"]
    Chunk --> Metadata["Model and provider metadata"]
    Chunk --> Opaque["Opaque backend payload"]
    Text --> Renderer["Chat renderer"]
    Tool --> ToolState["Tool state and result handling"]
    Approval --> ApprovalState["Approval state handling"]
    Metadata --> Attribution["Model attribution"]
    Opaque --> Decoder["Decoder-specific validation"]
```

## Buffering And Retrieval

`BufferedChunk` is a small transport-preserving wrapper:

```typescript
interface BufferedChunk {
  chunk: ChunkData;
  messageType: NatsMessageType;
}
```

It is useful when chunks are temporarily held for ordering, batching, or delayed processing. The wrapper keeps the original NATS category alongside the decoded data.

`FetchChunksFunction` defines asynchronous historical or gap-filling retrieval:

```typescript
type FetchChunksFunction = (
  dialogId: string,
  chatType: ChatType,
  fromSequenceId?: number | null,
) => Promise<ChunkData[]>;
```

The optional sequence argument lets a caller request chunks after a known position. `null` and omission both represent the absence of a starting sequence, while the `ChatType` argument lets the implementation select the appropriate chat stream.

```mermaid
sequenceDiagram
    participant State as Chat State
    participant Fetcher as Fetch Chunks Function
    participant Service as Network Service
    participant Store as Chunk Source
    State->>Fetcher: Request dialog chunks
    Fetcher->>Service: Pass dialog ID and chat type
    Service->>Store: Load chunks after sequence
    Store-->>Service: Ordered chunk collection
    Service-->>Fetcher: Promise of ChunkData array
    Fetcher-->>State: Merge historical or missing chunks
```

## WebSocket Contracts

`WebSocketMessage` provides a minimal envelope for WebSocket traffic:

- `type` identifies the message kind.
- `payload` contains arbitrary data and must be interpreted by the consumer.
- `timestamp` optionally records when the message was produced.
- `id` optionally identifies the message for correlation or deduplication.

`WebSocketConfig` describes connection setup and callbacks:

- `url` is required.
- `protocols` accepts one protocol or a list of protocols.
- `reconnect` enables or disables reconnection behavior.
- `reconnectInterval` configures the delay between attempts.
- `maxReconnectAttempts` limits attempts when the adapter supports a cap.
- `onOpen`, `onClose`, `onError`, and `onMessage` provide optional lifecycle hooks.

The callbacks mirror browser WebSocket event types. The configuration is declarative; a WebSocket adapter must apply the settings and invoke callbacks.

```mermaid
sequenceDiagram
    participant Client as WebSocket Client
    participant Endpoint as WebSocket Endpoint
    Client->>Endpoint: Open using WebSocketConfig
    Endpoint-->>Client: Open event
    Endpoint-->>Client: WebSocketMessage
    Client->>Client: Process message payload
    Endpoint-->>Client: Close or error event
    Client->>Endpoint: Reconnect when enabled
```

## Response And Error Contracts

### Network Response

`NetworkResponse<T>` is a generic envelope for operations that may succeed or fail:

- `success` is required and indicates the operation outcome.
- `data` optionally contains the typed result.
- `error` optionally contains an error string.
- `message` optionally contains a human-readable status or explanation.

Because `data` is optional even when `success` is true, callers should check the response shape rather than assume a result exists.

### Paginated Response

`PaginatedResponse<T>` extends `NetworkResponse<T>` with required pagination metadata:

- `page`: current page number.
- `pageSize`: requested or effective page size.
- `totalCount`: total available records.
- `totalPages`: total number of pages.

This preserves the same success and error envelope for both paginated and non-paginated operations.

### Network Error

`NetworkError` is a structured error record with:

- `code`: machine-readable error identifier.
- `message`: human-readable explanation.
- `details`: optional structured diagnostic data.
- `timestamp`: required time representation supplied by the producer.

`NetworkError` is distinct from the string `error` field in `NetworkResponse`: it is appropriate when consumers need stable classification, diagnostics, or logging metadata.

## End-To-End Interaction

The following flow shows how the contracts fit together during streamed chat delivery and recovery:

```mermaid
flowchart TD
    Connect["Establish transport"] --> Status["Track connection status"]
    Status --> Receive["Receive NATS or WebSocket message"]
    Receive --> Envelope["Read message envelope"]
    Envelope --> Decode["Decode ChunkData"]
    Decode --> Buffer["Buffer with message type when required"]
    Buffer --> Process["Process ordered chunks"]
    Process --> Render["Update chat state and render output"]
    Process --> Gap{{"Sequence gap detected?"}}
    Gap -->|"No"| Render
    Gap -->|"Yes"| Fetch["Fetch chunks from sequence"]
    Fetch --> Merge["Merge recovered chunks"]
    Merge --> Process
    Status -->|"Failure"| Retry["Apply retry and reconnect configuration"]
    Retry --> Connect
```

## Integration Guidance

Consumers should follow these practices:

1. Treat `ChunkData.type` as the discriminator and validate type-specific fields before rendering or executing behavior.
2. Prefer `streamSeq` for JetStream delivery position and avoid new dependencies on deprecated `streamState`.
3. Preserve `NatsMessageType` when buffering so administrative messages are not reclassified.
4. Use `NETWORK_CONFIG` rather than duplicating timeout and retry literals.
5. Bound reconnect and retry loops in the transport implementation; the constants provide delays but do not impose a complete retry policy.
6. Treat `payload`, `toolCalls`, and unknown chunk properties as untrusted opaque data until validated.
7. Handle absent `data` in successful `NetworkResponse` values and absent optional fields in `ChunkData`.
8. Use `NetworkError.code` for programmatic handling and `NetworkError.message` for user-facing or diagnostic output as appropriate.

## Boundaries And Non-Responsibilities

The Network module does not define:

- NATS subjects, subscriptions, or connection creation.
- WebSocket construction or browser event-loop management.
- Chunk decoding rules for every backend-specific chunk kind.
- Chat rendering, stream buffering algorithms, or unified chat state transitions.
- Authentication, authorization, or tenant selection.
- Retry attempt persistence, circuit breaking, or telemetry.

Those concerns should remain in the consuming transport, processing, state, and service layers. Keeping the module contract-only allows NATS and WebSocket implementations to evolve without forcing chat state or rendering code to depend on transport internals.

## Summary

Network is the shared communication contract for the frontend chat stack. Its NATS types describe message ownership and connection lifecycle, its configuration centralizes operational defaults, its chunk types support incremental text and tool workflows, and its response types standardize API interaction. The module enables transport adapters, decoders, state managers, and UI consumers to interoperate while keeping connection and processing behavior outside the type layer.
