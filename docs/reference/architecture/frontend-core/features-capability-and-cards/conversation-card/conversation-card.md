# Conversation Card

The Conversation Card is a reusable React presentation component in the OpenFrame frontend core library. It presents a compact conversation outcome as a request-and-response card: a requester explains what they need, a responder describes what was done, and an optional footer summarizes the reader's remaining responsibility.

The component also supports optional context, agent identity tinting, whole-card selection, responsive text-height reservations, and a loading skeleton that preserves the loaded card's layout. Its implementation is in [`conversation-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/conversation-card.tsx).

## Purpose And Scope

Conversation Card is intended for curated cards, carousels, and other feature surfaces that need to communicate an interaction without rendering a full chat transcript. It combines:

- A requester turn containing the requester's identity and quoted request.
- An optional context block describing the current state before the response.
- A responder turn containing the response identity, outcome, and completion mark.
- An optional footer describing the user's part in the result.
- An optional selection control for cards that represent selectable recommendations or examples.
- A loading representation that mirrors the loaded card's structure and reserved heights.

Conversation Card owns layout and interaction behavior. The surrounding feature owns data retrieval, request and response state, selection state, and any navigation or business action triggered by the card.

## Position In The Frontend Architecture

The module belongs to the frontend core package's feature and capability-card area. It is a leaf presentation component that assembles shared primitives rather than implementing a transport, persistence, or domain service.

```mermaid
flowchart TD
    Host["Feature host or card collection"] --> Card["Conversation Card"]
    Card --> Turn["Chat Turn"]
    Card --> Loading["Loading Region"]
    Card --> Controls["Button and Tag"]
    Card --> Identity["Agent Tint"]
    Card --> Interaction["Own Click Guard"]
    Turn --> Avatar["Speaker avatar and identity"]
    Loading --> Skeleton["Text and turn skeletons"]
```

The component depends on the following shared frontend primitives:

| Primitive | Role in Conversation Card |
| --- | --- |
| `ChatTurn` | Renders requester and responder identity rows, avatars, metadata, times, and loading forms. |
| `useAgentTint` | Supplies the CSS style that visually associates an answer with an agent identity. |
| `LoadingRegion` | Announces loading state and provides the loading card frame. |
| `InertWhileLoading` | Keeps the selection control visible while preventing interaction during loading. |
| `TextLineSkeleton` | Reserves the request, context, outcome, and footer text areas. |
| `Button` | Provides the accessible selection toggle. |
| `Tag` | Displays the footer value and its optional attention treatment. |
| `isOwnClick` | Distinguishes a card click from clicks on nested controls, links, portals, or text selection. |
| Generated sign icons | Provide the plus, check, and completed-outcome marks. |

## Component Model

The public API is organized around four data concepts: speakers, text parts, optional selection, and optional loading metadata.

```mermaid
classDiagram
    class ConversationCardProps {
        requester: ConversationCardSpeaker
        request: string
        responder: ConversationCardSpeaker
        outcome: string
        outcomeAside: ReactNode
        context: ContextPart
        footerLabel: string
        footerValue: string
        footerTone: default or attention
        agent: string or null
        selection: SelectionState
        lines: ConversationCardLines
        loading: boolean
    }
    class ConversationCardSpeaker {
        avatar: ReactNode
        name: string
        meta: string
        time: string
    }
    class ConversationCardLines {
        context: ConversationCardPartLines
        outcome: ConversationCardPartLines
    }
    class ConversationCardPartLines {
        phone: number
        wide: number
    }
    class SelectionState {
        pressed: boolean
        onToggle: function
    }
    ConversationCardProps --> ConversationCardSpeaker : requester and responder
    ConversationCardProps --> ConversationCardLines : optional height contract
    ConversationCardProps --> SelectionState : optional pick action
```

## Public Types

### Conversation Card Speaker

`ConversationCardSpeaker` describes the identity displayed above a request or outcome:

| Property | Type | Description |
| --- | --- | --- |
| `avatar` | `ReactNode` | Already-rendered avatar, agent mark, or other identity visual. |
| `name` | `string` | Display name for the speaker. |
| `meta` | `string` | Optional quieter descriptor below the name, such as a role or device. |
| `time` | `string` | Optional display time, such as `2:47 PM`. |

The card does not create or interpret avatars. The host supplies the rendered node, allowing human, device, and agent identities to share the same layout.

### Conversation Card Props

