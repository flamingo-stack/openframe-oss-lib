# Approval Level And Auth Providers

The Approval Level And Auth Providers module provides reusable frontend contracts and interaction patterns for two security-sensitive areas of OpenFrame: configuring how tool actions are approved and presenting configured single sign-on providers. It also includes the notification infrastructure that carries approval requests from application state to drawer and popup surfaces.

The module is part of the `frontend-core` artifact and is implemented as client-side React and TypeScript code. Its public contracts are intentionally host-agnostic: consuming applications supply authentication behavior, notification persistence, routing, and server-side approval resolution.

## Purpose and Scope

The module has three related responsibilities:

- **Approval presentation:** Defines the canonical order, wording, iconography, color, accessibility behavior, loading state, and editable/read-only presentation for approval levels.
- **Authentication provider presentation:** Describes enabled SSO providers and delegates provider-specific rendering and interaction to the shared provider button component.
- **Approval-aware notifications:** Defines notification payloads, identifies approval-request notifications, normalizes approval metadata into chat approval batches, and exposes a provider plus drawer and popup surfaces for notification lifecycle management.

The module does not authenticate users, resolve approvals on the server, persist notifications by itself, or select an identity-provider SDK. Those concerns are injected through callbacks and host application integrations.

## Architecture Overview

```mermaid
flowchart TD
    HostApp["Host Application"] --> AuthList["Auth Providers List"]
    HostApp --> ApprovalView["Approval Level View"]
    HostApp --> Provider["Notifications Provider"]
    Provider --> Context["Notification Context"]
    Context --> Drawer["Notification Drawer"]
    Context --> Popups["Notification Popups"]
    HostApp --> Payload["Backend Notification Payload"]
    Payload --> TypeGuards["Approval Metadata Guards"]
    TypeGuards --> Context
    ApprovalView --> LevelMeta["Approval Level Metadata"]
    AuthList --> ProviderButton["Provider Button"]
```

The approval-level path is a presentation path: a value of `ALLOW`, `ASK_USER`, `ASK_TECHNICIAN`, or `DENY` is mapped to shared metadata and rendered either as a compact read-only status or as a four-option selector. The authentication path is an orchestration boundary: the list filters enabled providers and invokes the host callback when a provider is selected. The notification path is stateful: the provider owns local notification state, while drawer and popup surfaces consume the context and invoke persistence callbacks after local state changes.

## Module Components

### Approval Level Presentation

The approval-level component defines the canonical approval policy vocabulary and the `ApprovalLevelMeta` contract. Levels are ordered from least restrictive to most restrictive:

1. `ALLOW` — runs without an approval prompt and produces a summary afterward.
2. `ASK_USER` — asks the person at the computer before running.
3. `ASK_TECHNICIAN` — requires technician approval before running.
4. `DENY` — never runs and is displayed as “Restrict”.

The view supports read-only and editable modes. Read-only mode renders the current icon and label, or an accessible tooltip when the visible label is hidden. Editable mode renders a compact single-choice strip, preserves the current level as the selected value, and suppresses redundant `onChange` calls when the selected value has not changed. Loading is represented by a view-sized skeleton, including an inert editable strip.

### Authentication Provider Presentation

The authentication provider list accepts provider status records containing a provider name, an enabled flag, and an optional client ID. Empty lists render nothing. Disabled providers are filtered out before rendering, while the host callback remains responsible for beginning the actual authentication flow. The component supports vertical or horizontal layouts, an optional divider, custom divider text, and a shared loading state that disables provider buttons.

The provider name is narrowed at the rendering boundary to the supported provider-button variants: Microsoft, Google, Slack, GitHub, and Apple. Provider-specific authentication behavior remains outside this module.

### Notification Contracts and Approval Metadata

The notification type layer supports generic notification tiles and approval-specific payloads. Approval requests are recognized by the backend notification type values `TICKET_APPROVAL_REQUEST` and `MINGO_APPROVAL_REQUEST`. `getApprovalMeta` validates the required request ID and tool-call array before exposing an approval payload.

`approvalMetaToBatchData` converts notification metadata into the chat approval batch shape. Missing tool execution IDs receive a deterministic request-ID-and-index fallback. Optional tool metadata is normalized, and policy-review data is attached through the shared policy-review helper. Backend resolutions map as follows:

| Backend resolution | Client status |
| --- | --- |
| `APPROVED` | Approved |
| `REJECTED` | Rejected |
| `CANCELLED` | Cancelled |
| Missing or unknown | Pending |

### Notification State and Surfaces

