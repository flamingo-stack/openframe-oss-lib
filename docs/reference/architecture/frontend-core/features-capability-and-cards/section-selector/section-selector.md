# Section Selector

The Section Selector module provides an accessible, reusable control for choosing one active section from a collection of options. It is implemented as a client-side React component in the Frontend Core library and supports responsive vertical navigation, wrapping button groups, disabled sections, badges, icons, keyboard navigation, and automatic visibility of the active tab in narrow horizontal layouts.

Source: [Section Selector implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/section-selector.tsx)

## Purpose And Scope

Section Selector is intended for interfaces where content is divided into mutually exclusive sections and the user should be able to switch between them without leaving the current page. The component owns presentation and interaction behavior, while the parent owns the selected section and the content rendered for that selection.

The module provides:

- A typed section model through `SectionItem`.
- A controlled component contract through `SectionSelectorProps`.
- Two presentation modes: `vertical` and `wrap`.
- Responsive behavior for the vertical mode: a horizontal, scrollable tab strip below the large-content breakpoint and a vertical list at larger widths.
- WAI-ARIA tab semantics with roving keyboard focus.
- Disabled-state handling at both the whole-selector and individual-section levels.
- Optional titles, subtitles, descriptions, numbers, icons, badges, and custom styling hooks.
- Automatic horizontal scrolling to keep the active section visible.

The component does not fetch data, render the selected section's content, or maintain the active section in internal state. Those responsibilities remain with the consuming feature.

## Architecture Overview

Section Selector is a small composition layer around the shared `Button` and `StatusBadge` components. `SectionSelector` maps the supplied section definitions to private `SectionButton` instances. Each button renders the section metadata and reports user actions through the parent-provided callback.

```mermaid
flowchart TD
    Consumer["Feature Consumer"] -->|"sections and activeSection"| Selector["Section Selector"]
    Consumer -->|"onSectionChange"| Selector
    Selector -->|"one button per section"| ButtonView["Section Button"]
    ButtonView --> SharedButton["Shared Button"]
    ButtonView --> SharedBadge["Shared Status Badge"]
    Selector -->|"class composition"| ClassNames["Shared class-name utility"]
    Selector -->|"selected identifier"| Consumer
```

### Component Responsibilities

| Component | Responsibility |
| --- | --- |
| `SectionSelector` | Coordinates the section list, selected identifier, keyboard navigation, responsive container classes, and active-tab scrolling. |
| `SectionButton` | Renders one section as an ARIA tab, applies active and disabled states, and displays section metadata. |
| `SectionItem` | Defines the data needed to describe a selectable section. |
| `SectionSelectorProps` | Defines the controlled component API and presentation options. |
| Shared `Button` | Supplies the button primitive and base interaction behavior. |
| Shared `StatusBadge` | Renders an optional section badge. |
| Shared `cn` utility | Combines conditional class names. |

## Data Model

### Section Item

`SectionItem` describes one selectable section:

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Stable identifier used for selection and React keys. |
| `title` | `string` | Yes | Primary label shown on the section button. |
| `subtitle` | `string` | No | Secondary label shown in `wrap` layout. |
| `description` | `string` | No | Supporting text shown in vertical layout when descriptions are enabled. |
| `number` | `string` | No | Prefix displayed before the title in vertical layout. |
| `disabled` | `boolean` | No | Prevents selection and removes the section from keyboard navigation. |
| `leftIcon` | `React.ReactNode` | No | Visual content displayed to the left of the section text. |
| `badge` | Object | No | Optional status badge configuration. |
| `badge.text` | `string` | Yes, when `badge` is present | Badge label. |
| `badge.variant` | `'card' \| 'button'` | No | Badge presentation variant. Defaults to `button`. |
| `badge.colorScheme` | `'cyan' \| 'pink' \| 'yellow' \| 'green' \| 'purple' \| 'default'` | No | Badge color scheme. Defaults to `default`. |
| `screenshots` | Array of screenshot objects | No | Metadata for positioned screenshots. The current selector rendering does not display this property. |
| `screenshots[].src` | `string` | Yes, when an item exists | Screenshot source. |
| `screenshots[].alt` | `string` | Yes, when an item exists | Alternative text for the screenshot. |
| `screenshots[].position` | `'left' \| 'center' \| 'right'` | Yes, when an item exists | Intended screenshot position. |

