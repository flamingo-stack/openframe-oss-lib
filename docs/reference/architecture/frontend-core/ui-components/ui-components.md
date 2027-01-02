# Ui Components

## Purpose

The **Ui Components** module is the shared React and TypeScript UI layer of `@flamingo-stack/openframe-frontend-core`. It provides reusable presentation and interaction primitives for OpenFrame pages, including forms, tables, navigation, filters, dialogs, media, loading states, accessibility behavior, and domain-oriented interface patterns.

The module is primarily presentational. Consuming features provide data, application state, persistence, authorization, and navigation callbacks. Ui Components standardizes rendering, responsive behavior, keyboard interaction, loading feedback, and design-system conventions.

## Repository Structure

- **Source path:** `openframe-frontend-core/src/components/ui`
- **Component count:** 323
- **Published package:** `@flamingo-stack/openframe-frontend-core`
- **Parent module:** `frontend-core`

Major component areas include:

- Actions, menus, requirements, and administration forms
- Autocomplete, inputs, textareas, checkboxes, date pickers, and file uploads
- Data tables, filters, pagination, sorting, and search
- Cards, badges, avatars, status indicators, and information rows
- Markdown, embeds, media, video, and image-related components
- Modals, drawers, notifications, overlays, and confirmation flows
- Tabs, navigation, selectors, and responsive layout primitives
- Tickets, devices, users, departments, tags, and other operational UI surfaces
- Loading, skeleton, lazy-mount, truncation, and layout-preservation utilities

## Architecture Overview

Ui Components is organized as a collection of composable components. Feature consumers supply typed props and callbacks, while shared hooks, contexts, utilities, and design-system primitives provide common behavior.

```mermaid
flowchart TD
    Consumer["Feature or Page Consumer"] --> Contracts["Typed Component Contracts"]
    Contracts --> Components["Ui Components"]
    Components --> SharedUI["Shared UI Primitives"]
    Components --> Hooks["Hooks and State Helpers"]
    Components --> Contexts["Contexts and Providers"]
    Components --> Types["Shared Types and Schemas"]
    Components --> Utilities["Formatting and Interaction Utilities"]
    SharedUI --> Presentation["Responsive and Accessible Presentation"]
    Hooks --> Presentation
    Contexts --> Presentation
    Types --> Contracts
    Utilities --> Presentation
    Presentation --> Consumer
```

The module keeps domain orchestration outside the component layer. Components emit user intent through callbacks such as `onChange`, `onSelect`, `onConfirm`, `onSearchChange`, and `onRemove`; host features decide how those events affect application state or backend services.

## Interaction and Rendering Flow

```mermaid
sequenceDiagram
    participant Host as Feature Consumer
    participant Component as Ui Component
    participant Hooks as Shared Hooks
    participant Primitive as Design System Primitive
    participant Callback as Host Callback

    Host->>Component: Provide props and controlled state
    Component->>Hooks: Read loading, responsive, or interaction state
    Component->>Primitive: Compose shared visual primitives
    Primitive-->>Component: Render accessible UI
    Component-->>Host: Render component state
    Host->>Component: User interaction occurs
    Component->>Callback: Emit typed callback
    Callback-->>Host: Update state or perform application work
    Host->>Component: Provide updated props
```

## Core Component Documentation

Detailed documentation is organized by focused component groups and generated sub-modules:

- [Content Loader](content_loader.md) and [Crossfade Panels](crossfade_panels.md) document loading placeholders and keep-mounted transitions.
- [Feature List](ui-feature-list-field/feature-list/feature-list.md) and [Field Wrapper](ui-feature-list-field/field-wrapper/field-wrapper.md) document feature rows, process steps, labels, validation messages, and accessibility metadata.
- [Tab Navigation](tab_navigation.md), [Tab Selector](tab_selector.md), and [Table Pagination](table_pagination.md) document view navigation and table paging.
- [Sticky Action Bar](sticky_action_bar.md) documents scroll-aware action surfaces and the `useBetweenAnchors` visibility hook.

Additional core areas include Ui Data Table, Ui Markdown, Ui Actions Menu, Ui Autocomplete, Ui Date Picker, Ui File Upload, Ui Searchable Select, Ui Tags, Ui Ticket components, and Ui Responsive Scroll Search. Their implementations are located under `openframe-frontend-core/src/components/ui` and are exported through `@flamingo-stack/openframe-frontend-core`.

## Design Boundaries

Ui Components generally follow these boundaries:

- **Presentation:** Components own layout, semantics, visual states, and interaction feedback.
- **Controlled state:** Consumers usually own selected values, open state, records, and persistence.
- **Shared behavior:** Hooks and providers centralize loading, responsive behavior, overlay coordination, and accessibility conventions.
- **Composable contracts:** Components accept typed data and callbacks rather than directly coupling to feature-specific services.
- **Stable loading:** Skeletons and loading scopes preserve the shape of the final interface where practical.
- **Accessible interaction:** Components provide keyboard behavior, ARIA relationships, focus handling, and responsive alternatives for common controls.