# Ui Analyzing Announcement Appwindow

## Overview

The Ui Analyzing Announcement Appwindow module is a small, cohesive set of React and TypeScript presentation primitives for communicating activity and framing product surfaces in the OpenFrame frontend. It combines three independent UI concerns:

- `AnalyzingStateProps` defines the contract for a live, accessible “work in progress” state.
- `AnnouncementBarViewProps` defines the contract for a responsive, single-line announcement strip with optional content, action, and dismissal slots.
- `AppWindowFrameProps` defines the contract for a decorative desktop-style application window with agent-aware tinting, title-bar chrome, a scrolling body, and an optional footer.

The module is presentational. It does not fetch data, persist state, perform navigation, or own business workflows. Consumers decide when the components are rendered, supply labels and actions, and manage any state changes resulting from user interaction.

## Module Structure

The module is located in the frontend core package under `src/components/ui`. Its three source files are intentionally grouped because they share a presentation role while remaining independently reusable:

| Component contract | Source file | Primary responsibility |
| --- | --- | --- |
| `AnalyzingStateProps` | `analyzing-state.tsx` | Communicates that an agent or process is actively working before useful output is available. |
| `AnnouncementBarViewProps` | `announcement-bar-view.tsx` | Renders a compact responsive announcement or notification bar. |
| `AppWindowFrameProps` | `app-window-frame.tsx` | Frames a product surface as a desktop application window. |

## Architecture Overview

The components do not form a runtime pipeline. They are composable view primitives with different responsibilities and dependency boundaries. `AnalyzingState` uses chat visual language for its typing indicator, `AnnouncementBarView` uses the media-query breakpoint contract for responsive interaction, and `AppWindowFrame` uses agent identity hooks to apply the correct tint and fallback title.

```mermaid
flowchart TD
    Consumer["Feature or marketing page"] --> Analyzing["AnalyzingState"]
    Consumer --> Announcement["AnnouncementBarView"]
    Consumer --> AppWindow["AppWindowFrame"]
    Analyzing --> ChatIndicator["ChatTypingIndicator"]
    Analyzing --> SharedStyles["cn, live pulse, and size tokens"]
    Announcement --> Breakpoint["use-media-query breakpoints"]
    Announcement --> SharedStyles
    AppWindow --> AgentIdentity["Agent identity hooks"]
    AppWindow --> Typography["Span typography primitive"]
    AppWindow --> SharedStyles
```

## Analyzing State

`AnalyzingState` represents active work rather than an empty or loading page. It renders a status region containing three progressively faded rows. Each row has a pulsing dot and two pulsing bars, followed by the caller-provided label and a small typing indicator.

### Responsibilities

- Expose a `role="status"` region so assistive technology can identify the state as status content.
- Display the caller’s `label` as the human-readable description of the current work.
- Visually communicate scanning through three rows with opacity values of 100%, 60%, and 30%.
- Stagger each row’s pulse by 200 milliseconds so the animation reads as sequential activity.
- Respect reduced-motion behavior through the live-pulse and typing-indicator classes.
- Keep the rows decorative with `aria-hidden`; the status text is the semantic content.

### Props

| Prop | Type | Required | Description |
| --- | --- | --- | --- |
| `label` | `string` | Yes | Sentence describing the active work. The intended wording has no closing punctuation, for example, “Mingo is analyzing your logs”. |
| `className` | `string` | No | Additional classes applied to the outer status container. |

### Rendering Model

The outer container is a centered vertical flex layout with full width and a maximum width of `max-w-sm`. The decorative rows occupy the full available width. Every row uses a border, background, rounded corners, and a pulsing cyan dot. The label is rendered below the rows with a secondary text treatment and a `ChatTypingIndicator`.

```mermaid
flowchart TD
    Start["Consumer renders active work state"] --> Status["Accessible status region"]
    Status --> Rows["Three decorative scan rows"]
    Rows --> Dot["Pulsing live dot"]
    Rows --> Bars["Two pulsing row bars"]
    Status --> Label["Caller label"]
    Label --> Typing["Chat typing dots"]
    Dot --> Reduced["Reduced motion is respected"]
    Typing --> Reduced
```

### Accessibility Considerations

The component separates semantics from decoration. The outer element exposes status semantics, while the rows are hidden from assistive technology because they do not convey information beyond the label. The typing indicator is also marked decorative. Consumers should provide a concise, meaningful label and should avoid using this component for a completed result or a generic page skeleton.

## Announcement Bar View

