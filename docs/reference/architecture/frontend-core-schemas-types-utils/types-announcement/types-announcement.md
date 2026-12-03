# Types Announcement

The Types Announcement module defines the shared TypeScript contracts for OpenFrame announcement data, administration workflows, announcement-bar rendering, icon selection, filtering, sorting, validation, and file uploads. It is part of the frontend core schemas and types package and is intended to keep API payloads, forms, list views, and runtime announcement presentation aligned.

The source is [`openframe-frontend-core/src/types/announcement.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/announcement.ts).

## Purpose And Scope

Types Announcement is a contract-only module. It does not implement persistence, HTTP requests, rendering, validation logic, or icon resolution. Instead, it describes the data exchanged by those layers:

- **Announcement records** represent persisted announcements and their related assets.
- **Create and update payloads** describe administrator mutations.
- **Query and list contracts** describe filtering, sorting, pagination, and list responses.
- **Presentation props** support the announcement bar, administration forms, and announcement lists.
- **Icon and upload contracts** standardize selectable icons and uploaded icon metadata.
- **Validation contracts** describe validation rules supplied by a consuming application.

```mermaid
flowchart LR
    Admin["Announcement Administration"] --> Form["Announcement Form"]
    Form --> Create["Create Or Update Payload"]
    Create --> Api["Announcement API"]
    Api --> Record["Announcement Record"]
    Record --> List["Announcement List"]
    Record --> Bar["Announcement Bar"]
    Bar --> Host["Web, Desktop, Or Mobile Host"]
    Record --> Assets["Announcement Assets"]
    Assets --> Upload["Icon Upload Contract"]
```

## Module Architecture

The module is organized around one canonical `Announcement` record and several projections of that record. Request types intentionally differ from the stored model: create and update operations use a `platforms` string array, while hydrated records expose `announcement_platforms` entity associations.

```mermaid
flowchart TD
    Model["Announcement"] --> Asset["Announcement Asset"]
    Model --> PlatformAssoc["Entity Platform Associations"]
    Model --> CreateData["Create Announcement Data"]
    Model --> UpdateData["Update Announcement Data"]
    Model --> Response["Announcement Response"]
    Model --> ListResponse["Announcement List Response"]
    CreateData --> FormData["Announcement Form Data"]
    UpdateData --> FormData
    ListResponse --> Filters["Announcement Filters"]
    ListResponse --> Sort["Announcement Sort Options"]
    FormData --> FormProps["Announcement Form Props"]
    Model --> BarProps["Announcement Bar Props"]
    Model --> ListProps["Announcement List Props"]
    IconRegistry["SVG Icon Registry"] --> FormProps
    IconRegistry --> Model
```

## Core Data Model

### Announcement

`Announcement` is the persisted and hydrated representation used by consumers. Its required identity and content fields are:

- `id`: stable announcement identifier.
- `title`: full announcement title.
- `description`: announcement body.
- `background_color`: administrator-selected background color.
- `is_active`: whether the announcement is active.
- `created_at` and `updated_at`: timestamp strings.

It can also carry:

- `short_title`, a compact title for constrained presentation areas.
- `icon_name`, `icon_url`, and `icon_props`, which describe the primary icon.
- `announcement_platforms`, a featured-first collection of hydrated `EntityPlatformAssoc` values.
- `excluded_paths`, which identifies paths where the bar should not appear.
- `surfaces`, which limits presentation to `web`, `desktop`, or `mobile`.
- `created_by` and the optional `created_by_user` summary.
- `announcement_assets`, which contains related uploaded files.

The optional CTA fields are `cta_enabled`, `cta_text`, `cta_icon_name`, `cta_show_icon`, `cta_url`, `cta_target`, `cta_button_background_color`, `cta_button_text_color`, and `cta_icon_props`. The target is constrained to `_self` or `_blank`.

### Announcement Surface

`ANNOUNCEMENT_SURFACES` is the runtime tuple containing `web`, `desktop`, and `mobile`. `AnnouncementSurface` is the corresponding union type. A null or empty `surfaces` value means that the announcement applies to every surface; a populated value limits the bar to the listed surfaces.

A surface is distinct from a platform. A surface describes where the bar is drawn, while platform associations describe which branded or product context owns the announcement.

### Announcement Asset

`AnnouncementAsset` describes a file associated with an announcement:

- `id` and `announcement_id` identify the asset and its parent.
- `file_name`, `file_url`, and `upload_path` locate the file.
- `file_size` and `mime_type` describe the uploaded content.
- `created_at` records creation time.

## API Contracts

### Create And Update Data

`CreateAnnouncementData` contains the required fields needed to create an announcement: `title`, `description`, `background_color`, and `created_by`. It also supports icon configuration, platform selections, activation state, short titles, excluded paths, surfaces, CTA configuration, and icon props.

`UpdateAnnouncementData` contains the same mutable fields, but every field is optional. This makes it suitable for partial-update operations. Neither request type uses a singular `platform_id`; both use `platforms` as a multi-select set.

```typescript
const update: UpdateAnnouncementData = {
  is_active: true,
  surfaces: ['web', 'mobile'],
  cta_enabled: true,
  cta_target: '_blank',
};
```

### Single-Announcement Response

`AnnouncementResponse` is the typed envelope for the active-announcement route. Its `announcement` property is either an `Announcement` or `null` when no active announcement exists. The source documents this wire shape for `GET /api/announcements/active`.

```typescript
const response: AnnouncementResponse = {
  announcement: null,
};
```

### List Response

`AnnouncementListResponse` contains:

- `announcements`: the result collection.
- `pagination.page`: the current page number.
- `pagination.page_size`: the page size.
- `pagination.total_count`: the total number of matching records.
- `pagination.total_pages`: the total number of result pages.
- Optional `filters`, containing legacy platform and active-state filters applied to the response.

The list response is suitable for administrative tables and other paginated management views.

## Querying, Filtering, And Sorting

`GetAnnouncementsOptions` describes client query options:

- `platform` uses `PlatformFilter`, including the `all` option.
- `is_active` limits results by activation state.
- `page` and `pageSize` control pagination.
- `sortBy` accepts `created_at`, `updated_at`, or `title`.
- `sortOrder` accepts `asc` or `desc`.

`AnnouncementFilters` is a broader database or service filtering shape. It supports a legacy `platform`, `is_active`, `created_by`, and free-text `search`.

`AnnouncementSortOptions` supports `created_at`, `updated_at`, `title`, and `platform` as fields, with ascending or descending direction. The additional `platform` option means this utility contract is broader than `GetAnnouncementsOptions.sortBy` and should not be assumed to be a wire-query serialization without an adapter.

```mermaid
flowchart LR
    Options["Get Announcements Options"] --> Platform["Platform Or All"]
    Options --> State["Active State"]
    Options --> Paging["Page And Page Size"]
    Options --> Ordering["Sort Field And Direction"]
    Platform --> Query["Announcement Query"]
    State --> Query
    Paging --> Query
    Ordering --> Query
    Query --> ListResult["Announcement List Response"]
```

## Presentation Contracts

### Announcement Bar

`AnnouncementBarProps` supports both server-seeded and client-only announcement bars.

- `initialAnnouncement` is the SSR seed. `null` means the server resolved that nothing should be shown. An absent value indicates client-only mode.
- `previewMode` makes the bar render-only for administrative live previews. In that mode it does not fetch, revalidate, persist dismissal state, or perform normal dismissal side effects.
- `dismissible` controls whether the dismiss button is rendered and defaults to true in the consuming component.
- `surface` identifies the host surface and defaults to `web` in the consuming component.
- `className` allows host styling.
- `onExpandedChange` reports whether the announcement is currently visible to a host layout.

The props deliberately do not include a per-component URL or platform selector. The source contract says the client-only bar obtains its URL from the `EndpointsRuntime` provider and the host resolves its platform context.

### Announcement Form

`AnnouncementFormProps` defines an administration form boundary:

- Optional `announcement` selects edit mode; omission represents create mode.
- `onSubmit` receives `AnnouncementFormData` and returns a promise.
- `onCancel` exits the form.
- `isLoading` communicates submission or loading state.
- `availableIcons` supplies selectable icon metadata.

`AnnouncementFormData` is a UI-oriented shape. Unlike persisted data, `icon_props` and `cta_icon_props` are JSON strings, because the form stores their editable representation as text. It also makes commonly edited fields required, including title, description, colors, platform selections, activation state, and CTA controls.

### Announcement List

`AnnouncementListProps` supplies an already-loaded collection and management callbacks:

- `onEdit` receives the selected `Announcement`.
- `onDelete` receives an announcement identifier.
- `onToggleActive` receives an identifier and the new active state.
- `isLoading` communicates list or action loading state.

This contract leaves data fetching and mutation orchestration to the consuming feature.

## Icon Contracts And Defaults

`AvailableSvgIcon` describes an icon option for a form with `name`, `display_name`, and `component_name`.

`SvgIcon` describes a registry entry with a `name`, user-facing `label`, and an optional pre-resolved React SVG component. The current registry entries intentionally use `component: null`; consumers resolve the glyph from the icon name through the shared icon resolver.

`AVAILABLE_SVG_ICONS` includes:

- OpenFrame, OpenMSP, and Flamingo logos.
- `megaphone`, `bell`, `info`, `star`, `rocket`, and `package` icons.

`ANNOUNCEMENT_DEFAULT_ICON` is `openframe-logo`.

`ANNOUNCEMENT_CTA_DEFAULTS` centralizes the default CTA colors: background `#1A1A1A` and text `#FAFAFA`. These are administrator-chosen announcement colors rather than design-system surface tokens.

```mermaid
flowchart TD
    Registry["AVAILABLE SVG ICONS"] --> Selection["Icon Selection"]
    Selection --> Form["Announcement Form Data"]
    Selection --> Record["Announcement Icon Name"]
    Record --> Resolver["Shared Icon Resolver"]
    Resolver --> Bar["Announcement Bar Icon"]
    Default["Default OpenFrame Icon"] --> Record
```

## Upload And Error Contracts

`IconUploadData` carries a browser `File` and an optional `announcement_id`. The optional identifier supports both standalone upload flows and uploads associated with an existing announcement.

`IconUploadResponse` reports `success` and optionally returns `file_url`, `file_name`, and `file_size`. When an upload fails, `error` can carry a message.

`AnnouncementError` provides a general structured error shape with a required `code` and `message`, plus optional `details`. It is available for consumers that need richer error handling than the upload-specific error string.

## Validation Contract

`AnnouncementValidation` describes validation metadata rather than validation behavior. It provides requiredness and size constraints for `title` and `description`, a regular-expression `pattern` for `background_color`, valid icon options, and valid legacy platform options.

The validation contract covers `platform`, while current create and update payloads use plural `platforms` entity-platform selections. Consumers should therefore map validation metadata to the current multi-select form model rather than treating it as evidence of a singular persisted platform field.

## Data And Presentation Flow

The following flow shows how an announcement moves through the contracts without implying implementation details about the API or persistence layer.

```mermaid
sequenceDiagram
    participant Admin as Admin Form
    participant Service as Announcement Service
    participant Store as Announcement Store
    participant Host as Announcement Host
    participant Bar as Announcement Bar
    Admin->>Service: Submit AnnouncementFormData
    Service->>Service: Map Form Data To Create Or Update Data
    Service->>Store: Persist Announcement Payload
    Store-->>Service: Return Announcement
    Service-->>Admin: Return Mutation Result
    Host->>Service: Request Active Announcement
    Service-->>Host: Return AnnouncementResponse
    Host->>Bar: Provide Initial Announcement And Surface
    Bar->>Bar: Apply Active, Surface, And Path Rules
    Bar-->>Host: Report Expanded State
```

The type contracts establish three important boundaries in this flow:

1. **Form boundary:** JSON strings and required UI fields are represented by `AnnouncementFormData`.
2. **Service boundary:** create and update requests use partial or creation-specific payloads.
3. **Rendering boundary:** the bar consumes a hydrated `Announcement`, an optional SSR seed, and host-specific presentation props.

## Integration Guidance

When adding or changing an announcement field:

1. Decide whether it belongs to persisted data, a request payload, form-only state, or presentation props.
2. Update `Announcement` and the relevant create or update type together when the field crosses the API boundary.
3. Preserve the distinction between surfaces and platform associations.
4. Keep nullable semantics for fields where empty or absent values have documented meaning, especially `surfaces`, `excluded_paths`, `short_title`, and CTA colors.
5. Update form serialization when a field is represented as JSON text in `AnnouncementFormData`.
6. Keep icon names compatible with `AVAILABLE_SVG_ICONS` or provide a resolver-supported custom name.
7. Treat `AnnouncementResponse.announcement === null` as a valid no-content result, not as a transport failure.

## Export Inventory

The module exports the following primary contracts and values:

- **Models:** `Announcement`, `AnnouncementAsset`, and `AnnouncementSurface`.
- **Requests:** `CreateAnnouncementData`, `UpdateAnnouncementData`, `GetAnnouncementsOptions`, and `IconUploadData`.
- **Responses and errors:** `AnnouncementListResponse`, `AnnouncementResponse`, `IconUploadResponse`, and `AnnouncementError`.
- **Forms and components:** `AnnouncementFormData`, `AnnouncementBarProps`, `AnnouncementFormProps`, and `AnnouncementListProps`.
- **Filtering and validation:** `AnnouncementFilters`, `AnnouncementSortOptions`, and `AnnouncementValidation`.
- **Icons:** `AvailableSvgIcon`, `SvgIcon`, and `AVAILABLE_SVG_ICONS`.
- **Defaults:** `ANNOUNCEMENT_SURFACES`, `ANNOUNCEMENT_DEFAULT_ICON`, and `ANNOUNCEMENT_CTA_DEFAULTS`.

## Summary

Types Announcement is the shared schema layer for announcement creation, administration, retrieval, and presentation. Its central design choices are a hydrated announcement model, explicit surface targeting, multi-platform associations, separate form and API representations, nullable active-announcement responses, and centralized icon and CTA defaults. Keeping those distinctions intact lets frontend hosts, administrative features, and service adapters evolve without silently changing the announcement wire contract.
