# Chat Core

## Purpose and Scope

Chat Core is the reusable chat experience layer in `openframe-frontend-core`. It provides the presentation, interaction, state, and type foundations used by OpenFrame chat surfaces such as Mingo, embedded chat panels, assistant conversations, and ticket-related interactions.

The module is host-driven:

- Chat Core owns layout, accessibility, loading states, interaction behavior, and UI composition.
- Embedding applications provide identity, transport, persistence, navigation, entity data, and backend callbacks.
- Shared types and utilities keep messages, conversations, entities, network state, and processing state consistent across chat surfaces.
- Components are published as part of `@flamingo-stack/openframe-frontend-core` version `0.0.108`.

## Repository Structure

The primary module is located at:

- `openframe-frontend-core/src/components/chat`
- `openframe-frontend-core/src/chat-protocol`
- Related contexts, hooks, NATS integrations, schemas, types, and utilities are located under `openframe-frontend-core/src/contexts`, `openframe-frontend-core/src/hooks`, `openframe-frontend-core/src/nats`, `openframe-frontend-core/src/schemas`, `openframe-frontend-core/src/types`, and `openframe-frontend-core/src/utils`.

The Chat Core component area contains approximately 98 components, including the following core groups:

```text
Chat Core
├── Chat Core AI Assistant Info
├── Chat Core Mingo Welcome
├── Chat Engine and Transport
├── Chat Entity Cards
├── Chat Hooks
├── Chat Stream Processing
├── Chat Types
│   ├── API
│   ├── Components
│   ├── Context Items
│   ├── Entities
│   ├── Messages
│   ├── Network and Processing State
│   └── Chat State
└── Chat Utilities
```

## Architecture Overview

Chat Core separates the visual experience from runtime integration. User actions enter through composed chat components, move through hooks and transport adapters, and are represented by shared state and message types.

```mermaid
flowchart LR
    host["Embedding Application"] --> surface["Chat Surface"]
    surface --> welcome["Mingo Welcome"]
    surface --> assistant["AI Assistant Info"]
    surface --> cards["Entity Cards"]
    surface --> composer["Composer and Interaction UI"]
    composer --> hooks["Chat Hooks"]
    hooks --> engine["Chat Engine and Transport"]
    engine --> processing["Stream Processing"]
    processing --> state["Dialog and Thread State"]
    state --> surface
    types["Shared Chat Types"] --> surface
    types --> hooks
    types --> processing
    utils["Chat Utilities"] --> surface
    utils --> processing
```

### Runtime Interaction Flow

```mermaid
sequenceDiagram
    participant User
    participant Surface as Chat Surface
    participant Hook as Chat Hook
    participant Transport as Chat Transport
    participant Stream as Stream Processor
    participant State as Dialog State

    User->>Surface: Submit prompt or interaction
    Surface->>Hook: Invoke host-provided action
    Hook->>Transport: Send request
    Transport-->>Stream: Receive response chunks
    Stream->>State: Reduce message and status updates
    State-->>Surface: Publish updated conversation
    Surface-->>User: Render response and lifecycle state
```

## Core Components

### Chat Core AI Assistant Info

Provides the typed, presentational foundation for assistant-focused chat experiences. It includes reusable interaction shells, lifecycle cards, composer primitives, conversation navigation, loading states, and responsive chat layouts.

The host supplies runtime data and callbacks while the component layer manages presentation, accessibility, and local interaction behavior.

### Chat Core Mingo Welcome

Provides the reusable welcome and empty-state experience for Mingo. It includes onboarding and quick-action affordances, file attachment presentation, navigation behavior, record actions, system and ticket event messages, credential diagnostics, and usage-formatting primitives.

The primary implementation is [`mingo-welcome.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-welcome.tsx).

### Chat Engine and Transport

Coordinates chat runtime behavior, including:

- Thread and side-panel state.
- Transport and conversation history.
- Engine and stream lifecycle.
- Chunk processing and context propagation.

This layer connects host-provided transport implementations with the shared Chat Core state model.

### Chat Stream Processing

Normalizes streamed responses into predictable conversation updates. Its core responsibilities include:

- Reducing incoming chat events.
- Maintaining dialog state.
- Batching response deltas.
- Publishing consistent loading, processing, success, and failure states.

### Chat Types

The type groups define stable contracts for:

- API requests and responses.
- Chat component properties.
- Context items and entities.
- Messages and message metadata.
- Network and processing state.
- Unified chat state.

These contracts allow Chat Core components to remain reusable across different OpenFrame hosts and transport implementations.

### Chat Entity Cards

Renders entity-aware content inside conversations. Cards support presentation, disclosure, media, employee and portrait content, dispatch actions, and navigation callbacks supplied by the host application.

### Chat Hooks and Utilities

Hooks and utilities provide shared behavior for:

- Conversation and thread interaction.
- Message and stream handling.
- Loading and lifecycle state.
- Context and entity integration.
- Formatting, navigation, and responsive composition.

## Documentation References

- [Chat Core source directory](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/chat)
- [Chat protocol source directory](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/chat-protocol)
- [Mingo Welcome implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-welcome.tsx)