`AnnouncementBarView` is a pure presentational announcement and notification strip. It establishes a deliberately compact, one-line layout with a fixed minimum height of 44 pixels through the exported `ANNOUNCEMENT_BAR_HEIGHT_CLASS` constant, which is `min-h-11`.

### Responsibilities

- Render optional leading content, a title, an action, and a trailing adornment.
- Keep the title on one line when it is a string by truncating overflow.
- Allow a React element as the title when the consumer needs to own markup, such as bold title text and an inline description.
- Show the primary action inline at the `md` breakpoint and above.
- Make the content row the mobile tap target below `md` when `onContentClick` is provided.
- Keep the trailing adornment outside the content-row tap target at every breakpoint.
- Leave surface colors, theme scope, and other visual styling to the consumer through `className` and `style`.

### Props

| Prop | Type | Required | Description |
| --- | --- | --- | --- |
| `startAdornment` | `ReactNode` | No | Leading icon or other content. The consumer controls its exact size. |
| `title` | `string \| ReactElement` | No | One-line message. Strings receive truncation and `text-h6`; elements receive a flexible wrapper for custom markup. |
| `actionBlock` | `ReactElement` | No | Primary CTA. It is visually available from `md` upward and becomes focus-revealed on smaller screens. |
| `endAdornment` | `ReactElement` | No | Trailing content such as a dismiss button. It remains outside the row-wide mobile tap target. |
| `onContentClick` | `() => void` | No | Mobile content-row handler. It runs only when the viewport is below `md`. |
| `contentClassName` | `string` | No | Additional classes for the padded content row. |
| `className` | `string` | No | Additional classes for the outer strip. |
| `style` | `CSSProperties` | No | Inline styles for the outer strip. |

### Responsive Interaction

The component uses `breakpoints.md` with `window.matchMedia` at click time. This means the same render can support both viewport modes without duplicating the component:

- Below `md`, the action is visually hidden with `sr-only` but becomes available when focused. The content row can invoke `onContentClick`.
- At `md` and above, the action is displayed inline and owns the primary CTA interaction. The content-row handler is not invoked.
- The action wrapper stops propagation so keyboard or assistive-technology activation does not also trigger the mobile row handler.
- The trailing adornment is outside the content row, so dismiss or auxiliary interactions do not accidentally activate the content action.

```mermaid
flowchart TD
    Render["Render 44px announcement strip"] --> Viewport{{"Viewport below md?"}}
    Viewport -->|"Yes"| Mobile["Content row is the tap target"]
    Mobile --> ActionMobile["CTA is focus-revealed"]
    Mobile --> ContentClick["onContentClick may run"]
    Viewport -->|"No"| Desktop["Inline CTA is visible"]
    Desktop --> ActionDesktop["CTA owns the interaction"]
    Desktop --> NoContentClick["Content-row handler does not run"]
    Render --> Trailing["Trailing adornment stays outside the tap target"]
```

### Layout Invariants

The announcement bar is intentionally not a stacked mobile banner. Its design contract is a single-line strip with compact text and a compact CTA. The component preserves this through `ANNOUNCEMENT_BAR_HEIGHT_CLASS`, truncation for string titles, responsive visibility for the action, and fixed spacing tokens. Consumers should treat the height, text scale, and compact layout as part of the component’s visual API rather than overriding them to create a different banner pattern.

## App Window Frame

`AppWindowFrame` provides decorative desktop application chrome for a product surface, especially on marketing pages or product demonstrations. It is a column layout with a title bar, a flexible body, and an optional footer. The three window dots are decorative and are not controls.

### Responsibilities

- Render a rounded, bordered application-window surface.
- Center a title between two equal visual dot groups so the title remains centered.
- Use the explicit `title` when supplied, or derive the title from the agent identity when `agent` is supplied.
- Apply the agent tint returned by `useAgentTint` to the outer window.
- Use `bg-ods-bg` for tinted agent windows and `bg-ods-card` when no tint is available.
- Let the body fill the remaining height in a column layout.
- Pin an optional footer below the body with a top border and background surface.
- Permit consumer-provided classes for the outer frame and scrolling body.

### Props

| Prop | Type | Required | Description |
| --- | --- | --- | --- |
| `title` | `string` | No | Centered title-bar text. Long titles wrap rather than ending in an ellipsis. |
| `children` | `ReactNode` | Yes | Main window body content. |
| `footer` | `ReactNode` | No | Status or action bar pinned below the body. |
| `agent` | `string \| null` | No | Agent slug used to obtain identity tint and fallback name. |
| `className` | `string` | No | Additional classes for the outer frame. |
| `bodyClassName` | `string` | No | Additional classes for the flexible body container. |