`NotificationsProvider` owns an immutable reducer-backed list with bounded insertion, upsert and merge behavior, read and settled flags, popup preferences, drawer visibility, pagination state, and optional custom tile rendering. Local state changes happen immediately. Optional host callbacks then persist read, settled, remove, and preference changes.

`NotificationDrawer` displays unread notifications, supports mark-all-complete behavior, optional history navigation, settings for in-app and desktop notifications, and intersection-observer pagination. It renders inside the application layout when a layout container is available and otherwise falls back to a viewport drawer.

`NotificationPopups` displays recent unread and unsettled notifications for a bounded live duration. It suppresses popups while the drawer is open by default, limits visible items, supports configurable placement, and activates the drawer or a notification-specific callback when the popup body is selected.

## Detailed Component Documentation

- [Approval Level Presentation](approval_level_presentation.md) — canonical approval levels, metadata, read-only rendering, editable selection, and loading behavior.
- [Authentication Provider Presentation](authentication_provider_presentation.md) — SSO provider status, filtering, layout, loading, and host callback integration.
- [Notification State And Surfaces](notification_state_and_surfaces.md) — approval notification contracts, reducer-backed state, drawer behavior, popup behavior, and persistence hooks.

## Data and Interaction Flow

```mermaid
sequenceDiagram
    participant Backend as "Backend Notification Source"
    participant Host as "Host Application"
    participant Provider as "Notifications Provider"
    participant Surface as "Drawer or Popup"
    participant User as "User"
    Backend->>Host: Approval notification payload
    Host->>Host: Validate notification type and approval metadata
    Host->>Provider: Add or upsert notification
    Provider->>Surface: Publish notifications and unread count
    Surface->>User: Render approval-aware notification tile
    User->>Surface: Read, settle, open, or resolve request
    Surface->>Provider: Dispatch local lifecycle action
    Provider->>Host: Invoke optional persistence callback
    Host->>Backend: Persist notification or approval outcome
```

## State and Lifecycle Rules

- New notifications default to unread and receive a generated ID and timestamp when the host omits them.
- Adding an existing ID merges defined incoming fields and preserves an existing read or settled state.
- Upserting an existing ID updates its position without treating it as a new list item.
- The list is capped by `maxNotifications` for newly inserted items.
- Read and settled are separate concepts: read affects unread counts, while settled prevents a live popup from remaining actionable.
- Popup age is evaluated from `createdAt`; hidden notifications are not replayed after the drawer closes.
- Persistence callbacks are invoked after local reducer dispatch and are intentionally not awaited by the provider.
- The desktop notification preference is exposed only when the host supplies its change callback.
- Browser permission is requested only when enabling desktop notifications; a denied permission renders the control disabled.

## Accessibility and Loading Behavior

Approval controls expose semantic labels through the level names, group labeling, and screen-reader-only text when the visible label is omitted. The read-only view can provide a touch-friendly tooltip containing both the label and explanation. The editable control uses a single-choice selector and honors disabled rules.

Notification surfaces use live-region behavior for popups, keyboard activation for popup bodies, explicit labels for notification settings, and loading regions for incremental drawer loading. Nested notification controls are kept separate from the popup body activation behavior so close and completion actions remain independently usable.

## Integration Guidance

Consumers should place `NotificationsProvider` above any drawer or popup surface and supply server synchronization through `NotificationsActions`. Use `renderTile` when an application needs to render approval-specific content while retaining the provider's lifecycle callbacks. Supply `hasMore`, `isLoadingMore`, and `onLoadMore` together when notification history is paginated.

For approval settings, use the canonical approval-level metadata rather than recreating labels, hints, icons, or semantic colors. Pass `onChange` only when the host can persist or otherwise handle a new level. For authentication, pass only providers that the host has configured or use the enabled flag to let the list filter them; implement the actual OAuth or SSO redirect in `onProviderClick`.

## Boundaries and Dependencies

The module relies on shared frontend-core primitives for icons, skeletons, tooltips, selectors, drawers, switches, buttons, layout context, notification tiles, chat approval types, and policy-review normalization. It consumes host-provided backend notification facts but does not define the backend transport. Its published frontend package is `@flamingo-stack/openframe-frontend-core`.

## Verification Checklist

- Confirm approval values use the canonical four-level order.
- Confirm read-only and editable approval views use the same metadata source.
- Confirm disabled SSO providers do not render as buttons.
- Confirm provider click failures are contained and logged by the list.
- Confirm approval notifications have a valid request ID and tool-call array before rendering approval content.
- Confirm notification persistence callbacks are wired when server state must survive reloads.
- Confirm popup and drawer surfaces are rendered inside `NotificationsProvider`.
- Confirm desktop notification UI is enabled only when the host supports persistence and browser permission handling.
