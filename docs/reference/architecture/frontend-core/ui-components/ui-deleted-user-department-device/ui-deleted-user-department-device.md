# Ui Deleted User Department Device

The Ui Deleted User Department Device module provides focused interface primitives for three recurring entity states in OpenFrame: a deleted-user identity placeholder, a department badge, and compact or full device cards. It is part of the `openframe-frontend-core` package and is designed for reuse in tables, detail views, lifecycle displays, and entity summaries.

The module is intentionally presentation-oriented. It does not fetch data, mutate entities, or own navigation. Consumers provide user, department, and device values through typed props, while the components apply OpenFrame Design System tokens, accessibility semantics, loading behavior, and interaction hooks.

## Module Scope

The module contains four source files and seven exported component contracts:

| Area | Source File | Exported Contracts | Primary Responsibility |
| --- | --- | --- | --- |
| Deleted-user identity | `src/components/ui/deleted-user-avatar.tsx` | `DeletedUserAvatarProps` and `DeletedUserAvatar` | Replaces an avatar with a red user-deletion placeholder. |
| Department identity | `src/components/ui/department-badge.tsx` | `DepartmentBadgeProps` and `DepartmentBadge` | Renders a department name using its stored palette color. |
| Compact device presentation | `src/components/ui/device-card-compact.tsx` | `DeviceCardCompactProps` and `DeviceCardCompact` | Displays device and organization text in a compact stacked cell layout. |
| Full device presentation | `src/components/ui/device-card.tsx` | `Device`, `ActionButton`, `DeviceCardStatusLine`, `DeviceCardProps`, and `DeviceCard` | Displays device identity, operating system, connectivity, status, actions, tags, and loading state. |

## Architecture Overview

The module follows a prop-driven component architecture. Entity data enters through public TypeScript contracts, presentation decisions are made locally, and shared frontend primitives provide styling, icons, status display, skeletons, tags, and formatting.

```mermaid
flowchart TD
    Consumer["Feature or page consumer"] --> Identity["Identity primitives"]
    Consumer --> DeviceViews["Device presentation primitives"]

    subgraph identity["Identity Components"]
        DeletedUser["Deleted user avatar"]
        Department["Department badge"]
    end

    subgraph devices["Device Components"]
        Compact["Compact device card"]
        Full["Full device card"]
    end

    Identity --> DeletedUser
    Identity --> Department
    DeviceViews --> Compact
    DeviceViews --> Full

    Department --> Palette["Palette badge"]
    Full --> Status["Device status display"]
    Full --> Connectivity["Connectivity icon"]
    Full --> SharedUI["Tags, icons, skeletons, loading scope"]
```

## Component Relationships

The components are independent at the API level, but they share a consistent presentation strategy:

- `DeletedUserAvatar` owns the special visual treatment for deleted accounts rather than extending a normal avatar fallback.
- `DepartmentBadge` delegates rendering to `PaletteBadge`, keeping department color selection in department data rather than in a hard-coded component map.
- `DeviceCardCompact` is a deliberately reduced representation for dense table cells.
- `DeviceCard` is the rich device representation. It composes device icons, operating-system icons, connectivity state, status tags, tag hints, skeletons, and action affordances.
- Both device components tolerate incomplete values. The compact variant suppresses itself when neither display value is usable, while the full variant renders the fields available on the `Device` object.

## Deleted User Avatar

`DeletedUserAvatar` is the identity placeholder for accounts with a deleted state, including `DELETED` and `SELF_DELETED` accounts. It prevents deleted users from being represented by initials, which could incorrectly preserve or expose identity information in the UI.

### Props

| Prop | Type | Default | Behavior |
| --- | --- | --- | --- |
| `size` | `'sm' \| 'md' \| 'lg'` | `'md'` | Selects coordinated avatar and icon dimensions: 32/16, 40/20, or 48/24 pixels. |
| `className` | `string` | None | Adds consumer styling through the shared class-merging utility. |
| `accessibleLabel` | `string` | `Deleted user` | Supplies the accessible name. Consumers can preserve contextual identity with a value such as `Deleted user: Jane Doe`. |

The root element uses an image role and an accessible label. Its circular error-tinted background and user-dismissal icon communicate the deleted state without relying on text initials.

