# Paths Display

The Paths Display module provides a reusable client-side React component for presenting file and folder paths in a consistent OpenFrame interface. It combines optional contextual text, platform-specific leading icons, monospace-style path presentation, copy actions, and loading-state skeletons in one small feature module.

The module is part of the `frontend-core` library and is implemented in `src/components/features/paths-display.tsx`. It exports the display component, its props type, loading-layout constants, predefined OpenFrame path sets, and platform path helpers.

## Purpose and Scope

Paths Display is intended for instructions and configuration views where users need to inspect or copy one or more local paths. Typical examples include:

- Antivirus exclusion instructions.
- Client installation and troubleshooting guidance.
- Platform-specific filesystem locations.
- Rows containing an operating-system icon beside a command or path-related instruction.

The component is deliberately presentational. It does not read the filesystem, access the clipboard, detect the current operating system, or execute commands. A parent feature supplies the paths and owns the copy implementation through `onCopyPath`.

## Module Responsibilities

| Responsibility | Behavior |
| --- | --- |
| Path rendering | Displays each supplied path in a bordered, vertically stacked frame. |
| Context | Optionally renders a title and description above the frame. |
| Copy interaction | Renders a copy button per row only when copy buttons are enabled and a callback is supplied. |
| Loading presentation | Replaces an empty path list with a skeleton when the component is inside a loading scope. |
| Empty-state handling | Returns no content for an empty list outside a loading scope. |
| Platform data | Provides predefined Windows, macOS, and Linux OpenFrame path sets. |
| Command compatibility | Retains deprecated doctor-command constants and accessors for existing consumers, while clearly marking them as non-working placeholders. |

## Architecture Overview

Paths Display has a small dependency surface. The public component coordinates layout and state selection, while shared UI primitives provide styling, loading orchestration, skeleton rows, and the copy glyph.

```mermaid
flowchart TD
    ParentFeature["Parent Feature"] -->|"paths and options"| PathsDisplay["Paths Display"]
    ParentFeature -->|"copy implementation"| CopyCallback["onCopyPath Callback"]
    PathsDisplay -->|"empty paths in loading scope"| LoadingScope["Loading Scope"]
    LoadingScope --> PathsSkeleton["Paths Display Skeleton"]
    PathsDisplay -->|"non-empty paths"| PathFrame["Path List Frame"]
    PathsDisplay -->|"copy action"| CopyButton["Copy Button"]
    CopyButton --> CopyCallback
    PathsDisplay --> Styling["cn and Button Primitives"]
    PathsSkeleton --> SkeletonPrimitives["LoadingItems and TextLineSkeleton"]
```

## Component Structure

### `PathsDisplay`

`PathsDisplay` is the public React component. It accepts a readonly or mutable array of strings and renders one row for each path. Each row has a stable key based on the path value and uses the shared layout classes defined in the module.

The component supports the following presentation options:

- `title`: optional heading-like text above the path frame.
- `description`: optional supporting text below the title.
- `className`: additional classes for the outer container.
- `leadingIcon`: one React node rendered before the path text in every row.
- `showCopyButtons`: controls whether copy controls are eligible to render and defaults to `true`.
- `copyIconSize`: class string passed to the copy icon and defaults to `w-6 h-6`.

Copy controls require both `showCopyButtons` and `onCopyPath`. This prevents a visually active-looking control from appearing when the consumer has not provided a copy implementation.

### `PathsDisplaySkeleton`

`PathsDisplaySkeleton` is an internal component used while paths are being read. It intentionally mirrors the real component's title, description, frame, rows, leading icon, and copy glyph so the loading layout does not shift when data arrives.

The skeleton is marked `aria-hidden`, because it is a visual loading placeholder rather than a second representation of the content. Its default row count is exposed through `PATHS_DISPLAY_SKELETON_ROWS` and is currently two rows.

### Shared Layout Constants

The module centralizes the visual structure in constants:

- `PATHS_CLASS` defines the vertical stack and spacing.
- `PATHS_TITLE_CLASS` and `PATHS_DESCRIPTION_CLASS` apply OpenFrame design-system text styles.
- `PATHS_FRAME_CLASS` creates the rounded, bordered path container.
- `PATHS_ROW_CLASS` defines row alignment, padding, separators, and the final-row exception.
- `PATHS_COPY_BUTTON_LAYOUT` prevents copy controls from shrinking.
- `PATH_SKELETON_WIDTHS` cycles through several widths to make placeholder rows look natural.

