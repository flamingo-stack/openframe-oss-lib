# Os Type Badge

The Os Type Badge module provides a small, reusable React presentation layer for operating-system values. It converts inconsistent OS strings into a normalized icon and human-readable label, supports icon-only and label-only variants, and preserves layout while an OS value is loading.

The module is part of the `@flamingo-stack/openframe-frontend-core` package and is implemented in [`os-type-badge.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/os-type-badge.tsx).

## Purpose

Os Type Badge is intended for device, software, policy, and user-facing views where operating-system data can arrive in different cases, aliases, or versioned forms. It centralizes the following behavior:

- Normalize OS values before selecting a visual representation.
- Render the canonical OS label returned by the shared OS utility layer.
- Render the matching OS icon when one is available.
- Provide loading placeholders when a surrounding loading scope is active.
- Render a complete badge, only an icon, or only a label.
- Allow consumers to add classes, change icon sizing and color, and append a right-side React node.

## Module Structure

```mermaid
flowchart TD
    Input["Raw OS string"] --> Badge["OSTypeBadge"]
    Badge --> Loading["useLoadingScope"]
    Badge --> Normalize["normalizeOSType"]
    Normalize --> Label["getOSLabel"]
    Normalize --> Icon["getOSIcon"]
    Loading --> Skeleton["Loading skeletons"]
    Label --> Output["Icon and label output"]
    Icon --> Output
    Skeleton --> Output
```

The component itself does not define the OS registry or icon mappings. Those concerns belong to the shared `os-utils` module. The badge acts as an adapter between that utility layer and the UI's loading and styling primitives.

## Public API

### `OSTypeBadgeProps`

| Property | Type | Default | Description |
| --- | --- | --- |
| `osType` | `string \| undefined` | `undefined` | OS value to normalize and display. Matching is case-insensitive and supports aliases handled by the OS utility layer. |
| `className` | `string` | `''` | Additional classes merged with the component's base classes. |
| `iconOnly` | `boolean` | `false` | Render only the OS icon when an icon is available. |
| `iconSize` | `string` | `'w-4 h-4'` | Classes controlling the icon dimensions. |
| `labelOnly` | `boolean` | `false` | Render only the OS label. |
| `iconColor` | `string` | `'var(--color-text-secondary)'` | Color passed to the icon in the full badge variant. |
| `rightIcon` | `React.ReactNode` | `null` | Optional content rendered after the OS label in the full badge variant. |

`iconOnly` and `labelOnly` represent alternate rendering modes. If both are set, the loading branch prioritizes `iconOnly`, while the loaded branch prioritizes the icon-only rendering when an icon exists.

## Exported Components

### `OSTypeBadge`

`OSTypeBadge` is the primary component. It renders a horizontally aligned icon and label by default, with a small gap and the standard primary text styling.

```tsx
import { OSTypeBadge } from '@flamingo-stack/openframe-frontend-core';

<OSTypeBadge osType="windows" />
<OSTypeBadge osType="Darwin" />
<OSTypeBadge osType="Ubuntu" iconOnly />
```

In the default mode, the component:

1. Checks whether the current loading scope is active and whether `osType` is absent.
2. Returns a loading placeholder when the OS value is still being resolved.
3. Returns `null` for an absent OS value after loading, unless `labelOnly` is enabled.
4. Normalizes the value and stops rendering an icon-bearing badge when the value cannot be recognized.
5. Resolves the display label and icon.
6. Renders the icon, label, and optional `rightIcon`.

### `OSTypeIcon`

`OSTypeIcon` is a convenience wrapper around `OSTypeBadge`. It fixes `iconOnly` to `true` and exposes a `size` property that maps to the badge's `iconSize` property.

```tsx
import { OSTypeIcon } from '@flamingo-stack/openframe-frontend-core';

<OSTypeIcon osType="windows" />
<OSTypeIcon osType="Darwin" size="w-5 h-5" />
```

It is appropriate when the surrounding UI already supplies the operating-system context or when a compact table cell is required.

### `OSTypeLabel`

`OSTypeLabel` is another convenience wrapper. It fixes `labelOnly` to `true`, so the component returns the canonical label without an icon.

```tsx
import { OSTypeLabel } from '@flamingo-stack/openframe-frontend-core';

<OSTypeLabel osType="windows" />
<OSTypeLabel osType="Darwin" />
```

## Rendering Behavior

### Loaded Values

For a recognized OS value, the default output is a `div` with the following presentation characteristics:

- `flex items-center` layout
- `gap-1` between icon, label, and any right-side content
- `text-ods-text-primary` text color
- `text-h4` typography

The icon receives `iconSize` and `iconColor`. The label is returned by `getOSLabel`, so the component does not duplicate capitalization or alias rules.

### Icon-Only Mode

When `iconOnly` is enabled and `getOSIcon` returns an icon component, the badge returns that icon directly. The icon receives:

- The configured `iconSize` classes.
- `text-ods-text-secondary`.
- The consumer's `className`.

The implementation deliberately renders the dynamically selected component from the shared icon registry. This lets the displayed icon change when the OS value changes without maintaining a second local mapping.

### Label-Only Mode

When `labelOnly` is enabled, the badge returns a `span` containing the value from `getOSLabel`. It uses `text-ods-text-primary` for recognized and unrecognized non-empty values.

An absent value is displayed as `Unknown` in this mode, including after loading has completed.

### Unknown Values

Unknown-value behavior depends on the rendering mode:

- **Default mode:** An unrecognized non-empty value causes the badge to return `null`, because the normalization result is absent and the component is not label-only.
- **Label-only mode:** The original input is returned by `getOSLabel` when it is non-empty, allowing the UI to preserve an unfamiliar value.
- **Icon-only mode:** No icon is available for an unrecognized value, so the component does not produce an icon.
- **No value after loading:** The default and icon-only forms return `null`; label-only returns `Unknown`.

This distinction prevents an unsupported value from showing a misleading icon while still allowing diagnostic or text-oriented views to expose the original value.

## Loading Behavior

Os Type Badge uses `useLoadingScope` to detect whether it is rendered inside an active loading region. When loading is active and `osType` is missing, it returns layout-preserving skeletons instead of an empty result.

```mermaid
flowchart TD
    Start["Render Os Type Badge"] --> HasLoading["Loading scope active and OS missing?"]
    HasLoading -->|"Yes"| Mode["Select requested mode"]
    HasLoading -->|"No"| HasValue["OS value present?"]
    Mode -->|"Icon only"| IconSkeleton["UnifiedSkeleton with icon size"]
    Mode -->|"Label only"| LabelSkeleton["TextLineSkeleton with label width"]
    Mode -->|"Full badge"| FullSkeleton["Icon skeleton and text skeleton"]
    HasValue -->|"No"| Empty["Unknown for label only, otherwise null"]
    HasValue -->|"Yes"| Resolve["Normalize and resolve label and icon"]
    Resolve --> Render["Render selected output"]
```

The loading placeholders are:

- **Icon-only:** `UnifiedSkeleton` using the configured icon size.
- **Label-only:** `TextLineSkeleton` rendered as a `span` with a `w-16` placeholder.
- **Full badge:** A flex row containing an icon skeleton and a `w-16` text-line skeleton.

Both skeleton components are marked as decorative by their implementations, allowing the surrounding loading region to provide the accessible loading announcement.

## Normalization And Resolution

The component delegates OS interpretation to the shared utility functions:

- `normalizeOSType(osType)` trims and lowercases values, checks aliases using exact and word-boundary matching, and then falls back to partial matching for version-bearing values such as a macOS version.
- `getOSLabel(osType)` returns `Unknown` for an absent value, the canonical label for a recognized value, or the original value for an unrecognized non-empty value.
- `getOSIcon(osType)` returns the icon registered for the normalized OS or `undefined` when no mapping exists.

```mermaid
sequenceDiagram
    participant Consumer
    participant Badge as OSTypeBadge
    participant Utils as OS utilities
    participant View as Rendered view
    Consumer->>Badge: Pass osType and display options
    Badge->>Utils: normalizeOSType(osType)
    Utils-->>Badge: Canonical OS id or undefined
    Badge->>Utils: getOSLabel(osType)
    Utils-->>Badge: Display label
    Badge->>Utils: getOSIcon(osType)
    Utils-->>Badge: Icon component or undefined
    Badge->>View: Render icon, label, skeleton, or empty output
```

Keeping these rules in the utility layer means every consumer can use the same aliases, labels, and icon registry.

## Styling And Composition

The `cn` helper combines conditional class names using `clsx` and Tailwind-aware merging. This gives consumers a predictable way to override or extend styling through `className` while retaining the component's structural classes.

Important styling details include:

- Full badges use primary text styling and `text-h4`.
- Loaded icon-only output uses secondary icon text styling.
- The default icon color is the CSS variable `var(--color-text-secondary)`.
- `rightIcon` is rendered as supplied and is not modified by the badge.
- `iconSize` is a class string, so consumers can provide another project-supported size utility.

## Component Relationships

Os Type Badge is used directly in device-oriented UI and is also composed by the related OS badge group. The library's device selector and device table column definitions reference the badge, while the frontend application uses it in policy, query, and user-device tables. `OSTypeIcon` is used in compact device, software, and privilege-related views.

```mermaid
flowchart LR
    Utilities["OS utility registry"] --> Badge["OSTypeBadge"]
    Badge --> IconVariant["OSTypeIcon"]
    Badge --> LabelVariant["OSTypeLabel"]
    Badge --> Group["OSTypeBadgeGroup"]
    Badge --> DeviceSelector["Device selector"]
    Badge --> DeviceTables["Device tables"]
    IconVariant --> DeviceViews["Device and software views"]
    LabelVariant --> TextViews["Text-only views"]
```

The current module has a focused responsibility: it does not fetch OS data, persist state, or decide device policy. Consumers supply the OS string and choose the desired visual mode.

## Integration Guidance

Use the full badge when users need both recognition and text context:

```tsx
<OSTypeBadge
  osType={device.osType}
  className="shrink-0"
  iconSize="w-5 h-5"
  rightIcon={device.isManaged ? <ManagedIcon /> : null}
/>
```

Use the icon wrapper in dense cells or when a tooltip supplies the text context:

```tsx
<OSTypeIcon osType={device.osType} size="w-5 h-5" />
```

Use the label wrapper when sorting, exporting, or presenting a text-first summary:

```tsx
<OSTypeLabel osType={device.osType} className="truncate" />
```

When data is fetched asynchronously, render the component inside the application's loading scope and omit `osType` until the value is ready. This allows the component's skeleton branch to preserve the approximate space occupied by the final content.

## Accessibility And UI Semantics

The component uses semantic `span` and `div` elements rather than interactive controls. It does not add an accessible name, tooltip, or click behavior by itself. If the icon carries meaning without a visible label, the consuming view should provide the surrounding accessible context.

Loading placeholders inherit the accessibility behavior of `UnifiedSkeleton` and `TextLineSkeleton`. They are decorative unless a caller explicitly supplies an accessibility label to the skeleton primitives, and the loading region is expected to announce the loading state.

## Testing And Maintenance Notes

The module is covered by the `OSTypeBadge` story at `openframe-frontend-core/src/stories/OSTypeBadge.stories.tsx`. When changing the component, verify at least these cases in the story or equivalent tests:

- Recognized values with different casing, such as `windows` and `Darwin`.
- Alias and version-string normalization.
- Full, icon-only, and label-only modes.
- Missing values during and after loading.
- Unknown non-empty values.
- Custom icon size, icon color, class names, and right-side content.
- Layout behavior when the dynamically selected icon changes.

The primary source file is available at [`openframe-frontend-core/src/components/features/os-type-badge.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/os-type-badge.tsx). The shared normalization and icon behavior should be changed in the OS utility layer rather than duplicated inside this component.
