# Ui Auto Refresh

The Ui Auto Refresh module provides the presentation layer for selecting a table refresh interval. It renders a compact outline button, exposes the current interval through accessible text, and presents the available intervals as radio-style menu items. The component deliberately does not fetch data, start timers, update the URL, or decide whether refreshing is allowed. Those responsibilities remain with the consuming table or page.

The implementation is part of the `@flamingo-stack/openframe-frontend-core` package and is defined in [`auto-refresh-control.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/auto-refresh-control.tsx).

## Purpose And Scope

Ui Auto Refresh standardizes the interaction used beside table controls:

- Shows whether automatic refresh is off or configured for an interval.
- Lets a user choose from a caller-provided list of values.
- Supplies a practical default list: Off, 10 seconds, 30 seconds, 1 minute, and 5 minutes.
- Converts supported URL-style interval values into milliseconds through `autoRefreshIntervalMs`.
- Prevents invalid or unsafe interval values from starting a timer by returning `null` for them.
- Coordinates menu and tooltip behavior so the tooltip belongs to the trigger rather than the menu rows.

It is a controlled UI component. The caller owns the selected value and receives changes through `onChange`.

## Architecture Overview

The module has two public types and one primary control. The constants and conversion helper support integration, while the visual control composes existing frontend primitives.

```mermaid
flowchart TD
    Caller["Table Or Page"] -->|"value and onChange"| Control["AutoRefreshControl"]
    Options["AutoRefreshOption[]"] --> Control
    Control --> Menu["ActionsMenuDropdown"]
    Control --> Button["Button"]
    Control --> Tooltip["Tooltip And TooltipProvider"]
    Control --> Icons["Refresh And Chevron Icons"]
    Caller -->|"selected value"| Parser["autoRefreshIntervalMs"]
    Parser -->|"milliseconds or null"| Timer["Caller-Owned Refresh Timer"]
    Timer -->|"reload data"| Caller
```

### Component Responsibilities

| Component or symbol | Responsibility |
| --- | --- |
| `AutoRefreshOption` | Describes a menu choice with a serialized `value` and visible `label`. |
| `AUTO_REFRESH_OFF` | Defines the canonical disabled value, `off`. |
| `DEFAULT_AUTO_REFRESH_OPTIONS` | Provides the standard interval choices. |
| `autoRefreshIntervalMs` | Parses values such as `10s` and `1m` into milliseconds. |
| `AutoRefreshControl` | Renders the controlled picker and reports the selected value. |
| `useMenuTriggerTooltip` | Coordinates menu and tooltip trigger state, including disabled behavior. |
| `ActionsMenuDropdown` | Renders the interval choices as a grouped menu. |
| `Button` | Provides the 32-pixel outline trigger. |
| `Tooltip` primitives | Displays the current behavior on hover and keyboard focus. |

## Data And Control Flow

The control separates display state from refresh execution. A selection travels upward through `onChange`; the caller may persist it, parse it, and schedule a refresh.

```mermaid
sequenceDiagram
    participant User as User
    participant Control as AutoRefreshControl
    participant Caller as Table Or Page
    participant Timer as Refresh Timer
    participant Data as Data Source

    User->>Control: Open the auto-refresh menu
    Control-->>User: Show radio-style interval choices
    User->>Control: Select an interval
    Control->>Caller: onChange(value)
    Caller->>Caller: Persist or interpret the selected value
    Caller->>Timer: Start, replace, or stop the timer
    Timer->>Data: Request fresh table data
    Data-->>Caller: Return updated data
    Caller-->>User: Render the refreshed table
```

The control itself never performs the `Timer` or `Data` steps. This keeps it reusable for tables with different data-fetching strategies, URL conventions, permissions, and refresh gates.

## Public API

### AutoRefreshOption

`AutoRefreshOption` is the option contract used by the default list and by custom option lists.

| Property | Type | Meaning |
| --- | --- | --- |
| `value` | `string` | Stable value passed to `onChange`; commonly a URL-friendly interval such as `30s`. |
| `label` | `string` | Text shown in the trigger and menu. |

The component compares options by `value`. A custom option list should therefore use unique values.

### AutoRefreshControlProps

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `value` | `string` | Required | Current selected value, such as `off` or `30s`. |
| `onChange` | `(value: string) => void` | Required | Called when the user selects an option. |
| `options` | `readonly AutoRefreshOption[]` | `DEFAULT_AUTO_REFRESH_OPTIONS` | Choices rendered in the menu. |
| `disabled` | `boolean` | `false` | Disables the trigger and its interaction behavior. |
| `label` | `string` | `Auto-refresh` | Accessible control name and tooltip label. |
| `className` | `string` | None | Additional classes applied to the trigger button. |

If `value` does not match an entry in `options`, the component uses `options[0]` for display. With the default options, that fallback is `Off`. The displayed fallback does not rewrite the caller's value; the caller remains responsible for normalizing it if needed.

### Constants And Defaults

`AUTO_REFRESH_OFF` is the string `off`. The default choices are:

| Value | Label | Meaning |
| --- | --- | --- |
| `off` | `Off` | No automatic refresh. |
| `10s` | `10s` | Refresh every 10 seconds. |
| `30s` | `30s` | Refresh every 30 seconds. |
| `1m` | `1m` | Refresh every minute. |
| `5m` | `5m` | Refresh every five minutes. |

The default intentionally does not include intervals shorter than 10 seconds. The control only presents this policy; it does not enforce a timer interval when a caller supplies custom options.

### autoRefreshIntervalMs

`autoRefreshIntervalMs(value: string | null | undefined): number | null` accepts only the following shape:

- One or more decimal digits followed by `s` for seconds.
- One or more decimal digits followed by `m` for minutes.

Examples:

| Input | Result |
| --- | ---: |
| `10s` | `10000` |
| `30s` | `30000` |
| `1m` | `60000` |
| `5m` | `300000` |
| `off` | `null` |
| `null` or `undefined` | `null` |
| `0s` | `null` |
| `30` | `null` |
| `30sec` | `null` |
| `1h` | `null` |

The helper also rejects non-finite or non-positive numeric amounts. A caller can safely use a `null` result as the condition for not creating a timer.

## Interaction And Presentation

The rendered trigger contains four visual or semantic elements:

1. A refresh icon whose accent color indicates that an interval is active.
2. A caption showing the current option label.
3. A chevron that rotates while the menu is open.
4. An outline button with a small, fixed-height layout.

When an interval is active, its unit retains lowercase formatting, such as `30s` or `1m`. When the value is off, the caption is displayed as `OFF` according to the design styling.

The tooltip is positioned above the control, aligned to the end of the trigger, with an 8-pixel offset. Its messages are:

- Active interval: `Auto-refresh every 30s`.
- Disabled interval: `Auto-refresh is off`.

The `label` prop changes both the accessible name and the tooltip wording. For example, a caller using `label="Results refresh"` receives `Results refresh: 30s` as the button name and `Results refresh every 30s` as the tooltip.

```mermaid
stateDiagram-v2
    [*] --> Off
    Off --> MenuOpen: User opens control
    MenuOpen --> Active: User selects interval
    MenuOpen --> Off: User selects Off
    Active --> MenuOpen: User changes interval
    Off --> MenuOpen: User changes setting
    Active --> Active: Caller schedules refresh
```

## Integration Pattern

A typical consumer keeps the selected value in its own state, converts it to milliseconds, and owns the timer lifecycle. The following example illustrates the boundary without prescribing a particular data-fetching library.

```tsx
import { useEffect, useState } from 'react';
import {
  AutoRefreshControl,
  autoRefreshIntervalMs,
} from '@flamingo-stack/openframe-frontend-core';

export function ResultsToolbar() {
  const [refreshValue, setRefreshValue] = useState('off');
  const intervalMs = autoRefreshIntervalMs(refreshValue);

  useEffect(() => {
    if (intervalMs === null) return;

    const timerId = window.setInterval(() => {
      void reloadResults();
    }, intervalMs);

    return () => window.clearInterval(timerId);
  }, [intervalMs]);

  return (
    <AutoRefreshControl
      value={refreshValue}
      onChange={setRefreshValue}
    />
  );
}
```

In a real consumer, `reloadResults` should be replaced with the table's refresh operation. The consumer should also decide how to persist the value, whether refreshes are gated by page visibility or request state, and how request errors are surfaced.

## Customization And Extension

Custom options are useful when a table has a different product policy or needs labels localized by the caller.

```tsx
const options = [
  { value: 'off', label: 'Off' },
  { value: '15s', label: '15 seconds' },
  { value: '2m', label: '2 minutes' },
] as const;

<AutoRefreshControl
  value={refreshValue}
  onChange={setRefreshValue}
  options={options}
  label="Incident refresh"
/>
```

When using custom values, keep the serialized format compatible with `autoRefreshIntervalMs` if the caller relies on that helper. Labels may be localized or more descriptive, but values should remain stable for URL and persistence use.

## Accessibility And State Coordination

The control is designed to be usable with pointer and keyboard input:

- The button has an accessible name composed from `label` and the current option label.
- The menu entries are created as radio-style items, exposing the selected interval.
- The tooltip is attached directly to the menu trigger rather than to a wrapper.
- Menu focus and pointer movement do not accidentally reopen the trigger tooltip while the user is navigating menu rows.
- The disabled state is passed to the trigger-state hook and the button, preventing normal interaction.
- The active refresh icon provides a visual state in addition to the text caption and tooltip.

The caller should not rely on the icon color alone to communicate state. It should preserve the supplied caption, accessible label, and menu semantics when extending the control.

## Failure Handling And Edge Cases

Ui Auto Refresh is intentionally defensive at its parsing boundary:

- Empty, missing, malformed, zero, negative, and unsupported-unit values return `null`.
- A hand-edited URL cannot create a timer merely by being passed through the parser.
- An unknown `value` is displayed using the first available option, normally `Off`.
- An empty custom `options` array produces no current option, an empty caption, and the corresponding label with no interval text. Consumers should normally provide at least one option.
- The control does not debounce selections or cancel an in-flight request. Those concerns belong to the caller.

## Performance Considerations

The menu item model is memoized with `useMemo` and is rebuilt when the options, selected option value, or change handler changes. This avoids recreating the menu model on unrelated renders while preserving controlled behavior.

The refresh policy also avoids sub-10-second defaults, reducing unnecessary network and rendering load for tables that remain open. Consumers that select shorter custom intervals should account for request duration, browser throttling, page visibility, and server capacity.

## Testing And Maintenance Guidance

Tests for integrations around this module should verify both the UI contract and the caller-owned timer boundary:

- The default choices are rendered in the expected order.
- Selecting an option calls `onChange` with its `value`.
- The trigger caption and tooltip distinguish off from active refresh.
- A custom `label` is reflected in the accessible name and tooltip.
- Disabled controls do not open the menu or respond to selection.
- `autoRefreshIntervalMs` converts valid seconds and minutes and rejects invalid input.
- A caller starts one timer for a valid interval and clears it when the interval changes or the component unmounts.
- Unknown persisted values do not accidentally start a timer unless the caller explicitly normalizes them to a valid value.

The module currently exposes the UI contract through `@flamingo-stack/openframe-frontend-core`; downstream consumers should treat its public option values as compatibility-sensitive when they store them in URLs or other persisted state.

## Related Runtime Boundaries

Ui Auto Refresh is a frontend UI module under `frontend-core`. It does not directly depend on the backend API, data repositories, event processing, or NATS modules listed in the broader module tree. Those systems may supply the data eventually reloaded by a consumer, but the auto-refresh control only communicates the user's interval choice and leaves data access to the integrating page.