Keeping the same constants in the real and skeleton render paths is an important layout guarantee.

## Rendering Flow

The main branch is determined by the combination of the input list and the nearest loading scope.

```mermaid
flowchart TD
    Start["Render Paths Display"] --> HasPaths{{"Paths contain entries?"}}
    HasPaths -->|"Yes"| RenderContent["Render title, description, and path rows"]
    HasPaths -->|"No"| InLoadingScope{{"Inside loading scope?"}}
    InLoadingScope -->|"Yes"| RenderSkeleton["Render matching skeleton rows"]
    InLoadingScope -->|"No"| RenderNothing["Return null"]
    RenderContent --> CopyConfigured{{"Copy enabled and callback supplied?"}}
    CopyConfigured -->|"Yes"| AddCopyButton["Add copy button to each row"]
    CopyConfigured -->|"No"| Finish["Complete row rendering"]
    AddCopyButton --> Finish
    RenderSkeleton --> Finish
    RenderNothing --> Finish
```

### Empty and Loading States

An empty array has two distinct meanings:

1. **Inside a loading scope:** the paths are assumed to be pending, so the component renders `PathsDisplaySkeleton`.
2. **Outside a loading scope:** there is no content to display, so the component returns `null`.

This distinction allows a page to avoid flashing an empty panel while asynchronous path data is being loaded, while still allowing a deliberately empty result to disappear cleanly.

The loading-scope decision comes from `useLoadingScope`. The component does not maintain its own asynchronous state and does not infer loading from timing or from the presence of a callback.

## Row Interaction and Accessibility

Each populated path is rendered as a row containing:

1. An optional leading icon.
2. A flexible path text span with truncation.
3. An optional copy button that remains at a fixed size.

The copy button uses `type="button"`, avoiding accidental form submission when Paths Display is placed inside a form. Its accessible name is generated as `Copy {path}`, so users of assistive technology can distinguish buttons for different rows.

The component invokes `onCopyPath(path)` only after the user activates the corresponding button. It does not display a success message, failure state, or clipboard permission error; those concerns belong to the callback owner.

## Data and Control Flow

```mermaid
sequenceDiagram
    participant Parent as Parent Feature
    participant Display as Paths Display
    participant Scope as Loading Scope
    participant User as User
    participant Callback as Copy Callback

    Parent->>Display: Provide paths and display options
    Display->>Scope: Read loading scope
    alt Paths are available
        Display-->>Parent: Render path rows
        User->>Display: Activate copy button
        Display->>Callback: Call onCopyPath with selected path
        Callback-->>Parent: Handle clipboard result
    else Paths are empty while loading
        Display-->>Parent: Render title, frame, and skeleton rows
    else Paths are empty and not loading
        Display-->>Parent: Render nothing
    end
```

## Public API

### `PathsDisplayProps`

`PathsDisplayProps` defines the component contract.

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `paths` | `readonly string[] \| string[]` | Required | File or folder paths to display. |
| `onCopyPath` | `(path: string) => void` | Not set | Called when a user activates a row's copy button. |
| `title` | `string` | Not set | Optional text above the list. |
| `description` | `string` | Not set | Optional supporting text below the title. |
| `className` | `string` | Not set | Additional classes for the outer container. |
| `showCopyButtons` | `boolean` | `true` | Enables copy controls when a callback is also present. |
| `copyIconSize` | `string` | `w-6 h-6` | Classes controlling the copy icon size. |
| `leadingIcon` | `React.ReactNode` | Not set | Icon or other node shown at the start of every row. |

The `paths` prop is required even though the implementation defensively checks for a falsy or empty value. In normal TypeScript usage, callers should pass an array, including an empty array while data is pending.

### `OPENFRAME_PATHS`

`OPENFRAME_PATHS` is a readonly predefined path map with three platform keys:

- `windows`: OpenFrame and Orbit installation directories under `C:\Program Files` and `C:\ProgramData`.
- `darwin`: a launch daemon plist and the OpenFrame MeshCentral agent directory under `/Library`.
- `linux`: the OpenFrame directory under `/opt`.

These values are informational UI data. They do not verify that the paths exist on the current machine.

### `OpenFramePathsPlatform`

`OpenFramePathsPlatform` is the key type derived from `OPENFRAME_PATHS`. Its valid values are `windows`, `darwin`, and `linux`.

