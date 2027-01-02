# Types Announcement

The Types Announcement module is the TypeScript contract for OpenFrame announcements. It defines the shared data model, API payloads and responses, filtering and sorting options, icon upload shapes, validation metadata, and component props used to create, administer, and display announcement bars.

The module is located in `openframe-frontend-core/src/types/announcement.ts` and is published as part of the `@flamingo-stack/openframe-frontend-core` package. It is a type and configuration boundary rather than a data-fetching or rendering implementation: consumers use these definitions to keep announcement data consistent across API clients, administrative forms, list views, and the announcement bar.

## Purpose and Scope

Types Announcement centralizes the contract for the announcement lifecycle:

- **Authoring** — create and update payloads describe announcement content, platform targeting, surfaces, call-to-action behavior, and ownership.
- **Delivery** — `Announcement` and `AnnouncementResponse` describe the hydrated record returned to an announcement bar.
- **Administration** — list, filter, sort, form, and validation types support management screens.
- **Presentation** — `AnnouncementBarProps`, icon types, and CTA fields describe how a host renders and dismisses an announcement.
- **Assets** — asset records and icon-upload types describe uploaded media and custom icon workflows.

The module deliberately separates persisted or wire data from form state. For example, JSON icon properties are represented as strings in form data but as objects on announcement records.

## Architecture Overview

Types Announcement sits at the boundary between platform data, shared frontend utilities, API contracts, and UI consumers. It imports platform filtering and legacy platform types, plus the entity-platform association used to represent multi-platform targeting.

```mermaid
flowchart LR
    PlatformTypes["Platform Types"] --> AnnouncementTypes["Types Announcement"]
    EntityPlatform["Entity Platform Association"] --> AnnouncementTypes
    AnnouncementTypes --> ApiLayer["Announcement API Client"]
    AnnouncementTypes --> AdminUI["Announcement Administration UI"]
    AnnouncementTypes --> BarUI["Announcement Bar"]
    AnnouncementTypes --> IconRegistry["Icon Registry and Resolver"]
    AnnouncementTypes --> HostShell["Web, Desktop, or Mobile Host"]
```

The module does not own persistence, routing, authentication, dismissal storage, or icon rendering. Those responsibilities remain with the consumers that implement the contracts.

## Core Domain Model

### Announcement

`Announcement` is the hydrated announcement record used by delivery and administrative consumers. Its required fields establish the minimum record:

- `id` identifies the announcement.
- `title` and `description` contain the primary content.
- `background_color` provides the administrator-selected bar color.
- `is_active` controls whether the announcement is eligible for delivery.
- `created_at` and `updated_at` provide ISO-like timestamp strings.

Optional fields extend the record without forcing every consumer to provide them:

- `short_title` supplies a compact title for constrained layouts.
- `icon_name`, `icon_url`, and `icon_props` describe the main announcement icon.
- `announcement_platforms` contains hydrated, featured-first `EntityPlatformAssoc` records. The model intentionally does not expose a singular platform or `platform_id`.
- `excluded_paths` prevents display on selected paths.
- `surfaces` limits display to `web`, `desktop`, or `mobile`.
- CTA fields control button text, icon, URL, target, visibility, and custom colors.
- `created_by` and `created_by_user` identify the author when available.
- `announcement_assets` contains uploaded asset records.

### Announcement Surfaces

`ANNOUNCEMENT_SURFACES` is the runtime tuple containing `web`, `desktop`, and `mobile`. `AnnouncementSurface` is derived from that tuple, so consumers can use the same finite set at runtime and compile time.

A missing, `null`, or empty `surfaces` value means the announcement applies to every surface. A non-empty value is an allow-list. The host supplies the current surface through `AnnouncementBarProps.surface`, whose default is `web`.

```mermaid
flowchart TD
    Announcement["Announcement"] --> SurfaceCheck{"Surface list present?"}
    SurfaceCheck -->|"No, null, or empty"| EverySurface["Eligible on every surface"]
    SurfaceCheck -->|"Yes"| MatchSurface{"Host surface included?"}
    MatchSurface -->|"Yes"| SurfaceVisible["Eligible on this surface"]
    MatchSurface -->|"No"| SurfaceHidden["Collapsed on this surface"]
```

### Announcement Assets

`AnnouncementAsset` represents an uploaded file associated with an announcement. It includes the owning `announcement_id`, original `file_name`, public or resolved `file_url`, byte `file_size`, `mime_type`, storage `upload_path`, and `created_at` timestamp.

## API Contract Types

### CreateAnnouncementData

`CreateAnnouncementData` is the required shape for creating an announcement. It requires `title`, `description`, `background_color`, and `created_by`; all other content, targeting, CTA, and activation fields are optional.

The `platforms` property is a string array representing the entity-platform set selected by the author. It is not a singular platform identifier. `is_active` may be omitted so the API or DAL can apply its default.

### UpdateAnnouncementData

