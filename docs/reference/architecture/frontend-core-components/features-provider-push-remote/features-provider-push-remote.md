# Features Provider Push Remote

## Purpose

The Features Provider Push Remote module is a collection of reusable React and TypeScript contracts for three related frontend experiences in OpenFrame:

- Provider sign-in actions for Microsoft, Google, Slack, GitHub, and Apple.
- Push-button selection controls for choosing one or more backend-provided options.
- Remote support sessions, including consent, session status, chat, recording controls, viewers, fullscreen desktop access, and terminal dialogs.

The module is part of the `openframe-frontend-core` library published by OpenFrame OSS Library. It is intentionally presentation-focused: host applications own authentication, device connections, session transport, API calls, persistence, and navigation, then provide callbacks and state through the exported props.

## Scope And Responsibilities

The module follows a controlled-component design. Components render the state supplied by their host and report user intent through callbacks.

| Area | Responsibilities | Host-owned responsibilities |
| --- | --- | --- |
| Provider buttons | Provider-specific labels, icons, disabled states, and sign-in loading behavior | Starting authentication and handling the result |
| Push selector | Selection, server-side search, lazy paging, sections, validation feedback, and loading skeletons | Fetching options, maintaining query state, and persisting selections |
| Remote access consent | Explaining access, recording, organization identity, and approval state | Sending the approval or denial decision |
| Technician session surfaces | Session summary, chat, viewers, elapsed time, and window controls | Session lifecycle, message transport, window dragging, and end-session operations |
| Remote desktop | Device chrome, display switching, fullscreen layout, and chat placement | Screen streaming, device input, settings, and action-menu contents |
| Recording surfaces | Status, expiry, event navigation, retention, and ticket-assignment dialogs | Recording APIs, playback, storage accounting, and ticket operations |

## Architecture Overview

The module is organized around three presentation families. Provider actions and option selection are independent controls. Remote-session components share common types and visual primitives, then compose into either an end-user session block or a technician remote-desktop view.

```mermaid
flowchart LR
    Host["Host Application"] --> Provider["Provider Actions"]
    Host --> Selector["Push Button Selector"]
    Host --> Session["Remote Session Surfaces"]

    Provider --> AuthCallback["Authentication Callback"]
    Selector --> SelectionCallback["Selection Callback"]

    Session --> Consent["Access Consent"]
    Session --> Block["Session Block"]
    Session --> Desktop["Remote Desktop View"]
    Session --> Recording["Recording And Retention"]

    Block --> Chat["Session Chat"]
    Block --> Viewers["Viewer Presence"]
    Desktop --> DesktopChat["Desktop Chat"]
    Desktop --> Stream["Host-Owned Screen Stream"]
    Recording --> Events["Timeline Events"]
    Recording --> Keep["Keep And Release"]
```

## Component Families

### Provider Actions

There are two provider-button contracts in the supplied source:

- `openframe-frontend-core/src/components/features/provider-button.tsx` exports `ProviderButtonProps` for a feature-level sign-in button. It maps a provider to a display label and lazily loaded icon, prevents event bubbling, ignores duplicate clicks, and displays `Signing in...` while its internal or external loading state is active.
- `openframe-frontend-core/src/components/provider-button.tsx` exports another `ProviderButtonProps` for the broader component surface. It wraps the shared `Button`, supplies a provider-specific fallback label, and preserves normal button attributes through `forwardRef`.

The feature-level contract is behavior-rich and owns an internal loading fallback. The root-level contract is a thinner styling and labeling adapter intended for callers that already manage the button action state.

### Push Button Selection

`PushButtonSelector` is a generic controlled selector whose IDs may be strings or numbers. Its supporting contracts are:

- `SelectableOption`: option identity, display text, optional description, icon, color, section, and disabled metadata.
- `SectionDefinition`: section identity, label, icon, and description.
- `PushButtonSelectorSearch`: controlled search text and change callback. Search is explicitly server-side; the selector does not filter a prefetched array.
- `PushButtonSelectorLazyLoad`: fixed-height scrolling, an `IntersectionObserver` sentinel, and a callback for fetching the next page.

