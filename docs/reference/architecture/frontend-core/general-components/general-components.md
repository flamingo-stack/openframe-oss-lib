# General Components

## Purpose

General Components is a shared frontend module within `openframe-frontend-core`. It provides reusable React and TypeScript components for common OpenFrame presentation, styling, content, security-story, and host-integration workflows.

The module contains 172 components and is published as part of `@flamingo-stack/openframe-frontend-core` version `0.0.108`. It is designed for reuse across the OpenFrame frontend and embedded hosts through configurable properties, callbacks, endpoints, navigation behavior, and render slots.

## Repository Structure

```text
openframe-frontend-core/src
└── general-components
    ├── general-components-next-styles-d
    │   └── Source: openframe-frontend-core/scripts
    │   └── Components: 111
    └── general-components-security-stories-view
        └── Source: openframe-frontend-core/src/components/shared/security-story
        └── Components: 61
```

## Architecture Overview

```mermaid
flowchart TD
    general_components["General Components"] --> next_styles["General Components Next Styles D"]
    general_components --> security_stories["General Components Security Stories View"]

    next_styles --> style_helpers["Next.js Style Build Helpers"]
    next_styles --> shared_ui["Shared Presentation and Workflow Components"]

    security_stories --> story_list["Security Story List and Detail Views"]
    security_stories --> cve_surfaces["CVE and Evidence Surfaces"]
    security_stories --> mingo_flow["Mingo Fix Flow"]

    host["OpenFrame or Embedded Host"] --> general_components
    general_components --> host_config["Host Configuration"]
    host_config --> endpoints["Endpoints"]
    host_config --> navigation["Navigation Callbacks"]
    host_config --> branding["Branding and Render Slots"]
```

## Component Responsibilities

### General Components Next Styles D

This component area combines stylesheet-build helpers with reusable presentation components, page chrome, forms, loading primitives, search and content-list surfaces, media tools, theme providers, and shared OpenFrame workflows.

It is host-configurable rather than tied to a single application. Consumers provide endpoint paths, navigation callbacks, render slots, initial data, and branding values as needed.

### General Components Security Stories View

This component area provides reusable surfaces for discovering, filtering, reading, and acting on security stories. It supports:

- Paginated story lists with optional server-rendered initial data.
- URL-driven search, urgency, tag, and page state.
- Loading, empty, error, retry, and not-found states.
- List, grid, digest, detail, CVE, and evidence presentations.
- CVE severity, exploitability, EPSS, product, advisory, and technical information.
- Host-configured links, downloads, sharing, PDF behavior, and Mingo integration.

## Data Flow

```mermaid
sequenceDiagram
    participant Host as OpenFrame Host
    participant View as Security Stories View
    participant Api as Host Configured API
    participant User as User

    Host->>View: Provide endpoint and initial configuration
    View->>Api: Request stories with filters and pagination
    Api-->>View: Return story data and metadata
    View-->>User: Render list, grid, or detail surface
    User->>View: Change search, urgency, tag, or page
    View->>Api: Request updated story results
    Api-->>View: Return filtered results
    View-->>User: Update the presentation
```

## Core Components Documentation

- **General Components Next Styles D** — documents the stylesheet-build helpers, reusable presentation components, host configuration, and shared frontend workflows under `openframe-frontend-core/scripts`.
- **General Components Security Stories View** — documents security-story discovery, filtering, detail views, CVE exploration, evidence presentation, and Mingo integration under `openframe-frontend-core/src/components/shared/security-story`.

These two component areas are the core documentation boundaries for General Components. The module has no additional child modules in the provided repository structure.