`UpdateAnnouncementData` is a partial update shape. Every announcement field that can be edited is optional, allowing a caller to send only changed values. The update shape includes the same platform, surface, path, icon, CTA, and color concepts as creation, but does not require `created_by`.

### AnnouncementResponse

`AnnouncementResponse` is the wire envelope for the active-announcement endpoint. Its `announcement` property is either a complete `Announcement` or `null` when no active announcement is available. Keeping the envelope typed in one place prevents the route and `AnnouncementBar` fetch hook from drifting apart.

### AnnouncementListResponse

`AnnouncementListResponse` returns an array of announcements and a pagination object containing:

- `page` — current page number.
- `page_size` — number of records requested or returned per page.
- `total_count` — total records matching the query.
- `total_pages` — calculated page count.

The optional `filters` echo legacy platform and active-state filters used to produce the result.

## Query, Filter, and Sort Types

`GetAnnouncementsOptions` describes list-query parameters:

| Property | Meaning |
| --- | --- |
| `platform` | A `PlatformFilter`, including the `all` option supplied by the platform types module. |
| `is_active` | Restricts results to active or inactive records. |
| `page` | Requested page number. |
| `pageSize` | Requested page size. |
| `sortBy` | Sorts by `created_at`, `updated_at`, or `title`. |
| `sortOrder` | Sort direction, either `asc` or `desc`. |

`AnnouncementFilters` is a broader internal or administrative filter shape. It supports a legacy platform value, active state, creator ID, and free-text search.

`AnnouncementSortOptions` supports `created_at`, `updated_at`, `title`, or `platform` as its field and `asc` or `desc` as its direction. The list query type and administrative sort type intentionally do not have identical field sets: callers should use the type corresponding to the API or UI boundary they are implementing.

## Form and Component Contracts

### AnnouncementFormData

`AnnouncementFormData` is optimized for controlled form state. Required fields represent the values a form must keep present, including:

- announcement text and background color;
- selected icon and platform array;
- active state;
- CTA enabled state, text, icon, icon visibility, URL, and target.

The form keeps `icon_props` and `cta_icon_props` as JSON strings because inputs edit serialized values. Submission code must parse or normalize these values before producing `CreateAnnouncementData` or `UpdateAnnouncementData`.

The form also carries optional `short_title`, excluded paths, custom CTA colors, and selected surfaces. Its surface comment defines an important UI convention: the form should never submit an empty selection as a user-facing selection; an empty persisted value means all surfaces.

### AnnouncementBarProps

`AnnouncementBarProps` controls delivery and rendering behavior:

- `initialAnnouncement` is an SSR seed. `null` means the server resolved that nothing should be shown; `undefined` means client-only mode and allows the bar to fetch on mount.
- `previewMode` makes the bar render-only. It disables fetch and revalidation, makes dismissal inert, and prevents storage side effects.
- `dismissible` controls whether the close button is rendered and defaults to true.
- `surface` identifies the host surface and defaults to `web`.
- `className` allows host styling.
- `onExpandedChange` reports whether the bar is currently visible, including transitions caused by arrival, dismissal, deactivation, or path exclusion.

The callback is useful when a host has one top-bar slot and needs to coordinate its own layout around the announcement.

### AnnouncementFormProps and AnnouncementListProps

`AnnouncementFormProps` binds an optional existing announcement to a form and requires asynchronous submission, cancellation, and an available icon list. `isLoading` communicates submit or load state.

`AnnouncementListProps` supplies the list records and mutation callbacks for edit, delete, and active-state toggling. The list owns no persistence itself; callbacks keep the component reusable across API and administrative implementations.

## Icon and CTA Configuration

### Default CTA and Icon Constants

`ANNOUNCEMENT_DEFAULT_ICON` is `openframe-logo`, the fallback used by the bar, form, and preview when no icon is selected.

`ANNOUNCEMENT_CTA_DEFAULTS` centralizes the default CTA button colors:

- `background`: `#1A1A1A`
- `text`: `#FAFAFA`

These are administrator-selected data colors, not design-system surface tokens.

### Icon Types

`AvailableSvgIcon` describes an icon option exposed to a form: a stable `name`, human-readable `display_name`, and `component_name`.

`SvgIcon` describes the registry representation. It contains a `name`, display `label`, and an optional pre-resolved React SVG component. The current registry convention passes `null` for `component`; consumers resolve the glyph from its name through the shared icon resolver.

`AVAILABLE_SVG_ICONS` provides the built-in choices:

- OpenFrame, OpenMSP, and Flamingo logos;
- `megaphone`, `bell`, `info`, `star`, `rocket`, and `package` Lucide icons.

The Flamingo label is derived from `BRAND_NAME`, so the visible brand name follows the shared platform identity configuration.

### Upload Types