The selector supports single or multiple selection. It filters selected IDs against loaded options while preserving IDs during an initial empty load, allowing a host to hydrate selections before the first page arrives. Disabled options cannot be newly selected, but an already-selected option can still be removed if it later becomes disabled.

Loading and error behavior has two modes:

1. Without search or lazy loading, the historical whole-component skeleton or error replacement is retained.
2. With search or lazy loading, the outer frame remains stable while only the viewport content changes. This prevents focus loss and layout jumps during debounced searches and page fetches.

The selector also provides section grouping, empty content, footer content, selection summaries, option-count skeletons, disabled-option tooltips, and required-selection feedback.

### Remote Session Domain Types

The shared types in `remote-session/types.ts` define the protocol expected by the visual components:

- `RemoteSessionParty` identifies the organization, optional organization site, and optional technician identity.
- `RemoteAccessDecision` is either `APPROVED` or `DENIED`.
- `RemoteSessionChatMessage` carries an ID, author kind, text, timestamp, and optional display name.
- `RemoteSessionDialogVariant` distinguishes end confirmation, an ended session, and a lost connection.
- `RemoteSessionViewer` identifies participants and marks the host and signed-in viewer.
- `RemoteSessionStatus` is `live`, `processing`, or `failed`.
- `RemoteSessionKeepReason` describes why a recording is retained.
- `RemoteSessionEvent` places a title and optional detail at a millisecond offset in a recording.
- `RemoteSessionDragHandlers` exposes pointer handlers for hosts implementing draggable desktop windows.

## Remote Session User Flow

The end-user flow begins with a consent card, continues into a compact session block with chat and status, and ends with either an explicit end confirmation or a terminal notice. The same shared party, message, viewer, and status types support each state.

```mermaid
flowchart TD
    Request["Remote Access Request"] --> Decision{{"User Decision"}}
    Decision -->|"Decline"| Denied["Send DENIED"]
    Decision -->|"Allow Access"| Approved["Send APPROVED"]
    Approved --> Active["Active Session"]
    Active --> Summary["Session Summary"]
    Active --> SessionChat["Session Chat"]
    Active --> EndConfirm["End Session Confirmation"]
    Active --> Lost["Connection Lost"]
    EndConfirm --> Ended["Session Ended"]
    Lost --> Closed["Close Notice"]
    Denied --> Closed
    Ended --> Closed
```

### Access Request Card

`RemoteAccessRequestCard` presents the organization identity, optional organization website, access capabilities, recording notice, and the two decisions. It only exposes an organization-site action when the supplied URL begins with `https://`. While a decision is pending, both actions are disabled and only the active decision shows loading. A decision error replaces the normal instruction that the end user can end the session at any time.

### Session Block And Summary

`RemoteSessionBlockFrameProps` describes the fixed-width session block frame. The frame is 440 pixels wide, optionally expands to a 680-pixel height, forwards a ref for host window sizing, and always includes a hide bar.

`RemoteSessionSummary` displays:

- The technician avatar when a technician is known, otherwise the organization logo.
- Connection duration and organization name.
- Recording state and current viewers.
- Open Chat and End Session actions.
- Optional pointer handlers for dragging the desktop window.

`RemoteSessionMinimizedChip` is the collapsed representation. It keeps the technician avatar or organization logo visible and invokes `onExpand` when selected.

### Session Chat

`RemoteSessionChatPanel` owns the visual chat surface but not the draft or transport. The host supplies the draft, readiness, messages, and send callback. The panel trims text before sending, clears the draft after invoking the callback, disables the composer while disconnected, and scrolls to the newest message whenever the message list changes.

System messages are shown as centered notices. Technician messages include a technician avatar and accent-colored name; user messages are labeled `User`. The panel shares the End Session action with the summary and supports the same drag handlers.

### Presence And Shared Session Parts

`RemoteSessionScope` pins the desktop typography and spacing scale for the fixed-size remote-session windows and identifies the OpenFrame-branded surface. `RemoteSessionOrgLogo` renders a supplied organization logo or an OpenFrame fallback mark. `RemoteSessionRecordingTag` and `RemoteSessionStatusRow` combine recording state with viewer presence.

