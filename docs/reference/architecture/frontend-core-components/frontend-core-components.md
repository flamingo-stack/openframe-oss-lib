# Frontend Core Components

## Purpose

Frontend Core Components is the primary reusable UI module in OpenFrame OSS Library. It provides presentation components, interaction patterns, type contracts, hooks, utilities, and feature compositions for OpenFrame applications and embedded experiences.

The module is designed to keep host applications responsible for data fetching, persistence, routing, authentication, and backend integration while providing consistent:

- Layout, navigation, and responsive behavior.
- Chat, assistant, ticket, and remote-support experiences.
- Tables, filters, pagination, loading states, and empty states.
- Device, software, policy, log, and knowledge-base views.
- Markdown, media, video, embed, and documentation rendering.
- Authentication, onboarding, scheduling, notifications, and content workflows.
- Accessibility, keyboard interaction, responsive presentation, and design-system styling.

The module is located at [`openframe-frontend-core/src/components`](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components) and contains approximately 1,218 documented core components. It is published as `@flamingo-stack/openframe-frontend-core` at version `0.0.108`.

## Architecture Overview

Frontend Core Components is a host-driven component layer. Host applications supply domain data and integration callbacks, while the library coordinates rendering, interaction, state presentation, and reusable UI behavior.

```mermaid
flowchart LR
    Host["Host Application"] --> Features["Feature Components"]
    Host --> UI["UI Components"]
    Host --> Chat["Chat Core"]
    Host --> Navigation["Navigation Core"]
    Host --> Providers["Contexts and Providers"]

    Features --> UI
    Features --> Types["Shared Types and Schemas"]
    Chat --> Hooks["Chat Hooks"]
    Chat --> Protocol["Chat Protocol"]
    Chat --> UI
    Navigation --> UI
    Providers --> UI

    Hooks --> Transport["Host Transport and APIs"]
    Features --> HostServices["Host Services and Persistence"]
```

The module does not define a single runtime pipeline. Instead, it provides composable layers:

- **Feature components** compose complete workflows such as devices, scripts, policies, logs, tickets, software, and onboarding.
- **Chat components** provide conversation surfaces, message rendering, entity cards, transport adapters, and stream processing.
- **UI components** provide reusable tables, forms, menus, dialogs, loading states, media surfaces, and responsive primitives.
- **Navigation and providers** supply application-shell layout, theme state, page context, and shared runtime integration.
- **Types, schemas, hooks, and utilities** establish contracts between host applications, backend services, and visual components.

## Module Structure

```mermaid
flowchart TD
    Components["Frontend Core Components"] --> ChatCore["Chat Core"]
    Components --> FeatureAreas["Feature Areas"]
    Components --> NavigationCore["Navigation Core"]
    Components --> UiAreas["UI Areas"]
    Components --> ContentAreas["Content and Media"]
    Components --> SharedPrimitives["Shared Primitives"]

    ChatCore --> ChatEngine["Chat Engine and Transport"]
    ChatCore --> ChatCards["Chat Entity Cards"]
    ChatCore --> ChatTypes["Chat Types"]
    ChatCore --> ChatUtils["Chat Utilities"]

    FeatureAreas --> Devices["Devices"]
    FeatureAreas --> Scripts["Scripts"]
    FeatureAreas --> Software["Software"]
    FeatureAreas --> Policies["Policies"]
    FeatureAreas --> Tickets["Tickets and Conversations"]

    UiAreas --> DataTable["Data Table"]
    UiAreas --> Markdown["Markdown"]
    UiAreas --> DateDeviceFile["Date, Device, and File UI"]
    UiAreas --> QueryResponsive["Query and Responsive UI"]

    ContentAreas --> Docs["Documentation"]
    ContentAreas --> Embeds["Embeds"]
    ContentAreas --> Video["Video and Transcription"]
    ContentAreas --> Related["Related Content"]

    SharedPrimitives --> Forms["Forms and Inputs"]
    SharedPrimitives --> Loading["Loading and Empty States"]
    SharedPrimitives --> Media["Media and Icons"]
    SharedPrimitives --> Theme["Theme and Providers"]
```

## Core Component Areas

### Chat Core

Chat Core supplies the reusable conversation experience for assistant and support workflows. It includes:

- Chat engine and transport abstractions.
- Conversation history and thread stores.
- Stream decoding, reduction, and delta batching.
- Message, entity, context-item, network, and processing types.
- Chat hooks and transport adapters.
- Entity cards, navigation dispatch, media disclosure, and loading states.
- Assistant information and Mingo welcome surfaces.

