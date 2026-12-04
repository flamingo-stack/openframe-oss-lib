# Features Command Conversation

## Overview

The Features Command Conversation module provides two reusable React components for presenting an operational request and its resolution in the OpenFrame frontend. The module combines a command-oriented presentation with a conversational, human-readable summary:

- `CommandBox` displays a command, optional title, copy affordance, action buttons, line limits, and loading placeholders.
- `ConversationCard` presents a requester turn, an optional context section, a responder turn containing the outcome, and an optional summary of the reader's part.

The module is part of the frontend component library published through `@flamingo-stack/openframe-frontend-core`. Its implementation is contained in:

- `openframe-frontend-core/src/components/features/command-box.tsx`
- `openframe-frontend-core/src/components/features/conversation-card.tsx`

The module does not execute commands or persist conversations. It supplies presentation, interaction callbacks, responsive layout behavior, and loading-state continuity to host features.

## Module Scope

| Component | Primary responsibility | Main integration boundary |
| --- | --- | --- |
| `CommandBox` | Show executable or informational command text with optional user actions | Host supplies the command and callback-driven actions such as copy or run |
| `ConversationCard` | Explain who asked, what happened, and what the reader must do | Host supplies speaker data, outcome text, optional context, and selection state |

The two components are complementary rather than coupled. A host can use `CommandBox` on its own for a technical command, or use `ConversationCard` to frame an operational result in a conversational workflow.

## Architecture Overview

```mermaid
flowchart LR
    Host["Host feature"] --> CommandBox["CommandBox"]
    Host --> ConversationCard["ConversationCard"]
    CommandBox --> CommandAction["CommandBoxAction callbacks"]
    CommandBox --> CommandText["Command text presentation"]
    CommandBox --> CommandLoading["CommandBox loading form"]
    ConversationCard --> RequestTurn["Requester turn"]
    ConversationCard --> ContextPart["Optional context"]
    ConversationCard --> OutcomeTurn["Responder outcome"]
    ConversationCard --> FooterPart["Optional reader responsibility"]
    ConversationCard --> CardLoading["ConversationCard loading form"]
    CommandBox --> SharedUi["Shared UI primitives"]
    ConversationCard --> SharedUi
```

### Shared Implementation Pattern

Both components follow the same high-level rendering strategy:

1. Accept strongly typed display data and callback props from the host.
2. Derive layout classes and responsive constraints inside the component.
3. Detect loading either from an explicit `loading` prop or from the shared loading scope where supported.
4. Render a structural skeleton that reserves the loaded component's space.
5. Keep callbacks and application state outside the component.

This keeps command execution, conversation retrieval, selection persistence, and domain-specific policy in the consuming feature rather than in the presentation layer.

## Command Box

### Purpose

`CommandBox` is a bordered command presentation surface. It renders command text in the code typography style and can optionally render a title, copy button, secondary action, and primary action.

The component is designed for commands that may be long, dynamically filled, or still being loaded. Its fixed-height mode avoids nested scrolling and allows a list of command boxes to remain aligned while command text changes.

### Public Types

#### `CommandBoxAction`

`CommandBoxAction` describes a button rendered by `CommandBox`:

- `label`: visible button text.
- `onClick`: callback invoked by the button.
- `variant`: optional action style: `accent`, `outline`, `transparent`, or `destructive`.
- `icon`: optional leading React node.
- `disabled`: optional disabled state.
- `loading`: optional button loading state.

#### `CommandBoxProps`

`CommandBoxProps` contains the command and presentation controls:

- `command`: command text to display.
- `title`: optional heading above the command frame.
- `primaryAction`: optional rightmost action.
- `secondaryAction`: optional action rendered before the primary action.
- `className`: additional container classes.
- `commandClassName`: additional command-text classes.
- `maxLines`: optional line clamp when fixed-height mode is not enabled. A value of `0` means unlimited.
- `visibleLines`: optional fixed number of code-text lines. Positive values enable fixed-height mode and take precedence over `maxLines`.
- `onCopy`: optional callback that enables the top-right copy icon button.
- `copyAriaLabel`: accessible label for the copy button, defaulting to `Copy command`.
- `loading`: explicit loading state.

