# Command Box

The Command Box module provides a reusable frontend component for presenting shell commands or other command-like text in a consistent OpenFrame interface. It combines monospace command rendering, optional titles, copy affordances, responsive action buttons, line limiting, fixed-height previews, and loading states that preserve the shape of the eventual content.

The module is part of the `@flamingo-stack/openframe-frontend-core` artifact and is implemented in [`command-box.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/command-box.tsx).

## Responsibilities

The Command Box is responsible for:

- Rendering a command in the OpenFrame code-text style.
- Providing optional primary and secondary actions.
- Exposing a dedicated copy button that delegates copying to the host.
- Supporting either a maximum number of visible lines or a fixed-height command area.
- Showing a layout-preserving skeleton while command content is being read.
- Keeping action labels, icons, and button variants visible during loading.
- Keeping long command text accessible through a `Show all` and `Show less` control in fixed-height mode.

It does not execute commands, copy text itself, fetch command data, or decide whether a command is safe. Those behaviors remain with the consuming feature through callback props.

## Package Context

The Command Box is a public TypeScript interface and component within the frontend core library. The repository ecosystem records the published npm artifact as `@flamingo-stack/openframe-frontend-core` version `0.0.108`. The component is therefore a presentation and interaction primitive that can be consumed by frontend applications rather than an application-specific command runner.

## Architecture Overview

The component has two rendering paths: the loaded path and the skeleton path. The skeleton path is selected when its explicit loading state is active or when an enclosing loading scope requests loading presentation.

```mermaid
flowchart TD
    Host["Consuming feature"] --> Props["CommandBoxProps"]
    Props --> Decision{{"Loading scope or active loading?"}}
    Decision -->|"No"| Loaded["Loaded Command Box"]
    Decision -->|"Yes"| Skeleton["Command Box Skeleton"]
    Loaded --> Text["Command text"]
    Loaded --> Preview["Line clamp or fixed-height preview"]
    Loaded --> Actions["Copy and action controls"]
    Skeleton --> Bars["Text line skeletons or held command"]
    Skeleton --> PlaceholderActions["Non-interactive action placeholders"]
    Text --> Frame["Styled command frame"]
    Preview --> Frame
    Actions --> Frame
    Bars --> Frame
    PlaceholderActions --> Frame
```

### Component Boundaries

| Boundary | Responsibility |
| --- | --- |
| Host feature | Supplies the command, labels, callbacks, and loading information. |
| `CommandBox` | Chooses loaded or loading presentation and assembles the command frame. |
| `CommandBoxSkeleton` | Mirrors the loaded layout without exposing interactive controls. |
| `Button` | Renders action and copy controls using shared button variants and sizes. |
| `FadePreview` | Provides the fixed-height expansion and collapse behavior. |
| `TextLineSkeleton` | Renders code-sized placeholder lines during loading. |
| `TextHold` | Holds a known command-shaped string while its final content is still being read. |
| `useLoadingScope` | Allows an ancestor loading scope to put the box into loading presentation. |

## Public Types

### `CommandBoxAction`

`CommandBoxAction` describes an optional action button:

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `label` | `string` | Yes | Button text. |
| `onClick` | `() => void` | Yes | Callback invoked by the button. |
| `variant` | `'accent' \| 'outline' \| 'transparent' \| 'destructive'` | No | OpenFrame button variant. Defaults to `accent` for the primary action and `outline` for the secondary action. |
| `icon` | `React.ReactNode` | No | Content displayed before the label. |
| `disabled` | `boolean` | No | Prevents interaction when true. |
| `loading` | `boolean` | No | Delegates loading presentation to the shared button. |

The component renders the secondary action before the primary action. Both action buttons receive the shared phone-width class and switch to a horizontal, right-aligned arrangement at the `content-md` breakpoint.

### `CommandBoxLoading`

`CommandBoxLoading` carries information about a command that is not ready to display:

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `active` | `boolean` | Yes | Enables the loading presentation when true. |
| `command` | `string` | No | Known command-shaped text used to determine wrapped skeleton height. It is never displayed as command content and is never copied. |
| `title` | `boolean` | No | Requests a title skeleton when the title text is not yet known. |

The `loading` prop accepts either a boolean or this object. A boolean is normalized to `{ active: loading }`.

### `CommandBoxProps`

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `command` | `string` | None | Command text to render. |
| `title` | `string` | None | Optional title above the command frame. |
| `primaryAction` | `CommandBoxAction` | None | Rightmost, primary action. |
| `secondaryAction` | `CommandBoxAction` | None | Action rendered before the primary action. |
| `className` | `string` | None | Additional classes for the outer container. |
| `commandClassName` | `string` | None | Additional classes for command text or held command text. |
| `maxLines` | `number` | `0` | Maximum lines for line clamping. Zero means unlimited unless `visibleLines` is set. |
| `visibleLines` | `number` | None | Positive fixed number of command rows. Takes precedence over `maxLines`. |
| `onCopy` | `() => void` | None | Enables the corner copy control and handles the copy operation. |
| `copyAriaLabel` | `string` | `Copy command` | Accessible label for the copy control. |
| `loading` | `boolean \| CommandBoxLoading` | `false` | Explicit loading state, optionally with command and title shape information. |

## Rendering Modes

### Normal Mode

When no loading scope is active and `loading` is false or inactive, the component renders the loaded command box:

1. An optional title is rendered above the frame.
2. The command is rendered in a break-anywhere monospace style.
3. The command is either unlimited, line-clamped, or displayed in fixed-height preview mode.
4. The copy control is added when `onCopy` is provided.
5. Secondary and primary actions are rendered, if supplied.

The command text uses `break-all`, so its line count is determined by its content and available width rather than by whitespace boundaries.

### Line-Clamped Mode

Set `maxLines` to a value from 1 through 6 to use the statically mapped `line-clamp-*` class. The static mapping is intentional: Tailwind needs concrete class names available during build time. If `maxLines` is zero or outside the mapped range, no line-clamp class is selected and the command remains unlimited, unless fixed-height mode applies.

Loading skeletons in this mode use the requested number of code-sized lines rather than attempting to render the command.

### Fixed-Height Mode

Set `visibleLines` to a positive number to reserve a command area with that many rows of the shared `text-code` line-height token. Fixed-height mode takes precedence over `maxLines`.

This mode is intended for lists or live command templates where layout stability matters:

- Every box reserves the same command height.
- Text changes do not move neighboring content.
- Overflow is previewed with `FadePreview` rather than an inner scrolling region.
- `Show all` and `Show less` control expansion and collapse.
- The full command remains available to the host's `onCopy` callback, even when the preview is collapsed.

The implementation deliberately avoids a nested command scroller so wheel input continues to scroll the surrounding page.

### Copy Control

Providing `onCopy` adds a small copy icon control in the top-right corner of the command area. The component invokes the callback but does not access the clipboard itself. This keeps clipboard permissions, success feedback, analytics, and error handling in the consuming feature.

`copyAriaLabel` should be customized when the command's context requires a more specific accessible name.

### Action Controls

Actions are optional and independent of the copy control. Each action delegates its callback, disabled state, loading state, icon, and variant to the shared `Button` component.

The default variants are:

- Secondary action: `outline`.
- Primary action: `accent`.

The source type accepts `transparent` and `destructive` as additional explicit choices. The component does not apply command execution semantics to any variant.

## Loading Behavior

The loading path is selected when either `useLoadingScope()` returns true or the normalized loading object has `active: true`. In this path, the component returns `CommandBoxSkeleton` instead of the loaded frame.

The skeleton preserves the layout contract of the loaded component:

- A known title remains visible.
- An unknown title can be represented by a heading-sized skeleton.
- Known action labels and icons remain visible, helping the box retain its final width and height.
- The copy glyph is shown as a non-interactive placeholder when copying will be available later.
- The command area uses either fixed code rows, a held command shape, or default code rows.
- The entire skeleton is marked `aria-hidden` and `inert`, so placeholder controls cannot receive user interaction.

```mermaid
flowchart TD
    Start["Command Box receives props"] --> Normalize["Normalize boolean loading"]
    Normalize --> Scope["Read loading scope"]
    Scope --> Active{{"Scope active or wait.active?"}}
    Active -->|"No"| RenderLoaded["Render command text and controls"]
    Active -->|"Yes"| Fixed{{"Positive visibleLines?"}}
    Fixed -->|"Yes"| FixedSkeleton["Render fixed code rows and hidden toggle"]
    Fixed -->|"No"| Held{{"Known held command?"}}
    Held -->|"Yes"| HeldSkeleton["Render held command-shaped skeleton"]
    Held -->|"No"| DefaultSkeleton["Render default code rows"]
    FixedSkeleton --> Preserve["Preserve title, actions, and copy slot"]
    HeldSkeleton --> Preserve
    DefaultSkeleton --> Preserve
```

### Loading Shape Selection

The loading command area uses the following precedence:

1. A positive `visibleLines` value creates exactly that many code skeleton rows and reserves the fixed-mode toggle row.
2. Without fixed-height mode, `loading.command` is wrapped using the command text classes and held with `TextHold`, allowing the skeleton height to follow the known command shape.
3. Otherwise, the component renders code skeleton rows. The default is two lines, and a positive `maxLines` value determines the requested number of lines instead.

`loading.title` only affects the unknown-title placeholder. If a title string is already supplied, that title is rendered as real text even while the command is loading.

## Interaction Flow

```mermaid
sequenceDiagram
    participant Host as Host feature
    participant CmdBox as Command Box
    participant Preview as Fade Preview
    participant Button as Shared Button

    Host->>CmdBox: Provide command, actions, and callbacks
    CmdBox->>CmdBox: Resolve loading scope and loading props
    alt Loaded presentation
        CmdBox->>Preview: Wrap fixed-height command when needed
        Host->>Button: User selects copy or action
        Button->>Host: Invoke supplied callback
        Host->>Host: Copy, execute, or report result
    else Loading presentation
        CmdBox->>CmdBox: Render inert skeleton with final labels
        CmdBox-->>Host: Preserve layout until data is ready
    end
```

## Layout and Styling Contracts

The component centralizes layout constants so loaded and loading views occupy the same shape:

- The outer layout is a vertical flex container with a small gap.
- The title uses the shared `text-h4` style and primary text color.
- The frame has rounded corners, a border, background color, and shared padding.
- Command content uses primary text color, code typography, and `break-all` wrapping.
- The copy slot is one command-text line tall and keeps the icon aligned to the first line of a long command.
- Actions stack vertically on narrow screens and become a right-aligned row at `content-md`.
- Fixed-height calculations use `var(--font-line-space-h6-caption)` rather than a hard-coded pixel value.

The skeleton reuses the same frame and action layout constants. This is important for avoiding a visual jump when content transitions from loading to loaded presentation.

## Data Flow and Ownership

```mermaid
flowchart LR
    DataSource["Command-producing feature"] --> HostState["Host state"]
    HostState --> CommandProp["command"]
    HostState --> LoadingProp["loading"]
    HostState --> ActionProps["Action callbacks and labels"]
    CommandProp --> Box["Command Box"]
    LoadingProp --> Box
    ActionProps --> Box
    Box --> Display["Command preview"]
    Box --> CopyCallback["onCopy callback"]
    Box --> PrimaryCallback["Primary action callback"]
    Box --> SecondaryCallback["Secondary action callback"]
    CopyCallback --> HostState
    PrimaryCallback --> HostState
    SecondaryCallback --> HostState
```

The Command Box is intentionally controlled by its host. It receives the current command and loading state on each render, while events flow back through callbacks. This makes it suitable for generated installer commands, device actions, or other command-oriented workflows without coupling the component to a particular backend or transport.

## Usage Example

```tsx
import { CommandBox } from '@flamingo-stack/openframe-frontend-core';
import { Copy, Play } from 'lucide-react';

<CommandBox
  title="Device Add Command"
  command="curl -L https://example.com/install.sh | bash"
  onCopy={handleCopy}
  primaryAction={{
    label: 'Copy Command',
    onClick: handleCopy,
    icon: <Copy className="h-5 w-5" />,
    variant: 'accent',
  }}
  secondaryAction={{
    label: 'Run on Current Machine',
    onClick: handleRun,
    icon: <Play className="h-5 w-5" />,
    variant: 'outline',
  }}
/>
```

For a stable preview area with expandable overflow:

```tsx
<CommandBox
  title="Generated Installer"
  command={generatedCommand}
  visibleLines={4}
  onCopy={copyGeneratedCommand}
  copyAriaLabel="Copy generated installer command"
  loading={{ active: isGenerating, command: commandTemplate, title: false }}
/>
```

For a loading state whose command shape is not known yet:

```tsx
<CommandBox
  title="Device Add Command"
  command=""
  loading={{ active: isLoading, title: false }}
  primaryAction={{
    label: 'Copy Command',
    onClick: copyCommand,
    variant: 'accent',
  }}
/>
```

## Accessibility Considerations

- The copy button has an accessible label from `copyAriaLabel`, defaulting to `Copy command`.
- Hosts should provide a context-specific copy label when several command boxes appear together.
- Loading placeholders are `aria-hidden` and `inert`, preventing users from interacting with controls that do not yet represent real actions.
- Action button names come from the supplied `label` values, so labels should describe the resulting operation.
- The component does not announce copy success or command execution; the host should provide feedback appropriate to its workflow.

## Testing and Maintenance Notes

The code graph identifies `openframe-frontend-core/src/__tests__/command-box-loading.test.tsx` as a local test reference for `CommandBoxProps`. Loading behavior is therefore a particularly important compatibility surface. Changes should preserve the following invariants:

1. Loading scope activation has the same effect as explicit active loading.
2. Fixed-height loading reserves the same command rows as fixed-height loaded presentation.
3. Known loading labels remain visible so layout remains stable.
4. Skeleton controls remain non-interactive.
5. `visibleLines` takes precedence over `maxLines`.
6. `onCopy` receives no transformed or truncated command value because copying is owned by the host.
7. The action order remains secondary first, primary second.

## Operational Guidance

Use the Command Box when a user needs to inspect, copy, or initiate an operation represented by command text. Keep command execution and clipboard handling outside the component so those behaviors can be audited and adapted to the host environment.

When choosing a preview mode:

- Use `maxLines` for a simple content-driven clamp.
- Use `visibleLines` when repeated boxes must align or command content changes live.
- Provide `loading.command` when the eventual command shape is known but its final value is not.
- Provide action labels during loading to preserve the final layout.
- Use `onCopy` whenever the command should expose a copy affordance; the component will not infer one from a primary action.
