# Chat Activity And Prompts

The Chat Activity And Prompts module is the presentation layer for work-in-progress activity, approvals, citations, suggestions, quick actions, assistant onboarding, and chat-state feedback in OpenFrame's frontend library. It is part of the `frontend-core` package under `src/components/chat` and is consumed by chat surfaces, assistant panels, embedded chat experiences, and pages that offer contextual questions.

The module is intentionally compositional. It does not own the chat transport or conversation reducer. Instead, it receives view data and callbacks, delegates chat opening and prompt dispatch to the assistant runtime or chat panel, and uses shared protocol types for playbooks, message parts, records, citations, and approval state.

## Module Scope

The module groups five related concerns:

- **Activity presentation**: expandable work rows, elapsed time, failure state, and assistant lifecycle receipts.
- **Approval presentation**: administrator and end-client approval cards, execution status, policy escalation, confirmation-name checks, and loading states.
- **Prompt discovery**: contextual question chips, assistant-aware ask surfaces, suggestions embedded in messages, and record selection.
- **Quick-action infrastructure**: reusable chips, rows, menus, walls, marquees, theming, icon resolution, and skeleton geometry.
- **Chat entry and orientation**: welcome content, onboarding steps, empty states, input-length feedback, citations, and inline record links.

## Architecture Overview

The module sits between chat protocol and shared UI primitives. Protocol data supplies the meaning of a message, tool call, playbook, source, or suggestion. Chat components turn that data into accessible interactive surfaces. Shared UI components provide buttons, tags, drawers, skeletons, menus, scrolling, and collapsible behavior.

```mermaid
flowchart TD
    Runtime["Assistant Runtime"] --> AskSurface["Assistant Ask Surface"]
    Protocol["Chat Protocol Data"] --> MessageSurfaces["Message And Activity Surfaces"]
    Host["Host Extensions And Callbacks"] --> Approval["Approval Batch Message"]
    Shared["Shared UI Primitives"] --> QuickActions["Quick Actions And Suggestions"]
    Shared --> Activity["Activity Rows"]
    Shared --> Approval
    AskSurface --> PromptChips["Prompt Chips"]
    PromptChips --> ChatOpen["Open Chat And Send Prompt"]
    MessageSurfaces --> ChatThread["Chat Thread"]
    Approval --> ToolExecution["Tool Execution Feedback"]
```

### Runtime Boundary

`AssistantAskPrompts` is the runtime-aware entry point. It reads assistant availability, identity, icon, source, topic, prompt selection, loading state, and analytics behavior through `AssistantRuntimeContext` and `useAskSurface`. The lower-level `AskPrompts` and `AskCard` components remain usable when a host already owns that data.

### Protocol Boundary

The module consumes protocol-level structures such as `ChatSuggestionsPart`, `ChatSourcePart`, `ChatPart`, `PlaybookChip`, `PlaybookRequest`, approval batch data, and pending tool-call data. The components do not reinterpret transport events; they map them to visual states and invoke host callbacks when a person selects an action.

### Shared UI Boundary

The visual language is implemented with shared primitives such as `Button`, `Tag`, `StatusLine`, `Drawer`, `ActionsMenu`, `LoadingItems`, `UnifiedSkeleton`, `MarqueeWall`, and `useCollapsible`. This keeps loading geometry, keyboard behavior, responsive menus, and visual tokens consistent across chat surfaces.

## Functional Areas

### Activity And Lifecycle Feedback

`ActivityRowProps` describes the canonical line of work in a chat thread. A row can be `running`, `done`, or `failed`, with an optional icon, note, start time, end time, and expandable detail content. While running, the row displays an animated live indicator and uses `useElapsed` to show elapsed time. Completed rows use the supplied icon, and failed rows use an error icon.

`ActivityDisclosureProps` supplies the shared disclosure behavior. Rows without children render as plain text with no false affordance. Rows with children render a button with `aria-expanded`, rotate the chevron when open, and place the detail below a left rail. Collapsed content is marked inert so it is not keyboard reachable or announced while closed. `ACTIVITY_DETAIL_CLASS` provides the standard raised, borderless detail surface.

`AiAssistantInfoProps` is the common lifecycle receipt shell. It supports a framed icon or an overriding leading node, a title, optional body copy, and an optional timestamp. The title truncates to protect the timestamp, while the body wraps so lifecycle explanations remain available on narrow screens. Event-specific message components can therefore share one consistent shell without duplicating layout rules.