### Rendering Behavior

The command box has three presentation layers:

1. **Title**: rendered only when `title` is supplied.
2. **Command frame**: a bordered, padded surface containing the command and optional copy control.
3. **Actions**: secondary action first, primary action second, stacked on narrow layouts and aligned to the end from the `content-md` breakpoint.

When `onCopy` is supplied, the command and copy control share a row. The command can shrink within that row, while the copy control remains in a dedicated slot. The `onCopy` callback receives no arguments; copying the complete command is the host's responsibility.

### Line Management

`CommandBox` supports two different length strategies:

- **Line clamping**: `maxLines` selects a static Tailwind class for values from 1 through 6. It limits visible text without changing the command value passed to the component.
- **Fixed-height preview**: `visibleLines` reserves a height based on the code typography line-height token. Longer content is presented through `FadePreview`, which supplies `Show all` and `Show less` controls. The component intentionally does not place a nested scroller inside the command frame.

Fixed-height mode is useful for live command templates because its expanded state is not reset when the command changes. The full command remains available to the host through the original `command` value and is not truncated for copy behavior.

### Loading Behavior

The command box renders `CommandBoxSkeleton` when either `loading` is true or the shared loading scope is active. The skeleton preserves the visible structure of the loaded state:

- The title remains real text when supplied.
- Action labels and icons remain real so the surrounding layout is representative.
- The command area becomes code-style line skeletons.
- Fixed-height mode reserves its command lines and toggle row.
- The copy slot is represented when `onCopy` is supplied.

The skeleton actions are inert. The loaded component owns the actual callbacks and disabled or loading behavior.

### Command Box Flow

```mermaid
flowchart TD
    Start["Host supplies command props"] --> LoadingCheck{{"Loading scope or loading prop?"}}
    LoadingCheck -->|"Yes"| Skeleton["Render command skeleton"]
    LoadingCheck -->|"No"| HeightCheck{{"Fixed visible lines?"}}
    HeightCheck -->|"Yes"| Fade["Render fixed-height FadePreview"]
    HeightCheck -->|"No"| ClampCheck{{"maxLines greater than zero?"}}
    ClampCheck -->|"Yes"| Clamp["Apply static line-clamp class"]
    ClampCheck -->|"No"| Full["Render unrestricted command text"]
    Fade --> Controls["Render copy and action controls"]
    Clamp --> Controls
    Full --> Controls
    Controls --> End["Host callbacks handle actions"]
    Skeleton --> End
```

## Conversation Card

### Purpose

`ConversationCard` turns an operational exchange into a structured card:

1. The requester identifies who asked and what they said.
2. An optional context block explains the current situation before the response.
3. The responder identifies who acted and what outcome was produced.
4. An optional footer summarizes the reader's responsibility.

The outcome is visually treated as a completed answer and includes a success check. The card can also be selectable, allowing a host to represent a chosen request or recommendation.

### Public Types

#### `ConversationCardPartLines`

`ConversationCardPartLines` defines minimum text lines at two responsive widths:

- `phone`: minimum lines below the `content-md` breakpoint.
- `wide`: minimum lines from the `content-md` breakpoint upward.

#### `ConversationCardLines`

`ConversationCardLines` optionally supplies line constraints for `context` and `outcome`. The default is four lines on a phone and three lines on a wide layout for each configured part.

#### `ConversationCardSpeaker`

`ConversationCardSpeaker` describes a speaker row:

- `avatar`: rendered avatar or agent mark.
- `name`: speaker name.
- `meta`: optional quieter metadata after the name.
- `time`: optional displayed time.

#### `ConversationCardProps`

The main card props are:

- `requester`, `request`: the asking speaker and quoted request.
- `responder`, `outcome`: the answering speaker and completed outcome.
- `outcomeAside`: optional content beside the outcome and before the completion check.
- `context`: optional label and status-quo text between the two turns.
- `footerLabel`, `footerValue`: optional summary of the user's part.
- `footerTone`: `default` or `attention`; attention uses the warning tag style.
- `agent`: optional agent slug used to obtain the agent tint.
- `selection`: optional `{ pressed, onToggle }` selection state.
- `lines`: optional responsive minimum line counts.
- `className`: additional card classes.
- `loading`: explicit loading state.