### `getOpenFramePaths`

`getOpenFramePaths(platform)` returns a new mutable string array containing the predefined paths for the requested platform. The spread operation prevents a caller from mutating the readonly arrays held in `OPENFRAME_PATHS`.

## Deprecated Doctor Commands

The module also exports `OPENFRAME_DOCTOR_COMMANDS` and `getOpenFrameDoctorCommand`. Both are retained for compatibility but are deprecated.

The implementation documentation explicitly states that these commands never worked because they download from `github.com/openframe-client`, a GitHub location that does not exist. Consumers should not use these exports to construct current installation or diagnostic flows. Instead, the application should build a doctor command from the tenant's client download step.

Until all consumers are migrated, callers that still use the accessor receive the platform-specific placeholder string without validation or transformation. The accessor accepts the same `OpenFramePathsPlatform` values as `getOpenFramePaths`.

## Styling and Layout Behavior

The component uses the shared `cn` helper to combine its fixed layout classes with the optional `className`. The path frame has a border, rounded corners, hidden overflow, and the OpenFrame background token. Rows are separated by borders except for the final row.

Path text is placed in a `min-w-0 flex-1` region and uses truncation. This allows long paths to remain on one line without pushing the leading icon or copy button outside the frame. The copy control is marked as shrinking-resistant so it remains usable when the available width is small.

The skeleton follows the same frame and row dimensions. Its path bars rotate through four width classes: three-fifths, two-fifths, one-half, and one-third. When more than four rows are requested, the widths repeat cyclically.

## Integration Guidance

A parent feature should:

1. Determine the platform or source of the paths.
2. Pass an array to `paths`.
3. Provide `onCopyPath` if copy behavior is desired.
4. Use the callback to connect to the application's clipboard utility and user feedback system.
5. Keep the list empty while asynchronous path data is loading so the loading scope can select the skeleton.
6. Provide a meaningful `title` and `description` when the paths need operational context.
7. Use `leadingIcon` only when the same visual marker applies to every row.

The component should not be used as a clipboard service, filesystem probe, platform detector, or command runner. Those responsibilities belong to the integrating feature.

## Example Usage

```tsx
import { PathsDisplay } from '@flamingo/ui-kit/components/features';

const windowsPaths = [
  'C:\\Program Files\\OpenFrame',
  'C:\\ProgramData\\OpenFrame',
];

export function AntivirusExclusions() {
  return (
    <PathsDisplay
      paths={windowsPaths}
      title="Antivirus Exclusions"
      description="Add these folders to your antivirus exclusions list."
      onCopyPath={path => copy(path)}
    />
  );
}
```

In this example, the `copy` function is intentionally supplied by the consuming application. Paths Display only reports which path was selected.

## Operational Considerations

### Duplicate Paths

Rows use the path string as their React key. Callers should provide unique path values where possible. Duplicate strings may lead to duplicate-key warnings and make row identity ambiguous.

### Long Paths

Long values are visually truncated rather than wrapped. The complete string remains available to the copy callback because the callback receives the original path value.

### Missing Copy Callback

Setting `showCopyButtons` to `true` does not create buttons by itself. Buttons render only when `onCopyPath` is also present. This makes the component safe to use in read-only contexts.

### Empty Predefined Sets

The predefined platform sets currently contain paths for all supported keys. If a future platform set is empty, the result still follows the regular loading-scope behavior described above.

### Client Rendering

The source begins with the `use client` directive because the component uses React client-side behavior and the loading-scope hook. It should therefore be consumed in a client-compatible rendering boundary.

## Maintenance Notes

- Keep the real rows and skeleton rows aligned by reusing the shared layout constants.
- Update `PATHS_DISPLAY_SKELETON_ROWS` if the expected loading density changes.
- Preserve the `onCopyPath` boundary so clipboard behavior remains owned by consumers.
- Treat the doctor-command exports as migration debt and remove them only after repository-wide consumers no longer import them.
- When adding a platform, update `OPENFRAME_PATHS`, the derived platform type behavior, and any platform-specific documentation or callers together.

## Summary

Paths Display is a focused presentation module for path-oriented instructions. It provides consistent OpenFrame styling, optional copy actions, platform-aware predefined data, and a loading skeleton that preserves layout while paths are being read. Its design keeps external concerns—clipboard operations, platform detection, filesystem checks, and command construction—outside the component so consuming features can supply the behavior appropriate to their context.