### Approval And Tool Execution

`ApprovalBatchMessageProps` is the main approval surface. It supports two viewer variants:

- **Admin**: renders tool rows, command summaries, expandable arguments and results, policy-review rows, escalation alerts, execution icons, explanatory notices, input editors, confirmation fields, and footer actions.
- **Client**: renders only server-provided explanations or titles and the approval status/actions. Commands, scripts, arguments, results, and execution details are intentionally omitted.

The component handles the complete visual lifecycle:

```mermaid
stateDiagram-v2
    [*] --> Pending
    Pending --> Approving: "Approve selected"
    Pending --> Rejected: "Reject selected"
    Approving --> Approved: "Server confirms"
    Approving --> Failed: "Execution fails"
    Approving --> Unknown: "Outcome is unknown"
    Approved --> [*]
    Rejected --> [*]
    Failed --> [*]
    Unknown --> [*]
```

`ApprovalStatusTagProps` and `ApprovalFootStatus` centralize status wording and accessibility. Pending approvals say “Waiting for you”; approved approvals can include the resolver and standing-rule scope; cancelled, rejected, failed, and unknown outcomes use distinct tones. The footer is a single live region with atomic updates so a screen reader receives the status and notices as one meaningful change.

`ApprovalConfirmationFieldProps` supports destructive operations that require a typed name. `confirmationNamesOf` extracts server-provided acceptable names, `isNameConfirmed` performs the exact trimmed and case-sensitive check, and `confirmationOption` returns the confirmation value to include in approval options. The field is deliberately separate from ordinary tool arguments so the confirmation requirement is visible and not mistaken for model-generated input.

Approval rows also integrate with host extensions. A host can provide a command summary, details renderer, and approval input editor for a recognized tool. If no host renderer applies, the component falls back to generic argument and result blocks. Policy escalation is displayed independently from execution status so a warning remains visible even when execution has not started or its outcome is uncertain.

### Contextual Questions And Ask Surfaces

`AskPrompt` is the data shape for a question offered by a page. Its label is displayed to the person, while its optional prompt and playbook determine what is sent. `sentByChip` performs that label-to-request mapping.

`AskPromptsProps` renders an assistant launcher followed by fixed prompt slots. On narrow layouts, the launcher and chips form one horizontally scrollable row. At the content medium breakpoint, chips stack vertically. Loading preserves the same slot count and positions by rendering skeleton chips; an empty loaded prompt list renders nothing.

`AskCardProps` provides the card variant for FAQ-like surfaces. It combines assistant identity, title, description, fixed question slots, and a launcher. `AssistantAskPromptsProps` adds runtime wiring and page-topic behavior:

1. Resolve the assistant from `AssistantRuntimeContext`.
2. Resolve the surface topic from the explicit topic or page topic.
3. Ask `useAskSurface` for prompts, loading state, exclusions, and reporting.
4. Return nothing when no assistant is available.
5. Render either a row or card while preserving slot geometry during loading.
6. Provide the selected prompt to the runtime opener and report the selection.

The `exclude` contract prevents multiple ask surfaces on one page from offering the same question. A `null` exclusion value allows the host to defer selection until another surface is ready.

### Suggestions And Quick Actions

`SuggestionsDisplayProps` renders a message `data-suggestions` part. Each group has a caption and sentence-form chips; picking a chip sends its prompt and optional playbook to the supplied callback or the surrounding chat panel. An optional note appears beneath the groups.

Quick actions share a declarative data model and a single rendering path:

- `QuickActionChip` describes identity, label, icon, theme, lozenge, selection, and callbacks.
- `QuickActionChipButtonProps` renders an interactive chip or a decorative tag.
- `QuickActionChipFromData` maps data to the button and fills missing values from wall-level defaults.
- `QuickActionIconSpec` supports pre-rendered nodes, configured icons, agent marks, theme-specific URLs, and configured colors.
- `QuickActionThemeSpec` supplies an accent and optional classification lozenge.
- `QuickActionChipSkeletonProps` preserves the loaded chip's icon, lozenge, size, and label geometry.

`QuickActionChipButton` supports primary, outline, question, selected, large, default, and compact forms. Question chips retain sentence case and can shrink within narrow columns; task chips generally remain one line. Loading is controlled by either the explicit `loading` prop or the shared loading scope.

