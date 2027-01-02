# Frontend Core

Frontend Core is the shared TypeScript and React library for OpenFrame frontend applications and embedded hosts. It provides reusable UI components, chat infrastructure, runtime contexts, hooks, domain contracts, browser integrations, and framework-independent utilities.

The module is located at `openframe-frontend-core/src` and contains **2,024 components**. It is published as `@flamingo-stack/openframe-frontend-core`, version `0.0.108`.

## Purpose

Frontend Core provides common building blocks for:

- Chat, assistant, streaming, and NATS experiences.
- Application navigation, layouts, and responsive shells.
- Devices, tickets, boards, documentation, FAQs, and help-center pages.
- Authentication, onboarding, product demos, and platform workflows.
- Shared UI primitives, forms, tables, dialogs, filters, and media.
- Typed domain models for content, vendors, releases, security stories, profiles, and other frontend features.
- Server-safe utilities for URLs, Markdown, storage, media, formatting, attribution, and browser interaction.

The module is designed for host-controlled integration. Applications provide data, endpoints, authentication, routing, persistence, and callbacks, while Frontend Core supplies reusable presentation and interaction behavior.

## Architecture Overview

```mermaid
flowchart TD
    Host["OpenFrame or Embedded Host"] --> Runtime["Contexts and Providers"]
    Host --> Data["Host Data and Endpoint Configuration"]

    Runtime --> Hooks["Hooks and State"]
    Data --> Hooks
    Data --> Types["Shared Types and Schemas"]

    Hooks --> ChatEngine["Chat Engine and Transport"]
    Types --> ChatProtocol["Chat Protocol Core"]
    ChatProtocol --> ChatEngine

    ChatEngine --> ChatComponents["Chat Components"]
    Hooks --> FeatureComponents["Feature Components"]
    Types --> FeatureComponents

    FeatureComponents --> UiComponents["UI Components"]
    FeatureComponents --> Navigation["Navigation Components"]
    FeatureComponents --> General["General Components"]

    Utils["Shared Utilities"] --> ChatComponents
    Utils --> FeatureComponents
    Utils --> UiComponents

    ChatEngine --> Nats["NATS Integration"]
    ChatEngine --> Sse["SSE Subscription"]
    Nats --> External["External Services"]
    Sse --> External
```

## Repository Structure

```text
openframe-frontend-core/src
├── chat-protocol
├── components
│   ├── chat
│   ├── features
│   ├── general-components
│   ├── navigation
│   ├── ui
│   └── shared
├── contexts
├── hooks
├── nats
├── types
└── utils
```

The broader repository also contains the build and style-support files under `openframe-frontend-core/scripts`.

## Core Components

### Chat Protocol Core

Defines the transport-neutral chat contracts and state machinery used to decode streams, restore history, accumulate message parts, process citations and tools, and encode compatible Server-Sent Events.

### Chat Components

Provides the reusable chat presentation layer, including:

- Chat activity and prompts.
- Chat main UI.
- Chat message and body rendering.
- Chat entity cards.
- Chat stream and delta handling.
- Chat engine and transport integration.
- Mingo and onboarding surfaces.
- Chat usage and reference types.

### Chat Hooks

Connects React components to chat runtime contexts, conversation state, streaming adapters, composers, slash commands, playbooks, cards, attachments, and image handling.

### Chat Types

Defines the shared TypeScript contracts for chat modes, messages, network chunks, transports, approvals, tools, entities, attachments, dialogs, and UI integration.

### Chat Utils

Provides framework-independent helpers for chat display layouts, history, navigation, source grouping, attachments, commands, icons, demos, receipts, and persistence.

### General Components

Contains reusable presentation, styling, security-story, and host-integration components.

### UI Components

Provides shared interface primitives for forms, tables, filters, dialogs, media, loading states, accessibility, tickets, devices, users, tags, and responsive layouts.

### Navigation Components

Implements application shells, headers, sidebars, mobile navigation, breadcrumbs, documentation navigation, drawers, work areas, and settings menus.

### Features Capability and Cards

Contains feature-specific card layouts, capability explorers, media and video workflows, filters, selectors, sharing controls, content managers, and configuration sections.

### Devices Components

Provides device-management views, device rows, grids, tables, selectors, filtering metadata, lifecycle status, and host-controlled pagination.

### Docs and Help Center

Supplies reusable document trees, document loading, Markdown rendering, search, navigation, related content, downloads, onboarding, releases, security stories, and Trust Center page composition.

### Contexts and Providers

Defines runtime seams for endpoints, chat, assistant behavior, page topics, page records, and Help Center presentation configuration.

### Hooks and State

Provides React hooks for URL-backed filters, GraphQL and REST parameters, cursor pagination, introspection, schema flattening, browser interaction, persistence, layout measurement, focus management, navigation, and platform configuration.

### NATS Integration

Wraps browser-facing NATS WebSocket behavior with typed clients, connection lifecycle management, shared connections, React context, subscriptions, reconnect handling, and ordered JetStream consumers.

### Platform Domains and Schemas

Centralizes platform identity, deployment origins, cookie-domain behavior, contact-form contracts, meeting-booking contracts, and platform-aware form metadata.

### Types

Contains shared domain contracts for authentication, announcements, blogs, devices, employees, FAQs, logs, navigation, platforms, profiles, releases, security stories, stacks, teams, vendors, video processing, waitlists, and other frontend data models.

### Utilities

Provides reusable server-safe and browser-aware helpers for:

- Markdown parsing, headings, links, sections, and plain-text extraction.
- URL composition, page topics, same-page navigation, search parameters, and campaign attribution.
- Media classification, cover images, vendor media, video-bite identity, and uploads.
- Formatting, country and phone handling, operating-system detection, and platform identity.
- Local storage, onboarding state, form rescue, SSE subscriptions, and authenticated embedded requests.
- AI provider metadata, token-rate calculations, compliance standards, and vendor classification.
- Tree construction, content references, source grouping, social embeds, and program timestamps.

## Component Documentation References

The Frontend Core component documentation is organized by the component groups above. The primary source tree is available at:

[Frontend Core Source Tree](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components)

The most important documentation areas to consult are:

- **Chat Protocol Core** for message, stream, history, and protocol behavior.
- **Chat Components** for reusable chat presentation.
- **Chat Hooks** for React chat integration.
- **Chat Types** for shared chat contracts.
- **Chat Utils** for chat-specific framework-independent helpers.
- **UI Components** for common interface primitives.
- **Navigation Components** for application and site navigation.
- **Devices Components** for device-management views.
- **Docs and Help Center** for documentation and support experiences.
- **Contexts and Providers** for host runtime configuration.
- **NATS Integration** for browser real-time transport.
- **Types** and **Utilities** for shared contracts and cross-feature behavior.