## Department Badge

`DepartmentBadge` is the shared department presentation component. It accepts a department reference containing a name and optional palette key, then forwards those values to `PaletteBadge`.

### Props

| Prop | Type | Default | Behavior |
| --- | --- | --- | --- |
| `department` | Department name and optional color, or `null`/`undefined` | None | Uses the department name and stored color when present. |
| `emptyLabel` | `string` | `No department` | Text shown when no department is available. |
| `className` | `string` | None | Adds consumer styling. |
| `variant` | `PaletteBadgeProps['variant']` | Palette badge default | Selects the underlying badge variant. |

The component does not enumerate department names or colors in code. The department's stored color is treated as a palette key, and the fallback label makes missing department data explicit.

## Compact Device Card

`DeviceCardCompact` is intended for table cells and other constrained layouts. It renders a device name above an organization name in a vertically stacked block with a minimum height of 60 pixels.

### Input Handling

The component treats the following values as absent for each field:

- `null`
- `undefined`
- `-`
- The literal string `null`
- An empty or otherwise falsy value

If both `deviceName` and `organization` are absent, the component renders no visible content. If one value is present, only that line is rendered. Both lines truncate visually and expose the complete value through a title attribute.

### Props

`DeviceCardCompactProps` extends the standard React HTML attributes for a `div`, so callers can provide event handlers, data attributes, and additional HTML properties. Its domain-specific props are:

| Prop | Type | Behavior |
| --- | --- | --- |
| `deviceName` | `string \| null` | Primary line, rendered with primary text styling. |
| `organization` | `string \| null` | Secondary line, rendered with secondary text styling. |
| `className` | `string` | Merged with the component's layout classes. |

## Full Device Card

`DeviceCard` is the module's lifecycle-aware device presentation. It supports a device identity header, optional status representations, local-time last-seen formatting, tags, loading placeholders, and configurable actions.

### Device Model

The `Device` interface describes the data accepted by the card:

| Field | Type | Purpose |
| --- | --- | --- |
| `id` | `string` | Optional device identifier. |
| `machineId` | `string` | Optional machine identifier. |
| `name` | `string` | Required display name. |
| `type` | `desktop \| laptop \| mobile \| tablet \| server` | Optional device category. |
| `operatingSystem` | `OSPlatformId` or legacy platform values | Selects the operating-system icon. `macos` is normalized to `darwin` for icon lookup. |
| `organization` | `string` | Optional secondary identity line. |
| `status` | `active \| inactive \| offline \| warning \| error` | Optional status value available to consumers. |
| `lastSeen` | `string \| Date` | Optional timestamp formatted in the viewer's local date and time. |
| `tags` | `string[]` | Optional tag labels. |
| `ipAddress`, `macAddress`, `version`, `location` | `string` | Optional additional device metadata retained by the model. |

The card itself displays the name, organization, operating-system icon, last-seen value, and tags. Additional model fields remain available to consumers and action handlers but are not directly rendered by the supplied card layout.

### Actions

`ActionButton` describes a custom action with a label, optional click handler, visual variant, and visibility flag. `DeviceCardProps.actions` supports three action groups:

- `moreButton`: the default overflow action, with optional visibility and click handler.
- `detailsButton`: an optional caller-supplied React node.
- `customActions`: an ordered list of labeled actions.

Action click handlers stop propagation, so clicking an action does not trigger the card-level `onDeviceClick` callback.

### Status Presentation

The card supports two status-row forms:

1. **Legacy status form**: renders an optional `Tag` followed by `Last Seen:` and the formatted timestamp.
2. **Lifecycle status-line form**: renders caller-provided text or a status tag with an optional hint, followed by an optional adornment.

`DeviceCardStatusLine` contains:

| Field | Behavior |
| --- | --- |
| `text` | Replaces the status tag when meaningful text is supplied. |
| `tagHint` | Wraps the status tag in `DeviceTagHint` for hover, focus, or tap guidance. |
| `adornment` | Renders after the text or tag, such as an outdated-agent marker. |

The lifecycle status row keeps a fixed-height layout. If it has no text, tag, or adornment, it renders nothing.