`RemoteSessionViewers` orders the host first, shows a bounded avatar stack, summarizes overflow with `+N`, and exposes a dropdown containing all viewers. The host receives an accent ring, and the signed-in user is labeled `(you)`.

`formatRemoteSessionElapsed` formats non-negative durations as `m:ss` or `h:mm:ss`. `useRemoteSessionTimer` updates that value every second from an ISO `startedAt` timestamp.

### Terminal Dialogs

`RemoteSessionDialog` has three explicit variants:

- `end-confirm`: warns that the technician loses access immediately and exposes Cancel and End Session.
- `session-ended`: names the organization and reports that it disconnected.
- `connection-lost`: names the organization and reports the lost connection.

The dialog component does not initiate lifecycle operations itself; it invokes the callbacks supplied by its host.

## Remote Desktop Flow

`RemoteDesktopView` is the host-owned shell around a live remote screen. Its `screen` prop is a React node so the host can attach a canvas, stream, connection state, and input handling without the view knowing the transport.

```mermaid
flowchart LR
    Device["Device Session"] --> View["Remote Desktop View"]
    View --> Controls["Device Controls"]
    View --> Display["Display Switcher"]
    View --> Screen["Host-Owned Screen"]
    View --> ChatPanel["Optional Chat Panel"]
    View --> Dialogs["Host-Owned Dialogs"]
    View --> Fullscreen{{"Fullscreen?"}}
    Fullscreen -->|"No"| Side["Chat Beside Screen"]
    Fullscreen -->|"Yes"| Overlay["Chat Overlay And Toolbar"]
```

### Desktop Header

The non-fullscreen header shows the device name, customer name, optional display selector, chat toggle, actions menu, settings, and fullscreen control. Missing organization names render as `Unknown Customer`. A narrow layout hides the chat words while retaining the icon and accessible label.

The loading state preserves the header shape with text and button skeletons, then renders an empty black screen. The host's screen, chat, and child dialogs are not rendered while loading.

### Fullscreen Toolbar

`RemoteDesktopFullscreenToolbar` renders an overlay toolbar inside the fullscreen container. It includes the device name, display switcher, chat toggle, actions menu, exit-fullscreen action, settings action, and a dimmed OpenFrame mark. The toolbar receives menu groups from the host and does not invent device actions.

A key layout guarantee is DOM stability. The screen wrapper remains in the tree when fullscreen changes, preventing a connected canvas or stream from being remounted. The chat also remains one logical child and changes from a side panel to an overlay through its variant.

### Technician Desktop Chat

`RemoteDesktopChatPanel` is the technician-side chat used beside the remote screen or as a fullscreen overlay. It filters system notices, renders a ten-row loading skeleton when history is being fetched, keeps the newest message visible, and delegates sending to an asynchronous callback. A `false` result from `onSend` is expected to leave the draft in the input.

`RemoteDesktopChatMessageRow` keeps the same structure in loaded and loading states. It renders technician avatars, author names, viewer-local timestamps, and whitespace-preserving message bodies. Its timestamp uses hydration suppression because the viewer's time zone is unavailable during server rendering.

## Recording And Retention

### Status And Storage

`RemoteSessionStatusTag` maps lifecycle states to presentation:

| Status | Label | Visual treatment |
| --- | --- | --- |
| `live` | Live | Critical tag with a pulsing dot, disabled when reduced motion is preferred |
| `processing` | Processing | Warning tag |
| `failed` | Failed | Error tag |

`RemoteSessionExpiry` renders one of four explicit states: no expiry, expired, kept, or scheduled. Kept recordings show the keeper and reason; scheduled recordings may also show remaining time.

`RemoteSessionStorageAlert` warns when recording capacity is full. The device scope explains that new sessions are not recorded and may include total capacity. The session scope explicitly states that the current session is not being recorded.

### Events And Timeline

