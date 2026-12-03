# Frontend Core Schemas Types Utils

## Purpose

The **Frontend Core Schemas Types Utils** module is the shared contract and utility layer for the OpenFrame frontend. It is located at `openframe-frontend-core/src/schemas, types, utils` and contains 396 components.

The module centralizes:

- TypeScript domain contracts for frontend features.
- Zod schemas and validation rules for form and API boundaries.
- Server-safe utilities for formatting, URL composition, storage, media, Markdown, navigation, attribution, and platform behavior.
- Shared configuration and metadata used across frontend hosts, embedded surfaces, API clients, and presentation components.

Most components are intentionally framework-independent and data-oriented. They define contracts or deterministic transformations rather than owning persistence, network requests, rendering, or application state.

## Architecture Overview

```mermaid
flowchart LR
    Sources["API Responses, User Input, and Browser State"] --> Schemas["Schemas"]
    Sources --> Types["Types"]
    Sources --> Utils["Utilities"]
    Schemas --> Contracts["Validated Contracts"]
    Types --> Contracts
    Utils --> Presentation["Frontend Presentation"]
    Utils --> DataAccess["Data Access and Host Integrations"]
    Contracts --> Components["Shared Components and Features"]
    DataAccess --> Components
    Presentation --> Hosts["OpenFrame Frontend Hosts"]
    Components --> Hosts
```

The module separates responsibilities into three cooperating areas:

- **Schemas** validate and shape external or user-provided data.
- **Types** describe domain records, API envelopes, component properties, and workflow state.
- **Utils** provide reusable, deterministic behavior for consumers that need formatting, URL handling, parsing, browser integration, or domain-specific resolution.

## Core Areas

### Schemas

Schema modules establish reusable validation boundaries for frontend forms and API payloads. Notable examples include:

- **Schemas Contact** — contact form fields, option sets, LinkedIn URL validation, and API response contracts.
- **Schemas Meeting Booking** — scheduling metadata, booking form controls, deferred Zod schema construction, and booking policy helpers.

### Types

The type surface covers shared OpenFrame domains and presentation contracts, including:

- Authentication, profiles, employees, teams, departments, and platform identity.
- Blog content, case studies, customer interviews, product releases, and media.
- Vendors, categories, technology stacks, access-code cohorts, and waitlists.
- Chat messages, entities, network state, context items, and API contracts.
- Navigation, permissions, operating systems, shell types, logs, downloads, and Trust Center data.
- Video processing, transcripts, speakers, clips, teasers, and AI-assisted interview workflows.

### Utilities

Utility modules provide reusable behavior across browser, server, and embedded contexts, including:

- Platform domains, origins, identity, operating-system metadata, and visitor detection.
- Markdown fences, heading IDs, links, section extraction, and plain-text conversion.
- CSV serialization, search-parameter parsing, formatting, and local-storage adapters.
- Media classification, vendor media compatibility, release-cover selection, and image color analysis.
- Authenticated embedded fetches, SSE subscriptions, upload progress, and social-embed caching.
- Content-reference routing, source grouping, suggestion URLs, and document-tree construction.
- Attribution, form rescue, onboarding storage, fullscreen transitions, scrolling, and same-page hash navigation.

## Component Relationships

```mermaid
flowchart TD
    PlatformDomains["Platform Domains"] --> UrlConsumers["URL and Host Consumers"]
    ContactSchemas["Contact and Booking Schemas"] --> FormFeatures["Form Features"]
    DomainTypes["Domain Types"] --> ApiClients["API Clients and Data Hooks"]
    DomainTypes --> FeatureComponents["Feature Components"]
    MarkdownUtils["Markdown Utilities"] --> ContentViews["Content and Chat Views"]
    MediaUtils["Media Utilities"] --> MediaFeatures["Media and Content Features"]
    AuthUtils["Authentication Utilities"] --> EmbeddedSurfaces["Embedded Surfaces"]
    FormatUtils["Formatting Utilities"] --> Tables["Cards, Tables, and Dashboards"]
```

## Core Component Documentation

The following source references document representative components of the module:

- [Platform Domains](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/platform-domains.ts) — shared URL, hostname, redirect, deployment-origin, and cookie-domain rules.
- [Contact Schemas](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/schemas/contact-schema.ts) — reusable contact validation contracts.
- [Meeting Booking Schemas](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/schemas/meeting-booking-schema.ts) — scheduling forms, booking metadata, and validation.
- [Platform Types](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/platform.ts) — platform records, configuration, filters, and statistics.
- [Video Processing Types](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/video-processing.ts) — transcripts, speakers, clips, teasers, and processing contracts.
- [Markdown Heading IDs](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/markdown-heading-id.ts) — consistent heading discovery and anchor generation.
- [Authenticated Embedded Fetch](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/embed-authed-fetch.ts) — authentication and origin safety for embedded requests.
- [Search Parameters](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/search-params.ts) — shared query-parameter parsing and serialization.
- [Media Type Utilities](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/media-type.ts) — media classification, partitioning, normalization, and identity helpers.

## Design Characteristics

- **Single-source contracts:** Shared schemas and types reduce drift between API producers, data-access code, and frontend consumers.
- **Server-safe utilities:** Many utilities avoid React, DOM, network, and storage dependencies so they can be reused during server rendering and in host applications.
- **Composable boundaries:** Validation, type definitions, and runtime helpers remain separate from feature-specific rendering and persistence.
- **Security-aware behavior:** Origin checks, authenticated fetches, safe URL handling, formula neutralization, and sensitive-field filtering are centralized where applicable.
- **Cross-surface consistency:** Shared registries and helpers keep chat, embedded applications, public pages, administrative tools, and content surfaces aligned.