`QuickActionRowProps` is the composer-adjacent row. It scrolls sideways without wrapping, shows edge fades while content continues, converts vertical mouse-wheel movement into horizontal scrolling when appropriate, and pins an “All” control at the right. The “All” control opens a desktop menu or a mobile bottom drawer. Selection callbacks and hover callbacks are preserved in both forms.

`QuickActionWallProps` is the shared wall engine for static and animated collections. It can render a single track or a brick stack of independently scrolling rows. It pads short collections with stable repeated IDs so a marquee still overflows its container, measures the narrowest interactive chip for adaptive padding, caps built-in agent walls at two rows, and keeps one gap value across chips, clone seams, and row stacks. Loading renders chip-shaped skeletons and disables animation until real content arrives.

`QuickActionMarqueeProps` is the single-row convenience wrapper around `QuickActionWall`. It adds direction, speed, hover pause, optional selection, minimum chip padding, and synchronization for paired tracks.

`QuickActionSetProps` adds a page-topic label and optional reserved height around a quick-action row. `MingoQuickActionWallProps` adapts `MingoQuickAction` objects to that set so the new-chat welcome and an external composer can render identical actions.

### Welcome And Onboarding

`MingoWelcomeProps` defines the new-chat empty state: assistant mark, greeting, subtitle, suggestions, quick actions, loading states, and optional action cards. It divides actions into two surfaces. A limited set is explained below the greeting, while the remaining actions appear above the composer and remain available through “All”. If cards are supplied, they replace the initial explained actions and can be displayed in a vertical marquee.

`MingoSuggestionsProps` renders suggestions either as a responsive grid or as a three-row vertical marquee. `MingoSuggestionRowProps` keeps each row's two-line geometry stable between loading and loaded states. This prevents the composer and greeting from moving when data arrives.

`OnboardingCarouselProps` and `OnboardingCarouselStep` implement a keyboard-accessible, non-skippable introduction. The carousel supports arrow-key navigation, dot navigation, previous and next controls, a completion action on the last step, and inert hidden slides. The current step is announced through a polite live region while non-current slides are hidden from assistive technology.

### Chat-State Utilities And Inline Content

`ChatInputLengthNoteProps` displays a trimmed draft length once it exceeds 90 percent of the configured maximum. It changes the count styling when over the limit and announces the blocking message through a status region. `showsLengthNote` exposes the threshold logic for callers and tests.

`ChatListEmptyStateProps` provides the shared empty state for chat rails and archive lists. Its default and compact densities adjust icon size, spacing, padding, and panel text tokens while retaining centered layout.

`InlineChipAnchor` documents how `InlineChip` divides linkable content and a trailing action. Inline chips preserve the surrounding text's typography, wrap across lines, break long names safely, and keep the trailing action attached to the final characters. The loading form delegates to the shared tag skeleton.

`MessageCitations` is the per-message citation context. `useMessageCitations` stabilizes source identities and citation numbers across streaming deltas. `useMessageSourceOf` resolves the source associated with a record link, while `useMessageSourceOfNumber` resolves a numbered citation. This lets markdown links, record chips, and entity cards interpret citations without rebuilding the message link renderer for every token.

`RecordItemsOf` and `HubRecordItems` connect playbook record search to context item lists. Offered records are shown before a query is entered; searched records come from `usePlaybookRecords`. The component preserves existing rows while a field is loading, marks the list busy when appropriate, supports pagination, and displays “Nothing found” only after the search result is genuinely empty.

## Interaction Flows

### Selecting A Contextual Question

```mermaid
sequenceDiagram
    participant Person
    participant Chip as "Question Chip"
    participant Ask as "Ask Surface"
    participant Runtime as "Assistant Runtime"
    participant Chat as "Chat Panel"

    Person->>Chip: Select question
    Chip->>Ask: Build prompt and playbook
    Ask->>Runtime: Open assistant with request
    Runtime->>Chat: Open panel and send prompt
    Ask->>Runtime: Report selected prompt
    Chat-->>Person: Show conversation
```

### Approving A Tool Batch

```mermaid
sequenceDiagram
    participant Person
    participant Card as "Approval Batch"
    participant Host as "Host Extension"
    participant Backend as "Approval Backend"

    Person->>Card: Expand tool row
    Card->>Host: Request summary or details
    Host-->>Card: Render host-specific view
    Person->>Card: Provide confirmation or editor input
    Person->>Card: Select Approve or Reject
    Card->>Backend: Submit approval options
    Backend-->>Card: Return status and execution state
    Card-->>Person: Announce result in status region
```