### Connectivity and Operating System

When `connectivity` is provided, the display mode is lifecycle, and the card is not loading, the device icon becomes a connectivity-aware icon. It receives the device's last-seen timestamp, converting a `Date` to ISO text first. Otherwise, the card displays a monitor icon.

The operating-system icon is rendered when `device.operatingSystem` exists. The legacy `macos` value is translated to `darwin` before being passed to `OSTypeIcon`; other supported values are forwarded as supplied.

### Loading Behavior

Loading is true when either the explicit `loading` prop is true or the surrounding `useLoadingScope` reports loading. The card preserves its normal structure while replacing read values with skeletons:

- The operating-system icon and device name become an icon skeleton and text skeleton.
- The organization becomes a text skeleton.
- The status tag and last-seen value remain in their usual row.
- A representative tag skeleton appears when tags are enabled.
- The card becomes inert and receives `aria-hidden` while loading.
- Device clicks and the lifecycle status-line form are disabled until the card is read.

This approach prevents layout shifts and keeps action placement stable during data loading.

### Tags

Tags are displayed by default. Set `showTags` to `false` when the card is used for a device reference that should not expose tags, such as a log or ticket context. Loaded cards render a tag row only when at least one tag exists. Loading cards render a representative tag skeleton when tag display is enabled.

### Last-Seen Formatting

The card uses the shared date and time formatters. A supplied string or `Date` is displayed as a combined local date and time, rather than UTC. Invalid or unavailable formatted dates are omitted. The visible label is `Last Seen:` in the legacy status form.

## Interaction Flow

```mermaid
sequenceDiagram
    participant Consumer as "Page or feature"
    participant Card as "Device card"
    participant Scope as "Loading scope"
    participant Display as "Device status display"
    participant UI as "Shared UI primitives"

    Consumer->>Card: Provide device and presentation props
    Card->>Scope: Read loading state
    Card->>Display: Read lifecycle display mode
    Card->>UI: Render icons, tags, skeletons, and hints
    Card-->>Consumer: Render device presentation
    Consumer->>Card: Click card or action
    Card-->>Consumer: Invoke selected callback
```

## Accessibility And Resilience

- Deleted-user avatars always expose an accessible name and allow consumers to provide contextual identity.
- Device names, organizations, and compact-card values are truncated visually without removing their full title text.
- Loading cards are inert and hidden from assistive technology while their placeholders are shown.
- Missing department data receives an explicit fallback label.
- Missing compact device data produces no empty layout block.
- Action clicks are isolated from the card click target to avoid accidental navigation or selection.

## Dependencies And Design-System Integration

The module relies on neighboring `openframe-frontend-core` primitives rather than defining parallel versions of common UI behavior:

- `cn` merges conditional classes.
- `PaletteBadge` supplies department badge rendering.
- `formatDate` and `formatTime` format last-seen values.
- `OSPlatformId` and `OSTypeIcon` identify operating systems.
- `DeviceConnectivityIcon` and `useDeviceStatusDisplay` provide lifecycle connectivity presentation.
- `DeviceTagHint` provides status-tag guidance.
- `Tag` renders statuses and device tags.
- `MediaSkeleton`, `TextLineSkeleton`, and `useLoadingScope` provide stable loading states.
- Generated icons provide user-deletion, monitor, overflow, and device imagery.

The source implementation is in the `openframe-frontend-core` package at [deleted-user-avatar.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/deleted-user-avatar.tsx), [department-badge.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/department-badge.tsx), [device-card-compact.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/device-card-compact.tsx), and [device-card.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/device-card.tsx).

## Usage Guidance

Choose the smallest component that matches the context:

- Use `DeletedUserAvatar` whenever an account is deleted and a standard initials avatar would be misleading.
- Use `DepartmentBadge` for a consistent department name and palette treatment, including empty department states.
- Use `DeviceCardCompact` in dense rows where only device and organization identity are needed.
- Use `DeviceCard` for interactive device summaries, lifecycle state, status tags, connectivity, actions, or loading placeholders.

Keep data retrieval, authorization, navigation, and domain mutations in the consuming feature. This module should receive already-resolved presentation data and expose user interactions through callbacks.