| Property | Type | Required | Behavior |
| --- | --- | --- | --- |
| `requester` | `ConversationCardSpeaker` | Yes | Identity of the person or entity that asked for help. |
| `request` | `string` | Yes | Quoted request text. It is visually clamped to two lines and exposes the complete text through a title. |
| `responder` | `ConversationCardSpeaker` | Yes | Identity of the person or agent that handled the request. |
| `outcome` | `string` | Yes | Description of what was done. |
| `outcomeAside` | `ReactNode` | No | Content placed beside the outcome text, for example an approval indicator or supporting detail. |
| `context` | `{ label: string; text: string }` | No | Current-state explanation between the request and the response. |
| `footerLabel` | `string` | No | Question or label for the user's remaining responsibility. |
| `footerValue` | `string` | No | Answer shown as a tag. The footer renders only when both label and value are truthy. |
| `footerTone` | `'default' \| 'attention'` | No | Uses the normal badge style or a warning style for a value needing human attention. |
| `agent` | `string \| null` | No | Agent slug passed to the agent identity tint hook. The card names the agent through the supplied responder identity rather than exposing a color name. |
| `selection` | `{ pressed: boolean; onToggle: () => void }` | No | Makes the card selectable and supplies its current state and toggle callback. |
| `lines` | `ConversationCardLines` | No | Sets minimum context and outcome heights for narrow and wide layouts. |
| `className` | `string` | No | Adds host-provided classes to the card frame. |
| `loading` | `boolean` | No | Requests the loading form when the component is not already inside a loading scope. |

### Conversation Card Lines

`ConversationCardPartLines` has two minimum line counts:

- `phone`: the count used below the `content-md` breakpoint.
- `wide`: the count used at and above the `content-md` breakpoint.

Both `context` and `outcome` default to four lines on a narrow card and three lines on a wide card. The text is not truncated to these counts. The values reserve a minimum height so cards in a row or carousel align their corresponding parts, while longer text can grow the card naturally.

## Rendered Structure

A loaded card follows this order:

1. **Card frame** — full-height bordered surface with rounded corners, internal spacing, and optional agent tint.
2. **Requester row** — requester `ChatTurn` and, when enabled, a selection toggle in a separate end column.
3. **Request text** — quoted request, limited to two visible lines.
4. **Context block** — optional label and current-state text separated from the request by a top border.
5. **Answer block** — responder `ChatTurn` in a nested bordered surface.
6. **Outcome row** — outcome text, optional aside, and a success check centered against the first text line.
7. **Footer row** — optional user responsibility label and tag.

```mermaid
flowchart TD
    Frame["Card frame"] --> Requester["Requester turn"]
    Requester --> Request["Quoted request"]
    Request --> ContextDecision{{"Context supplied?"}}
    ContextDecision -->|"Yes"| Context["Context label and text"]
    ContextDecision -->|"No"| Answer["Responder answer block"]
    Context --> Answer
    Answer --> Outcome["Outcome text and completion check"]
    Outcome --> FooterDecision{{"Footer label and value supplied?"}}
    FooterDecision -->|"Yes"| Footer["Responsibility label and tag"]
    FooterDecision -->|"No"| Finish["Card complete"]
    Footer --> Finish
```

## Selection Behavior

Passing `selection` changes the card from a passive presentation surface into a selectable card:

- The frame receives a pointer cursor, hover border treatment, and an accent border and ring when pressed.
- A single `Button` is rendered at the end of the requester row, so the control occupies layout space instead of overlaying the requester's name or time.
- The button uses `aria-pressed` and an accessible name derived from the request through `aria-labelledby`.
- An unpressed card displays a plus icon; a pressed card displays a check icon.
- A primary-button click on the card frame also toggles the card as a pointer convenience.
- The nested button stops propagation and invokes `onToggle` directly.
- Secondary clicks, text-selection gestures, nested controls, links, and portal-owned clicks do not toggle the card.

Keyboard and assistive-technology users should operate the rendered button. The whole-card click is intentionally an additional pointer affordance, not the only interaction path.

## Agent Identity Tinting

When `agent` is provided, the component calls `useAgentTint(agent)` and applies the returned style to the card frame. This creates a visual association with the answering agent without coupling the card to a hard-coded color or duplicating agent identity logic.

The responder's `avatar` and `name` remain the authoritative identity content. Tinting is supplementary presentation and should not be used as the only way to distinguish agents.

## Loading And Layout Stability

Conversation Card supports two loading entry points:

- `loading={true}` on the component.
- An enclosing loading scope, detected through `useLoadingScope()`.

The enclosing loading scope takes precedence because the component uses `useLoadingScope() || loadingProp`. When loading, the component returns `ConversationCardSkeleton` instead of the loaded card.

The skeleton intentionally mirrors the loaded structure:

- It uses the same card frame, requester row, answer block, and footer row.
- Request text reserves two heading-sized lines.
- Context and outcome skeletons use the same narrow and wide line counts as the eventual card.
- Context labels and footer labels can be drawn as real copy when the host already knows them.
- Speaker metadata and times are represented when the corresponding loaded speaker has them.
- The selection button is visible at its current pressed state but wrapped in `InertWhileLoading`.
- The completion check keeps its space while remaining invisible, preventing the outcome text from changing width between loading and loaded states.
- `LoadingRegion` announces the loading state only when `announce` is enabled. The card passes the default announcement behavior; an outer loading region can disable nested announcements when rendering a group.