## Accessibility And Responsive Behavior

The module treats accessibility as part of component behavior rather than a host responsibility.

- Expandable content exposes `aria-expanded` and uses inert collapsed containers.
- Live approval status is atomic and mounted from the initial render.
- Running activity uses a textual accessible label, while elapsed time is hidden from screen readers because it changes every second.
- Quick-action rows remain keyboard scrollable and keep focused chips clear of edge fades.
- Desktop “All” menus become bottom drawers on smaller screens.
- Loading skeletons preserve the dimensions of the eventual content to avoid layout shifts.
- Carousel slides that are not current are both hidden and inert.
- Inline chips wrap rather than truncate, supporting reflow at narrow widths.
- Client approval views omit operational details that are intended only for administrators.

## Loading And Layout Stability

Most components use a shared loading scope in addition to local loading props. This allows a host to place a whole surface into a loading state without threading a flag through every child. Loading forms are designed to match loaded geometry:

- Ask surfaces reserve a fixed number of chip slots.
- Quick-action rows reserve four compact chip slots.
- Walls reserve a configured number of skeleton chips and suppress animation until data exists.
- Suggestion rows preserve their two-line height.
- Welcome content reserves the greeting and suggestion space.
- Approval cards render either an admin frame or a client card matching the eventual variant.

This is important for chat because prompt data, assistant identity, tool execution state, and message deltas can arrive independently.

## Data And Dependency Relationships

The module depends directly on adjacent frontend-core areas rather than backend services. The most important relationships are:

| Dependency area | Role in Chat Activity And Prompts |
|---|---|
| Chat protocol | Defines message parts, playbooks, source records, citation IDs, and quick-action data. |
| Assistant runtime context | Supplies assistant identity, availability, source, opener, and prompt-surface coordination. |
| Chat panel context | Provides the fallback prompt sender for message suggestions. |
| Page topics context | Supplies page topic selection and topic stamps for ask surfaces and quick actions. |
| Shared UI components | Supplies buttons, tags, drawers, menus, status lines, skeletons, scrolling, and loading scopes. |
| Chat host extensions | Supplies tool summaries, detail renderers, and approval input editors. |
| Icon and platform components | Resolve agent marks, configured icons, tool icons, and platform-specific visuals. |

The module does not publish a separate backend API. It is shipped as part of the frontend library artifact `@flamingo-stack/openframe-frontend-core` version `0.0.108`.

## Component Selection Guide

| Need | Use |
|---|---|
| Show one unit of assistant work | `ActivityRow` with optional detail children |
| Show a lifecycle receipt | `AiAssistantInfo` |
| Gate one or more tool calls | `ApprovalBatchMessage` |
| Require typed confirmation | `ApprovalConfirmationField` |
| Offer page-specific questions with runtime wiring | `AssistantAskPrompts` |
| Render already-selected questions | `AskPrompts` or `AskCard` |
| Render suggestions from a message part | `SuggestionsDisplay` |
| Render one reusable action | `QuickActionChipButton` |
| Render composer actions in one line | `QuickActionRow` |
| Render a static or animated collection | `QuickActionWall` or `QuickActionMarquee` |
| Render Mingo's empty-chat actions | `MingoWelcome` |
| Render a centered empty chat list | `ChatListEmptyState` |
| Associate message citations with links and cards | `MessageCitationsProvider` and citation hooks |
| Search playbook records for a context picker | `HubRecordItems` |

## Maintenance Notes

Keep prompt dispatch and approval submission in callbacks supplied by the host or runtime. These components should remain presentation-oriented and should not introduce a second transport path.

When adding a quick-action capability, update the declarative `QuickActionChip` shape, the `QuickActionChipFromData` mapper, and the loading form together. When adding an approval status, update the status tag, live-region wording, execution icon rules, and both admin and client variants.

Preserve fixed-slot loading behavior when changing labels, chip sizes, suggestion counts, or welcome layout. Streaming chat makes layout movement especially disruptive because the user may be reading or typing while content arrives.

For cross-module behavior, consult the corresponding chat protocol, chat engine and transport, chat message and body, and chat main UI documentation when those modules are documented. This module should remain focused on activity, prompts, actions, and the supporting presentation primitives described here.