### Layout and Visual Semantics

The card is a full-height flex column. Its footer uses automatic top margin so cards in a row can keep the footer aligned even when their main content has different lengths.

The request is quoted and clamped to two lines. The context and outcome are not cut to their configured minimum; the minimum line count reserves a stable region, while longer content can grow the card. This allows cards in a row or carousel to align their corresponding sections without hiding the full explanation.

The responder's outcome is placed in a nested answer block. The success check is centered against the first outcome line, and `outcomeAside` can occupy space immediately before that check.

If `agent` is supplied, `useAgentTint` provides the card tint. The prop expresses the agent identity rather than a color, allowing the identity system to own the visual mapping.

### Selection Interaction

When `selection` is supplied:

- A dedicated toggle appears at the end of the requester row.
- The toggle uses `aria-pressed` and is named by the request through `aria-labelledby`.
- An unpressed card shows a plus icon; a pressed card shows a check icon.
- The card receives an accent border and ring while pressed.
- A primary left-click on the card can toggle selection, except when the click is part of text selection or targets a control, link, or external portal interaction.
- The dedicated button remains the explicit keyboard and assistive-technology control.

The component does not own the selected value. The host must update `selection.pressed` in response to `onToggle`.

### Loading Behavior

The card renders `ConversationCardSkeleton` when `loading` is true or the shared loading scope is active. The skeleton mirrors the structure and dimensions of the loaded card:

- `ChatTurn` supplies loading forms for both speaker rows.
- Request text reserves two `h3` lines.
- Context labels and footer labels are preserved as real copy when available.
- Context and outcome use the same responsive line counts as the loaded card.
- A selection toggle is displayed at its current state but is made inert while loading.
- The outcome check occupies its normal space but is invisible.
- `LoadingRegion` announces the loading state, with an `announce` option available for nested loading compositions.

This design minimizes layout movement when server data or an outer loading region resolves.

### Conversation Card Flow

```mermaid
flowchart TD
    CardStart["Host supplies conversation props"] --> CardLoading{{"Loading scope or loading prop?"}}
    CardLoading -->|"Yes"| CardSkeleton["Render structural card skeleton"]
    CardLoading -->|"No"| Tint["Resolve optional agent tint"]
    Tint --> Request["Render requester turn and quoted request"]
    Request --> ContextCheck{{"Context supplied?"}}
    ContextCheck -->|"Yes"| Context["Render context label and status quo"]
    ContextCheck -->|"No"| Outcome["Render responder and outcome"]
    Context --> Outcome
    Outcome --> SelectCheck{{"Selection supplied?"}}
    SelectCheck -->|"Yes"| Selectable["Render toggle and card click behavior"]
    SelectCheck -->|"No"| FooterCheck{{"Footer label and value supplied?"}}
    Selectable --> FooterCheck
    FooterCheck -->|"Yes"| Footer["Render reader responsibility tag"]
    FooterCheck -->|"No"| CardEnd["Return completed card"]
    Footer --> CardEnd
    CardSkeleton --> CardEnd
```

## Component Interaction Model

```mermaid
sequenceDiagram
    participant Host as "Host feature"
    participant CmdBox as "CommandBox"
    participant ConvCard as "ConversationCard"
    participant Reader as "User"
    Host->>CmdBox: Provide command and action callbacks
    CmdBox->>Reader: Render command and controls
    Reader->>CmdBox: Click copy or action
    CmdBox->>Host: Invoke supplied callback
    Host->>ConvCard: Provide request, speakers, and outcome
    ConvCard->>Reader: Render conversational result
    Reader->>ConvCard: Toggle selection when available
    ConvCard->>Host: Invoke onToggle
    Host->>ConvCard: Supply updated pressed state
```

## Integration Guidance

### Minimal Command Box