The `screenshots` field is part of the public type but is not consumed by `SectionButton`. A parent or another presentation layer must use it if screenshot content is required.

### Section Selector Props

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `sections` | `SectionItem[]` | — | Sections to render, in display and navigation order. |
| `activeSection` | `string` | — | Identifier of the currently active section. |
| `onSectionChange` | `(sectionId: string) => void` | — | Callback invoked when a section is clicked or selected with the keyboard. |
| `disabled` | `boolean` | `false` | Disables every section and prevents keyboard selection. |
| `className` | `string` | — | Additional classes for the tab-list container. |
| `buttonClassName` | `string` | — | Additional classes applied to every section button. |
| `activeButtonClassName` | `string` | — | Additional classes applied to the active section button. |
| `layout` | `'vertical' \| 'wrap'` | `'vertical'` | Selects the responsive side-list or wrapping button-group presentation. |
| `buttonWidth` | `'auto' \| 'full' \| 'responsive'` | `'auto'` | Controls section button width. |
| `minHeight` | `string` | Layout-dependent | Minimum button height. Vertical defaults to `96px`; wrap defaults to `76px`. |
| `showDescription` | `boolean` | `true` | Controls descriptions in vertical layout. |

## Layout Modes

### Vertical Layout

The default vertical layout is responsive:

- Below the large-content breakpoint, the selector is a single-row horizontal strip.
- The strip does not wrap and its buttons do not shrink.
- The active tab is kept in view and centered when possible.
- At the large-content breakpoint and above, the selector becomes a vertical list.
- Descriptions are hidden in the compact strip and shown in the larger side list when `showDescription` is enabled.
- The vertical layout supports optional number prefixes and left icons.

This behavior avoids placing a tall navigation list above the content on small screens. It also prevents a sticky navigation list from obscuring the content it controls.

### Wrap Layout

The wrap layout renders a flexible button group:

- Buttons wrap onto additional rows.
- Titles and subtitles remain visible.
- Descriptions and number prefixes are not rendered by `SectionButton` in this mode.
- The optional left icon and badge remain available.
- `buttonWidth="responsive"` gives buttons full width at smaller sizes and approximately half-width at the medium-content breakpoint.

## Interaction And Accessibility

The selector uses the WAI-ARIA tab pattern:

- The container has `role="tablist"`.
- Every section button has `role="tab"`.
- The selected section has `aria-selected="true"`; all other sections have `aria-selected="false"`.
- Exactly one enabled section receives `tabIndex={0}`. Other sections receive `tabIndex={-1}`.
- Disabled sections are excluded from the keyboard navigation sequence.
- The parent callback remains the source of truth for the active identifier.

The implementation supports the following keyboard behavior:

| Key | Behavior |
| --- | --- |
| `ArrowRight` or `ArrowDown` | Selects the next enabled section, wrapping to the first section. |
| `ArrowLeft` or `ArrowUp` | Selects the previous enabled section, wrapping to the last section. |
| `Home` | Selects the first enabled section. |
| `End` | Selects the last enabled section. |
| `Tab` | Enters at the active section and then leaves the tab list rather than visiting every section. |

When an arrow, `Home`, or `End` key changes the section, the component schedules focus on the newly selected tab with `requestAnimationFrame`. This keeps keyboard focus aligned with the controlled active state after the parent processes the callback.