```mermaid
sequenceDiagram
    participant Host as Card host
    participant Card as Conversation Card
    participant Scope as Loading scope
    participant Skeleton as Card skeleton
    participant Loaded as Loaded card

    Host->>Card: Render props and optional loading flag
    Card->>Scope: Read loading scope
    Scope-->>Card: Scoped loading state
    alt Loading is active
        Card->>Skeleton: Pass shape, labels, selection, and line counts
        Skeleton->>Skeleton: Reserve request, context, outcome, and footer space
        Skeleton-->>Host: Stable loading card
    else Loading is inactive
        Card->>Loaded: Render requester, context, answer, and footer
        Loaded-->>Host: Interactive conversation card
    end
```

## Responsive Text And Card Heights

The component uses CSS custom properties to communicate line counts to the shared utility class. The values are set inline on the context and outcome text, while the minimum-height class switches between narrow and wide variables at the `content-md` breakpoint.

This design has three important consequences:

1. A host can coordinate the heights of a curated row by passing the same line contract to every card.
2. The skeleton uses the same contract as the loaded content, reducing layout shift.
3. A sentence longer than the reservation is allowed to grow instead of being clipped.

The request is different: it always reserves two lines and uses a two-line clamp. This keeps the initial ask compact while allowing the full request to remain discoverable through the title attribute.

## Accessibility And Interaction Semantics

Conversation Card includes several accessibility-oriented decisions:

- The selection control is a real button with `type="button"`, `aria-pressed`, and a label relationship to the request text.
- The completed outcome icon is decorative and marked with `aria-hidden`.
- The loading card is announced through `LoadingRegion` using the label `Loading a conversation` by default.
- The skeleton's selection control is inert during loading rather than appearing actionable.
- Request text is quoted visually, making the distinction between the ask and the result clear.
- The request's full value is retained in a title even though the visual text is clamped.
- Selection does not depend solely on color: the control icon, pressed state, and accessible state communicate the selection.
- The `attention` footer tone uses a warning tag, but the footer value remains textual and visible.

Hosts should supply meaningful `name`, `meta`, `time`, and request values. They should also ensure that supplied avatar nodes have appropriate accessible behavior for the identity context in which the card is used.

## Rendering And State Flow

```mermaid
flowchart LR
    Props["Conversation Card props"] --> Tint["Resolve agent tint"]
    Props --> LoadingState["Resolve loading scope or prop"]
    LoadingState --> IsLoading{{"Loading?"}}
    IsLoading -->|"Yes"| LoadingForm["Render mirrored skeleton"]
    IsLoading -->|"No"| Frame["Render card frame"]
    Tint --> Frame
    Frame --> RequestTurn["Render requester and request"]
    RequestTurn --> OptionalContext["Render optional context"]
    OptionalContext --> ResponseTurn["Render responder and outcome"]
    ResponseTurn --> OptionalFooter["Render optional footer"]
    Frame --> SelectionCheck{{"Selection enabled?"}}
    SelectionCheck -->|"Yes"| Toggle["Button and guarded card click"]
    SelectionCheck -->|"No"| Static["Passive card"]
    Toggle --> Callback["Host onToggle callback"]
```

## Usage Pattern

A host supplies stable speaker objects and owns the selected state. The card does not fetch data or mutate a collection itself.

```tsx
<ConversationCard
  requester={{
    avatar: requesterAvatar,
    name: 'Office manager',
    meta: 'Winery',
    time: '2:47 PM',
  }}
  request="Can the new device be ready for the next shift?"
  responder={{
    avatar: agentAvatar,
    name: 'Mingo',
    meta: 'OpenFrame agent',
  }}
  outcome="The device was configured and is ready for the next shift."
  context={{
    label: 'Today',
    text: 'The device was waiting for its standard setup before the agent acted.',
  }}
  footerLabel="Your part"
  footerValue="Nothing"
  agent="mingo"
  selection={{
    pressed: selected,
    onToggle: () => setSelected(value => !value),
  }}
/>
```

The example demonstrates the component contract only. The host remains responsible for obtaining avatars, choosing identity copy, managing selected state, and deciding what a selected card means.

## Design Invariants

The implementation preserves the following invariants:

- The requester and responder are always present; context and footer are optional.
- The answer is visually separated as a command or completed-action block.
- The outcome completion mark remains aligned with the first outcome line.
- The selection control is in the requester row's layout, never painted over content.
- The loaded and loading forms share frame geometry and text-height contracts.
- A card can grow for long context or outcome text, but request text is clamped to two lines.
- Selection callbacks are invoked only for intentional primary interactions.
- Agent tint is derived from identity, not from a caller-provided color.

## Operational Guidance For Hosts

When integrating Conversation Card into a card row or carousel:

1. Pass the same `lines` contract to every card when visual alignment is important.
2. Pass context and footer shape information while loading so the skeleton has the same vertical sections as the loaded card.
3. Use `selection` only when the card represents a meaningful choice and provide a stable request for its accessible name.
4. Keep `outcomeAside` compact because it shares horizontal space with the outcome and completion mark.
5. Provide the responder's identity explicitly even when agent tint is used.
6. Let longer context and outcome text grow rather than relying on line counts as a truncation mechanism.
7. Prefer an outer loading region for a group of cards and suppress nested announcements when the host controls the announcement boundary.

## Source Reference

- [Conversation Card implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/conversation-card.tsx)