`IconUploadData` contains a browser `File` and an optional `announcement_id`. `IconUploadResponse` reports success and, when available, the resulting URL, file name, size, or an error message. The response is intentionally tolerant of partial success metadata so upload callers can handle server-side error responses without relying on an exception-only contract.

## Validation and Errors

`AnnouncementValidation` is metadata for UI validation rules rather than a validator implementation. It describes requiredness and length bounds for title and description, a regular-expression pattern for background colors, valid icon options, and valid legacy platform options.

`AnnouncementError` standardizes an error code and human-readable message, with optional details for diagnostic context. The type can be used by API adapters and form error presenters without coupling them to a particular transport.

## Data Flow

The primary delivery path combines server-side seeding, client-side fetching, target checks, and bar callbacks.

```mermaid
sequenceDiagram
    participant Host as Host Shell
    participant Bar as Announcement Bar
    participant API as Announcement API
    participant Store as Dismissal Storage
    Host->>Bar: Render with optional initialAnnouncement and surface
    alt SSR seed is present
        Bar->>Bar: Use seeded announcement
    else Client-only mode
        Bar->>API: Request active announcement
        API-->>Bar: AnnouncementResponse
    end
    Bar->>Bar: Check active state, surface, and excluded path
    Bar->>Store: Read dismissal state when not in preview mode
    Store-->>Bar: Dismissed or not dismissed
    Bar-->>Host: onExpandedChange(expanded)
    Host-->>Bar: Render content, CTA, icon, or nothing
```

The type layer expresses this flow but does not prescribe the concrete API URL, storage mechanism, or request library. `AnnouncementBarProps` explicitly documents that the client-only fetch obtains its endpoint from the host's endpoints runtime provider.

## Announcement Eligibility Process

A consumer can model display eligibility as the following sequence:

```mermaid
flowchart TD
    Start["Announcement candidate"] --> Active{"Is active?"}
    Active -->|"No"| Hidden["Do not show"]
    Active -->|"Yes"| Surface{"Does the surface match?"}
    Surface -->|"No"| Hidden
    Surface -->|"Yes"| Path{"Is the current path excluded?"}
    Path -->|"Yes"| Hidden
    Path -->|"No"| Dismissed{"Was it dismissed?"}
    Dismissed -->|"Yes"| Hidden
    Dismissed -->|"No"| Expanded["Show announcement bar"]
```

The `excluded_paths` comments describe two related matching expectations: the hydrated record documents regular expressions matched against the whole path, while create and update payload comments describe exact matches. Implementations should agree on one server and client interpretation before accepting patterns more complex than literal paths.

## Create and Update Lifecycle

```mermaid
flowchart LR
    Admin["Administrator"] --> Form["Announcement Form"]
    Form --> Validate["Validation Metadata"]
    Validate -->|"Valid"| CreateOrUpdate{"Create or update?"}
    CreateOrUpdate -->|"Create"| CreatePayload["CreateAnnouncementData"]
    CreateOrUpdate -->|"Update"| UpdatePayload["UpdateAnnouncementData"]
    CreatePayload --> API["Announcement API"]
    UpdatePayload --> API
    API --> Record["Announcement"]
    Record --> List["Announcement List"]
    Record --> Bar["Announcement Bar"]
    Validate -->|"Invalid"| Form
```

This lifecycle highlights the intended type boundaries: form state is not the same as the API payload, and the API record is not the same as the list controls. In particular, JSON strings from form controls need normalization before they become object-valued icon properties.

## Compatibility and Consumer Guidance

- Use `Announcement` for hydrated records and rendering inputs, not `CreateAnnouncementData` for display.
- Use `CreateAnnouncementData` and `UpdateAnnouncementData` at the API boundary; do not make update callers fabricate required creation fields.
- Treat `announcement_platforms` as the authoritative hydrated platform association on records. Do not reintroduce a singular `platform_id` field in new consumers.
- Use `PlatformFilter` for list queries when callers need the `all` option, and reserve `LegacyPlatform` for legacy filter and validation contracts.
- Treat `surfaces: null` and `surfaces: []` as all surfaces when evaluating records.
- Keep preview mode side-effect free: no fetch, revalidation, dismissal cookie, or local-storage write should be introduced by a consumer honoring `previewMode`.
- Render an announcement only after applying active-state, surface, excluded-path, and dismissal checks.
- Preserve CTA target values as `_self` or `_blank`; do not widen the contract without coordinating with all consumers.
- When adding icon options, update the registry and the available-icon shape together so forms and renderers expose the same names.

## Module Boundaries

Types Announcement is intentionally focused on shared contracts. It does not define:

- API routes or HTTP methods;
- database schemas or persistence operations;
- the announcement bar's fetch implementation;
- dismissal cookie or local-storage serialization;
- platform configuration loading;
- icon component implementations;
- form validation execution.

Those concerns should consume these types rather than duplicate their shapes. This keeps announcement delivery, administration, and host integrations aligned while allowing each layer to choose its own runtime implementation.