```mermaid
sequenceDiagram
    participant User as "User"
    participant List as "Tab List"
    participant Parent as "Parent Feature"
    participant View as "Selected Content"
    User->>List: "Press arrow, Home, End, or click"
    List->>List: "Find next enabled section"
    List->>Parent: "Call onSectionChange(sectionId)"
    Parent->>List: "Render activeSection"
    List->>List: "Update aria-selected and roving tabindex"
    List->>List: "Focus selected tab and keep it visible"
    Parent->>View: "Render content for active section"
```

## Selection Flow

Section Selector is a controlled component. A typical interaction follows this sequence:

1. The parent supplies the ordered `sections` array and an `activeSection` identifier.
2. `SectionSelector` determines the enabled sections by excluding item-level disabled sections and, when applicable, all sections under the global `disabled` prop.
3. The component assigns the roving tab stop to the active enabled section. If the requested active identifier is not enabled, the first enabled section becomes the tab stop.
4. A click or supported keyboard command calls `onSectionChange` with the target identifier.
5. The parent updates `activeSection` and re-renders the selector and associated content.
6. The effect locates the selected tab and adjusts only the selector's horizontal scroll position when the list is wider than its viewport.

```mermaid
flowchart TD
    Start["Parent provides sections and active section"] --> Enabled["Filter enabled sections"]
    Enabled --> TabStop["Choose active enabled tab stop"]
    TabStop --> Render["Render tab buttons"]
    Render --> Input{{"User selects a section?"}}
    Input -->|"No"| Render
    Input -->|"Yes"| Callback["Call onSectionChange"]
    Callback --> ParentUpdate["Parent updates activeSection"]
    ParentUpdate --> Scroll["Align selected tab in strip"]
    Scroll --> Render
```

## Responsive Scrolling

The vertical layout's compact strip uses a `useEffect` that runs when `activeSection` changes. The effect:

1. Locates the selector container through `listRef`.
2. Finds the tab whose `aria-selected` value is `true`.
3. Returns without scrolling when the list fits within its viewport.
4. Calculates the selected tab's horizontal offset relative to the list.
5. Adjusts `list.scrollLeft` so the selected tab is approximately centered.

The implementation deliberately changes `scrollLeft` on the selector itself rather than calling `scrollIntoView`. This prevents a selection change from moving unrelated scrollable ancestors or the page. Scrolling is immediate instead of smooth so it remains reliable in background tabs and embedded previews where animation frames may be throttled.

## Rendering Details

### Vertical Button Content

A vertical button may render, in order:

1. The optional left icon.
2. The optional number prefix.
3. The title.
4. The optional badge beside the title.
5. The optional description on larger layouts.

Titles use a non-wrapping compact presentation in the horizontal strip and can wrap at larger content widths. Descriptions are hidden in the compact strip and shown in the large vertical list when enabled.

### Wrap Button Content

A wrap button may render:

1. The optional left icon.
2. The title.
3. The optional badge.
4. The optional subtitle.

Wrap buttons use a fixed minimum height of `76px` unless `minHeight` overrides it. Their text is allowed to wrap so that longer labels remain readable.

### Disabled State

A section is disabled when either condition is true:

- `section.disabled` is true.
- The selector-level `disabled` prop is true.

The effective state is passed to the shared `Button`, which prevents normal button activation. Disabled sections are also excluded from `enabled`, so arrow navigation skips them. When the selector is globally disabled, `enabled` is empty and keyboard selection returns without changing the active section.

## Styling And Customization

The component applies OpenFrame design-token classes for text, cards, borders, spacing, and shadows. Consumers can extend the presentation without changing the interaction model:

- Use `className` for the tab-list container.
- Use `buttonClassName` for all section buttons.
- Use `activeButtonClassName` for the selected button only.
- Use `buttonWidth="full"` to make every button full width.
- Use `buttonWidth="responsive"` for full-width small buttons that become two-column buttons at medium widths and auto-width buttons at large widths.
- Use `minHeight` to align buttons with surrounding content.
- Use `showDescription={false}` when vertical descriptions should be omitted.