`formatRemoteSessionOffset` converts a recording offset into `mm:ss` or `h:mm:ss`, clamping negative offsets to zero. `RemoteSessionEventList` displays event time, title, detail, and active state, and calls `onSelect` to seek the player. `RemoteSessionTimelineMarkers` positions event buttons proportionally across a non-zero recording duration and pins events beyond the duration to the end.

### Keep And Release

`KeepRecordingModal` requires a retention reason. The `OTHER` reason additionally requires a trimmed description, capped at 500 characters. Confirmation returns a `KeepRecordingSelection` with a nullable description and prevents closing while the operation is pending.

Supported reasons are:

- Client dispute
- Internal review
- Legal or compliance request
- Other

`ReleaseKeepingModal` explains who placed the keep, when it was placed, associated tickets, and the expiry date after release. It explicitly communicates that release does not delete the recording immediately and can describe a three-day grace period when the original due date has passed.

### Ticket Association

`AssignTicketModal` supports selecting multiple tickets through an autocomplete. Search can be server-side, in which case client filtering is disabled and the host refreshes the options. The modal caches selected ticket titles so selections remain readable when a new search result set no longer contains those tickets.

`UnassignTicketModal` confirms removal of a recording-to-ticket link without modifying the ticket itself. Both ticket modals reset their selections when opened and prevent closing during pending mutations.

## State And Accessibility Guarantees

The supplied components consistently expose predictable state behavior:

- Async actions disable duplicate submissions and show loading on the action in flight.
- Loading regions use announcements and skeletons that preserve the loaded layout where focus or scroll stability matters.
- Buttons provide accessible labels for icon-only controls such as settings, display switching, fullscreen, and opening an organization website.
- Disabled selector options explain their reason through a tooltip when one is supplied.
- Viewer stacks expose a complete accessible list label rather than only the visible avatar count.
- Reduced-motion users receive a static live-session indicator.
- Remote organization websites are restricted to HTTPS before an open-site callback is offered.
- Session timestamps are formatted for the viewer, while recording offsets are deterministic and independent of locale.

## Integration Guidance

A host integrating this module should:

1. Keep authentication, session transport, recording APIs, and device streaming outside the presentation components.
2. Treat every callback as an intent boundary and keep server mutations in the host layer.
3. Use stable callbacks for lazy selector paging so the `IntersectionObserver` is not needlessly recreated.
4. Keep selected IDs available while options are loading, then allow the selector to validate them once options arrive.
5. Pass the matching `side` or `overlay` variant to the remote desktop chat depending on fullscreen state.
6. Preserve the `screen` node and the chat node across fullscreen transitions.
7. Provide explicit pending and error states for consent, session termination, recording retention, and ticket operations.

## Exported Core Components

The module's documented core component contracts are:

- `ProviderButtonProps` from the feature provider button.
- `PushButtonSelectorLazyLoad`, `PushButtonSelectorSearch`, `SectionDefinition`, and `SelectableOption`.
- `RemoteAccessRequestCardProps`.
- `RemoteDesktopChatMessageRowProps`, `RemoteDesktopChatPanelProps`, and `RemoteDesktopChatTechnician`.
- `RemoteDesktopFullscreenToolbarProps` and `RemoteDesktopViewProps`.
- `RemoteSessionBlockFrameProps`, `RemoteSessionChatPanelProps`, `RemoteSessionDialogProps`, `RemoteSessionEventListProps`, `KeepRecordingModalProps`, `KeepRecordingSelection`, `RemoteSessionOrgLogoProps`, `RemoteSessionScopeProps`, `RemoteSessionStatusTagProps`, `RemoteSessionStorageAlertProps`, `AssignTicketModalProps`, and `RemoteSessionViewersProps`.
- `RemoteSessionChatMessage`, `RemoteSessionEvent`, `RemoteSessionParty`, and `RemoteSessionViewer`.
- `ProviderButtonProps` from the root provider-button adapter.

Together these contracts define a reusable UI boundary: OpenFrame applications supply domain state and side effects, while Features Provider Push Remote supplies the interaction model, accessibility behavior, responsive presentation, and remote-session visual language.