```tsx
<CommandBox
  title="Device Add Command"
  command={installCommand}
  onCopy={handleCopy}
  primaryAction={{
    label: 'Copy Command',
    onClick: handleCopy,
    variant: 'accent',
  }}
/>
```

The component does not infer how to copy or execute a command. `handleCopy` may use the Clipboard API, an application command service, or another host-owned mechanism.

### Fixed-Height Command List

```tsx
<CommandBox
  command={generatedCommand}
  visibleLines={4}
  onCopy={() => copy(generatedCommand)}
  secondaryAction={{
    label: 'Run on Current Machine',
    onClick: runCommand,
    variant: 'outline',
    loading: isRunning,
  }}
/>
```

Use `visibleLines` when several command boxes must align or when a command is edited live. Use `maxLines` when a simple clamp is sufficient and fixed-height alignment is not needed.

### Selectable Conversation Card

```tsx
<ConversationCard
  requester={{ avatar: requesterAvatar, name: 'Technician', time: '2:47 PM' }}
  request="Install the monitoring agent on this device"
  responder={{ avatar: agentAvatar, name: 'Mingo', meta: 'Automation agent' }}
  outcome="The monitoring agent was prepared for installation."
  footerLabel="Your part"
  footerValue="One tap"
  agent="mingo"
  selection={{ pressed: selected, onToggle: toggleSelected }}
/>
```

The host should keep `selected` in application state and pass the updated value back after `toggleSelected` completes.

## Accessibility and Interaction Considerations

- Use meaningful `CommandBox` action labels because action buttons expose those labels directly.
- Keep `copyAriaLabel` specific when a page contains multiple command boxes.
- The command copy button is a real button and is only present when `onCopy` is provided.
- Conversation selection exposes `aria-pressed` and associates the toggle with the request text.
- Loading controls are inert rather than interactive.
- Avoid placing interactive controls in `outcomeAside` unless their behavior is intentionally compatible with the surrounding card.
- The card's pointer convenience does not replace the dedicated selection button, which is the keyboard and assistive-technology path.

## Dependencies and Boundaries

The module composes shared frontend-core primitives rather than implementing those concerns itself:

- `Button` and button variants provide action and selection controls.
- `FadePreview` provides the expandable fixed-height command presentation.
- `TextLineSkeleton` and `LoadingRegion` provide loading continuity and announcements.
- `useLoadingScope` and `InertWhileLoading` coordinate nested loading states.
- `ChatTurn` renders speaker identity and turn-level loading forms.
- `useAgentTint` maps an agent identity to presentation tint.
- `Tag` renders the footer value.
- `isOwnClick` limits card-level pointer behavior to appropriate clicks.
- Generated icons provide copy, plus, check, and completion indicators.

These dependencies are presentation boundaries. Command execution, clipboard access, selection persistence, data fetching, authorization, and conversation storage remain responsibilities of the consuming application.

## Responsive and Layout Contracts

- `CommandBox` action buttons are full width on narrow layouts and become content-sized from `content-md` upward.
- `CommandBox` fixed-height calculations use the shared code typography line-height token rather than a hard-coded pixel height.
- `ConversationCard` uses separate phone and wide minimum line counts for context and outcome sections.
- `ConversationCard` keeps the request at two lines and permits context or outcome content to grow beyond its minimum.
- Both skeletons reuse the same layout constants and sizing assumptions as their loaded counterparts to reduce cumulative layout shift.

## Maintenance Notes

When extending this module:

1. Preserve the distinction between host-owned state and component-owned presentation.
2. Update the loaded and skeleton forms together whenever layout structure changes.
3. Keep static Tailwind class mappings static so build-time class extraction can discover them.
4. Preserve full command text even when the visual presentation is clamped or collapsed.
5. Maintain the selection button as the explicit accessible control even if card-level pointer convenience changes.
6. Verify responsive line counts and action layout at both narrow and `content-md` widths.

## Source Components

The module's source files are:

- `openframe-frontend-core/src/components/features/command-box.tsx`
- `openframe-frontend-core/src/components/features/conversation-card.tsx`