Reference documentation includes **Chat Core**, **Chat Engine and Transport**, **Chat Entity Cards**, **Chat Hooks**, **Chat Stream Processing**, **Chat Types**, and **Chat Utilities**.

### Feature Components

Feature areas compose domain-oriented workflows while keeping data access in the host application. The supplied component documentation covers:

- Devices and device selection.
- Scripts, scheduling, and execution history.
- Software actions, package rows, scheduling, and update settings.
- Approval boards and ticket-status configuration.
- Policies and compliance summaries.
- Logs and audit detail drawers.
- Knowledge-base articles and tables.
- Cloud tenants, remote support, time tracking, and meeting scheduling.
- Authentication, onboarding, product demos, releases, and roadmap surfaces.

### Navigation and Application Shell

Navigation Core provides shared application-shell behavior, including:

- Responsive headers and navigation sidebars.
- Mobile navigation and split work areas.
- Docked panels, drawers, and section navigation.
- Unread indicators, footer surfaces, and focus management.
- Host-controlled routes, navigation items, user data, and content slots.

### UI and Data Presentation

The UI areas provide reusable infrastructure for:

- TanStack Table-backed card and grid tables.
- Sorting, filtering, pagination, infinite loading, row selection, and expandable rows.
- Date and time controls.
- Device and file presentation.
- Markdown authoring and rendering.
- Modal, marquee, notification, and responsive surfaces.
- Query results, search, filters, status indicators, and reopening workflows.
- Loading regions, skeletons, empty states, and layout-preserving placeholders.

### Content, Media, and Documentation

Content-focused components support:

- Documentation trees, document viewers, search, and section navigation.
- Markdown rendering with code highlighting, Mermaid support, link resolution, and media policy.
- Figma, Google Sheets, PDF, Claude, and other embed viewers.
- Video playback, captions, transcription, summaries, video bites, and hover previews.
- Related-content sections and typed content-card registries.
- FAQ sections, help-center pages, legal documents, and product-release content.

## Host Integration Model

Frontend Core Components generally use controlled props, typed callbacks, render slots, and provider contexts. A typical integration follows this flow:

```mermaid
sequenceDiagram
    participant Host as Host Application
    participant Component as Frontend Core Component
    participant Service as Host Service
    participant User as User

    Host->>Component: Provide data, configuration, and callbacks
    Component->>User: Render accessible interactive UI
    User->>Component: Trigger an action
    Component->>Host: Emit a typed callback
    Host->>Service: Fetch, mutate, or persist data
    Service-->>Host: Return updated state
    Host-->>Component: Re-render with new state
```

This separation allows the same component to be reused across first-party OpenFrame pages, embedded applications, product demonstrations, and customer-facing surfaces.

## Core Documentation References

The following component documentation provides detailed module-level descriptions:

- **Chat Core** — chat presentation, state, transport, and assistant surfaces.
- **Chat Engine and Transport** — thread stores, history, live tails, request streams, and engine orchestration.
- **Chat Entity Cards** — structured record cards, dispatch, navigation, disclosure, and media behavior.
- **Chat Stream Processing** — framework-independent stream reduction, message accumulation, and dialog state.
- **Chat Types** — API, component, entity, message, network, processing, and context-item contracts.
- **Chat Utilities** — navigation, history reconciliation, attachments, persistence, citations, and shared chat helpers.
- **Navigation Core** — responsive application-shell and navigation primitives.
- **UI Data Table** — table context, columns, filtering, sorting, pagination, selection, and row rendering.
- **UI Markdown Marquee Modal** — Markdown authoring and rendering, motion surfaces, and modal support.
- **Docs Section** — document trees, retrieval, rendering, search, and responsive documentation navigation.
- **Embeds Section** — external document, file, media, and iframe-based viewers.
- **Features Devices** — device rows, facets, tables, grids, filters, and selection.
- **Features Scripts** — script management, scheduling, and execution history.
- **Features Software** — software installation, updates, package selection, and scheduling.
- **Features Policies** — policy status classification, summaries, and compliance tables.
- **Features Logs** — activity and audit tables, filters, source labels, and detail drawers.
- **Textarea Tickets** — ticket creation, ticket lists, conversations, attachments, and replies.
- **Meeting Scheduler** — scheduling directories, availability, attendee forms, booking, and confirmation.
- **Provider Theme** — standard and dynamic theme providers.
- **Related Content** — content selection, hydration, card registration, and responsive sections.

Representative source references:

- [`frontend-core-components`](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components)
- [`chat`](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/chat)
- [`features`](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/features)
- [`ui`](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/ui)
- [`contexts`, `hooks`, and `nats`](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src)