The component also applies touch-oriented styles, including manipulation touch handling and suppression of the default tap highlight, to make the compact strip easier to use on mobile devices.

## Usage Pattern

The following example shows the controlled ownership model. It uses only the public types and component contract described by this module.

```tsx
import { useState } from 'react';
import SectionSelector, { type SectionItem } from './section-selector';

const sections: SectionItem[] = [
  {
    id: 'overview',
    title: 'Overview',
    description: 'A summary of the current resource.',
    number: '01',
  },
  {
    id: 'activity',
    title: 'Activity',
    subtitle: 'Recent events and changes',
    badge: { text: 'New', colorScheme: 'cyan' },
  },
  {
    id: 'settings',
    title: 'Settings',
    disabled: true,
  },
];

export function ResourceSections() {
  const [activeSection, setActiveSection] = useState('overview');

  return (
    <SectionSelector
      sections={sections}
      activeSection={activeSection}
      onSectionChange={setActiveSection}
      layout="vertical"
      buttonWidth="responsive"
    />
  );
}
```

The selected content should be rendered by the parent using the same `activeSection` value. Section Selector does not infer or render that content.

## State And Edge Cases

| Situation | Result |
| --- | --- |
| Empty `sections` array | Renders an empty tab list. Keyboard navigation exits without action. |
| No enabled sections | No section receives the active roving tab stop. Keyboard navigation does nothing. |
| `activeSection` names a disabled or unknown section | The first enabled section receives the tab stop, but the component does not automatically call `onSectionChange`. The parent should provide a valid active identifier. |
| Global `disabled` is true | All buttons are disabled and keyboard selection is suppressed. |
| Active tab is outside a narrow strip's viewport | The effect adjusts the strip's own horizontal scroll position. |
| One or more descriptions are present in compact vertical mode | Descriptions remain hidden until the large-content layout is active. |
| A section has `screenshots` | The metadata is retained by the type but is not rendered by this component. |

## Integration Guidance

When integrating Section Selector:

- Use stable, unique `id` values because they are used as React keys and selection identifiers.
- Keep `activeSection` in the parent so the selector and the selected content cannot drift apart.
- Ensure the parent changes `activeSection` in response to `onSectionChange`.
- Avoid treating `screenshots` as rendered output; provide a separate presentation layer if screenshot metadata is needed.
- Keep disabled sections in the `sections` array when users should see that an option exists but cannot currently select it.
- Prefer `vertical` for side navigation that becomes a compact mobile strip.
- Prefer `wrap` for a compact group of independently visible choices where descriptions are not needed.
- Supply accessible, meaningful titles because the title is the primary visible label for each tab.

## Dependencies And System Context

Section Selector is part of the published Frontend Core library. Its direct implementation dependencies are local shared UI primitives and a class-name utility. It does not directly depend on API, persistence, messaging, or routing modules. The consuming feature supplies any domain data and renders the content associated with the selected identifier.

```mermaid
flowchart LR
    DomainFeature["Domain Feature"] --> Selector["Section Selector"]
    Selector --> Button["Shared Button"]
    Selector --> Badge["Shared Status Badge"]
    Selector --> Utility["Class-name Utility"]
    DomainFeature --> Content["Selected Section Content"]
```

## Maintenance Considerations

The most important contract to preserve is the controlled selection and accessibility behavior. Changes should continue to ensure that:

- The active section is represented by `aria-selected`.
- Disabled sections cannot be reached through arrow navigation.
- Keyboard focus follows the newly selected tab.
- Horizontal scrolling affects only the selector strip.
- Compact and large vertical layouts remain distinct.
- Custom class names do not remove the semantic tab roles or disabled behavior.

The private `SectionButton` is the single rendering path for both layouts. Presentation changes should be evaluated against both layout modes, disabled sections, badge rendering, long labels, empty lists, and keyboard navigation.