### Title and Tint Resolution

At render time, the component calls `useAgentTint(agent)` and `useAgentIdentityName(agent)`. The displayed title is selected with the following precedence:

1. Use the explicit `title` when it is defined.
2. Otherwise use the agent identity name.
3. If neither is available, render an empty center cell so the title-bar grid remains balanced.

When a tint is returned, it is applied as an inline style and the frame uses `bg-ods-bg`. Without a tint, it uses `bg-ods-card`. This keeps the window associated with an agent’s identity without making a color itself the identity label.

```mermaid
flowchart TD
    Input["Consumer supplies title, agent, and body"] --> Identity["Read agent tint and identity name"]
    Identity --> Explicit{{"Explicit title provided?"}}
    Explicit -->|"Yes"| UseTitle["Use explicit title"]
    Explicit -->|"No"| UseName["Use agent identity name"]
    UseTitle --> Frame["Render title bar, body, and optional footer"]
    UseName --> Frame
    Identity --> Tint{{"Agent tint available?"}}
    Tint -->|"Yes"| Tinted["Apply tint and agent background"]
    Tint -->|"No"| Card["Use card background"]
    Tinted --> Frame
    Card --> Frame
```

### Layout Behavior

The outer frame is `flex-col` with `overflow-hidden`, rounded corners, and a border. The title bar is a three-column grid: visible dots, a flexible title cell, and an invisible duplicate dot group. The duplicate group preserves visual centering even when the title length changes.

The body uses `min-h-0 flex-1 flex-col`, allowing it to fill the available frame height and support a consumer-controlled scrolling region. The footer is shrink-resistant and separated from the body by a border. Because the frame itself does not assign a fixed height, consumers should provide a height through a parent or `className` when the body needs a bounded scrolling area.

## Component Interaction Patterns

The three primitives can be used independently or composed by a consumer. A common product-surface arrangement is an app window containing an active analysis state, with an announcement bar used above or below the surface for contextual messaging. The module does not prescribe that composition, so consumers can use only the primitive that matches their interaction.

```mermaid
flowchart LR
    Surface["Product surface"] --> Frame["AppWindowFrame"]
    Frame --> Body["Body content"]
    Body --> Analysis["AnalyzingState when work is active"]
    Surface --> Banner["AnnouncementBarView for contextual message"]
    Banner --> Action["Consumer-owned CTA"]
    Banner --> Dismiss["Consumer-owned dismiss control"]
```

## Integration Guidance

### For Active Work

Use `AnalyzingState` when the system has accepted work and the user needs feedback that an agent or process is actively scanning or preparing a result. Supply a sentence that explains the subject of the work. Replace the state with the resulting content when useful output is available.

### For Announcements

Use `AnnouncementBarView` for a concise message that fits a single line. Provide an `actionBlock` for the primary action and an `endAdornment` for dismissal or secondary controls. If the entire announcement should be actionable on small screens, provide `onContentClick`; the component automatically limits that handler to the below-`md` mode.

### For Product Framing

Use `AppWindowFrame` when the window chrome is illustrative or presentational rather than an actual operating-system window. Provide `agent` when the surface belongs to a known agent so tint and identity naming remain consistent. Provide a bounded height when the body must scroll within the frame.

## Dependency and Ownership Boundaries

The module owns layout, accessibility semantics, responsive visibility, and visual composition. It does not own:

- Fetching or subscribing to analysis progress.
- Selecting announcement content or deciding whether an announcement is dismissed.
- Executing CTA actions or navigation.
- Managing app-window body data or scroll state.
- Defining agent identity data, tint values, or agent lifecycle.

The parent feature should own those concerns and pass the resulting view data and event callbacks into these props.

## Maintenance Notes

- Preserve the announcement bar’s 44-pixel, one-line design contract unless the owner-approved design changes.
- Keep decorative scanning rows and typing dots hidden from assistive technology; the status label is the semantic message.
- Avoid adding navigation or data-fetching logic to these presentational components.
- Keep mobile announcement actions keyboard reachable even though the row-wide interaction is the primary touch affordance.
- Preserve the invisible right-side dot group in `AppWindowFrame`; it is necessary for title centering.
- When changing agent presentation, verify both the fallback title and tint behavior so windows remain identified by agent name rather than color alone.
