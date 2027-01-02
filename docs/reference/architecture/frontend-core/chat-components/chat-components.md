# Chat Components

## Purpose

The **Chat Components** module provides the reusable presentation layer for OpenFrame chat experiences in the `openframe-frontend-core` package. It contains components for conversation surfaces, message rendering, entity cards, onboarding, activity feedback, usage indicators, and stream-aware chat interactions.

The module contains **224 components** under:

`openframe-frontend-core/src/components/chat`

It consumes shared chat protocol types and works with the chat engine, transport, hooks, utilities, and host-provided callbacks. Transport and conversation state remain outside the presentation components, allowing the same components to support embedded chat, assistant panels, ticket drawers, and other host-owned layouts.

## Architecture Overview

```mermaid
flowchart TD
    Protocol["Chat Protocol and Shared Types"] --> Engine["Chat Engine and Transport"]
    Engine --> Stream["Chat Stream and Delta"]
    Stream --> Messages["Chat Message and Body"]
    Protocol --> Cards["Chat Entity Cards"]
    Protocol --> Activity["Chat Activity and Prompts"]
    Engine --> MainUi["Chat Main UI"]
    MainUi --> Messages
    MainUi --> Cards
    MainUi --> Activity
    MainUi --> Mingo["Chat Mingo and Onboarding"]
    Messages --> Surfaces["Host Chat Surfaces"]
    Cards --> Surfaces
    Activity --> Surfaces
    Mingo --> Surfaces
    Usage["Chat Usage"] --> Surfaces
    RefTypes["Chat Ref Types"] --> Cards
```

## Core Components

| Component | Responsibility | Documentation |
| --- | --- | --- |
| Chat Activity And Prompts | Presents work-in-progress activity, approvals, citations, suggestions, quick actions, onboarding, and chat-state feedback. | [Chat Activity And Prompts](chat_activity_and_prompts.md) |
| Chat Main UI | Provides complete chat surfaces, including navigation, history, message threads, composers, attachments, contextual records, and responsive layouts. | [Chat Main UI](chat_main_ui.md) |
| Chat Engine And Transport | Coordinates chat transports, streamed turns, history hydration, reconnect behavior, dialog management, and unified chat state. | [Chat Engine And Transport](chat_engine_and_transport.md) |
| Chat Entity Cards | Renders record references as cards, chips, loading states, failure states, and expandable media disclosures. | [Chat Entity Cards](chat_entity_cards.md) |
| Chat Message And Body | Derives message authorship, renders message parts, groups tool activity, reports interruptions, and materializes record cards. | [Chat Message And Body](chat_message_and_body.md) |
| Chat Mingo And Onboarding | Supplies Mingo conversation rails, history, archive controls, onboarding cards, dialog actions, and activity visuals. | [Chat Mingo And Onboarding](chat_mingo_and_onboarding.md) |
| Chat Stream And Delta | Accumulates streamed messages, manages dialog state, batches deltas, and exposes stable state to chat consumers. | [Chat Stream And Delta](chat_stream_and_delta.md) |
| Chat Usage | Defines usage data contracts and deterministic rules for context-token calculations, formatting, and usage indicators. | [Chat Usage](chat_usage.md) |
| Chat Ref Types | Defines the `ChatRef` contract used by chat cards, chips, and host-specific entity renderers. | [Chat Ref Types](chat_ref_types.md) |

## Data Flow

```mermaid
sequenceDiagram
    participant Host as Host Application
    participant Runtime as Chat Runtime
    participant Engine as Chat Engine
    participant Stream as Stream State
    participant Components as Chat Components

    Host->>Runtime: Provide transport and host callbacks
    Runtime->>Engine: Create unified chat state
    Engine->>Stream: Apply history and streamed entries
    Stream-->>Components: Expose messages and activity state
    Components-->>Host: Render chat surfaces and dispatch actions
    Host->>Runtime: Send prompts, approvals, or navigation actions
```

## Repository Structure

```text
openframe-frontend-core/
└── src/
    └── components/
        └── chat/
            ├── activity-and-prompts/
            ├── main-ui/
            ├── engine-and-transport/
            ├── entity-cards/
            ├── message-and-body/
            ├── mingo-and-onboarding/
            ├── stream-and-delta/
            ├── usage/
            └── ref-types/
```

The module is supported by neighboring frontend-core areas:

- **Chat Protocol Core** supplies shared protocol and message-part contracts.
- **Chat Hooks** provides reusable state and runtime integrations.
- **Chat Types** defines shared TypeScript data models.
- **Chat Utils** supplies activity, history, navigation, attachment, prompt, icon, and display helpers.