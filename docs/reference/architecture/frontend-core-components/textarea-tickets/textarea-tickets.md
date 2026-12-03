# Textarea Tickets

The Textarea Tickets module provides the customer-facing ticket experience for OpenFrame. It combines a reusable textarea primitive with ticket creation, customer-scoped ticket discovery, conversation timelines, replies, attachments, close and reopen actions, linked delivery visibility, loading states, URL deep links, and optional server-sent realtime updates.

The module is published as part of `@flamingo-stack/openframe-frontend-core` version `0.0.108`. It is consumed by OpenFrame applications and embedders that provide the surrounding chat runtime, authentication identity, TanStack Query client, and host navigation shims.

## Module Scope

The module is organized around two user experiences:

- **Embedded ticket center:** `TicketCenter` provides a compact form and ticket list for third-party applications.
- **Help Center page:** `HelpCenterList` provides the full `/tickets` surface with search, status filtering, pagination, URL-addressable drawer state, and page chrome.

Both compositions reuse the same action, timeline, attachment, type, and drawer infrastructure. Their primary difference is row presentation: `TicketRow` uses the compact chat ticket tile, while `HelpCenterCard` uses the Help Center card treatment.

## Architecture Overview

```mermaid
flowchart TD
    Identity["Chat Identity"] --> Gate["Authentication Gate"]
    Gate --> Center["TicketCenter"]
    Gate --> Help["HelpCenterList"]
    Center --> ListHook["useTicketsList"]
    Help --> ListHook
    ListHook --> FindTicket["POST /api/chat/agent/find-ticket"]
    Center --> Actions["useTicketActions"]
    Help --> Actions
    Actions --> TicketAction["POST /api/chat/agent/ticket-action"]
    Actions --> QueryCache["TanStack Query Cache"]
    Center --> Row["TicketRow"]
    Help --> Card["HelpCenterCard"]
    Row --> Drawer["TicketDetailDrawer"]
    Card --> Drawer
    Drawer --> Engagements["useTicketEngagements"]
    Engagements --> ListEngagements["POST /api/chat/agent/list-engagements"]
    Drawer --> Composer["TicketReplyComposer"]
    Actions --> Composer
    Live["TicketLiveProvider"] --> QueryCache
    Live --> Drawer
    Live --> Row
    Live --> Card
```

## Runtime Responsibilities

The module is a frontend library rather than a standalone page application. The host is responsible for mounting the shared runtime dependencies:

- A TanStack Query `QueryClient` and provider.
- A chat runtime containing endpoint overrides, authentication behavior, and navigation configuration.
- The identity resolver used by `useChatIdentity`.
- Host-specific routing and embed shims when the Help Center is embedded.
- `TicketLiveProvider` when realtime unread counts and push invalidation are enabled.

The ticket module deliberately does not create its own query provider or chat runtime provider. This keeps embedded and full-page compositions consistent with the rest of the frontend core library.

## Authentication and Data Boundaries

Both top-level compositions resolve identity before mounting customer ticket queries. While identity is loading, they render a layout-preserving skeleton. Anonymous visitors receive a sign-in empty state and do not trigger ticket-list or engagement requests.

`useTicketsList` is self-scoped: the client sends search, status, page, and page size, while the server derives the customer scope from the authenticated session. The client does not accept a customer scope parameter. `useTicketEngagements` sends a ticket identifier only after the ticket is known to be real and the viewer is authenticated; the server is responsible for ownership enforcement before returning conversation data.

All authenticated requests use `embedAuthedFetch`, allowing the host runtime to supply bearer and act-as headers consistently with chat requests.

## Main Components

### TicketCenter

`TicketCenter` is the compact embeddable ticket surface. It renders an open-ticket form followed by the current customer's ticket list. It owns:

- Identity gating and the anonymous sign-in state.
- The local optimistic-ticket collection.
- The currently expanded row.
- Support-system availability state.
- Query-cache removal for tickets that no longer exist.
- Wiring between `useTicketActions` and each rendered row.

Its loading view preserves the final layout: the form is inert, the list header remains visible, and one page of ticket-row skeletons is rendered.

### HelpCenterList

`HelpCenterList` is the full Help Center composition. It mounts `DevSectionPage` with the `tickets` section and places the create form in the page's `preControls` slot. Search, status, and page are URL-backed. The `ticket` query parameter is the single source of truth for the open drawer, which makes clicks, deep links, browser sharing, and navigation follow the same path.

The page also supports hash targets such as `#ticket-<external-id>`. The hash scroll and the query-driven drawer open independently, so a link can both reveal a ticket and expand its details.

### Textarea

`Textarea` is a forwarded-ref wrapper around the native textarea element. `TextareaProps` extends `TextareaHTMLAttributes<HTMLTextAreaElement>`, so callers retain native attributes, event handlers, controlled or uncontrolled usage, and ref access.

Its default styling supplies the OpenFrame card background, border, typography, focus ring, disabled state, minimum height, and touch behavior. A caller-provided `className` is merged with the defaults through `cn`. The ticket forms use it for the initial message and optional close-resolution note; the reply composer primarily uses the shared `ChatInput` while retaining the same textarea primitive for the close dialog.

## Ticket Lifecycle

```mermaid
sequenceDiagram
    participant User
    participant Form as "Ticket Form"
    participant Actions as "useTicketActions"
    participant API as "Ticket Action API"
    participant Mirror as "Ticket Mirror"
    participant Stream as "Ticket Live Stream"
    participant List as "Ticket List"

    User->>Form: Enter subject, message, and files
    Form->>Actions: submitTicket(input)
    Actions->>List: Prepend optimistic row
    Actions->>API: POST create_ticket
    API->>Mirror: Create or synchronize ticket
    API-->>Actions: ticket_id and mirror_synced
    Actions->>List: Invalidate or watch mirror sync
    Mirror-->>Stream: Publish ticket event
    Stream-->>List: Invalidate ticket queries
    List-->>User: Replace placeholder with real ticket
```

A create operation is guarded by a synchronous form-level ref and then serialized through a depth-one mutation queue. The placeholder is kept in local component state rather than the query cache, so filter or page refetches do not remove it prematurely. When the server reports that the mirror is not yet synchronized, the action helper retries invalidation after 3, 6, and 12 seconds. If the real ticket never appears, the placeholder is removed and the user receives a confirmation failure message.

## Ticket List Data Flow

`useTicketsList` calls `POST /api/chat/agent/find-ticket` with:

- `query`: trimmed free-text search.
- `status`: an optional normalized status filter.
- `page`: a positive one-based page number.
- `pageSize`: a positive size capped by the shared page-parameter limits.

The response is a wrapper containing ticket rows and pagination metadata, not a bare array. `TicketsCacheSlot` preserves that wrapper shape when mutations update every query slot. Each filter and page combination receives its own key under `['tickets', 'self', identity, search, status, page, pageSize]`.

Caching is intentionally configured with zero stale time and zero garbage-collection time. Mount, focus, navigation, and explicit invalidation therefore favor current mirror truth over a stale display. Background refetches keep existing rows visible; cold queries render skeletons so an empty-state flash does not occur.

## Ticket Row and Drawer

The two row compositions share `TicketDetailDrawer`:

- `TicketRow` renders a `ChatTicketItem` summary inside `Collapsible`.
- `HelpCenterCard` renders a button-based summary and places the drawer as a sibling, preventing composer and dialog clicks from toggling the row.

Optimistic rows are visibly present but not expandable because they do not yet have a real external ticket identifier. Loaded rows expose status, pipeline stage, priority, update time, linked-work information, and unread counts where realtime is available.

Opening a row mounts the drawer and scrolls the row beneath the sticky header. The drawer contains:

1. Assigned-agent metadata with avatar and fallback handling.
2. An optional linked ClickUp delivery card.
3. A fixed-height conversation feed.
4. A reply composer for open tickets or a reopen action for closed tickets.

The drawer owns composer text, staged attachments, and close-dialog state. The parent owns ticket data and mutation callbacks, keeping data orchestration separate from conversation presentation.

## Conversation Timeline

`useTicketEngagements` loads the expanded ticket's timeline only when needed. It disables timeline queries for optimistic placeholders, anonymous viewers, and disabled panels. Every cold open refetches so a newly arrived support reply is not hidden by an old cache entry.

The timeline combines the ticket's sanitized body with fetched engagements:

- Body turns are split on the bounded `---` separator used by appended content.
- A duplicate original body is suppressed when an equivalent customer engagement is present.
- Engagements carry author role, author identity, timestamps, and files.
- Current-user messages use live chat identity for the name and avatar.
- Support messages use server-resolved employee profiles when trusted; unknown actors display as “Support team”.
- Attachment preambles are removed from engagement text because files are rendered through the shared attachment list.

The feed uses one scroll surface with auto-tail behavior. A full-height loading skeleton is shown until the initial engagement request completes, avoiding a partial body render followed by timeline reflow.

## Create and Reply Forms

### TicketOpenForm

`TicketOpenForm` composes existing input, textarea, card, label, attachment, and button primitives. Submission requires:

- A non-empty trimmed subject.
- A non-empty trimmed message.
- No in-flight uploads.
- Text within `TICKET_TEXT_MAX_CHARS`, currently 5,000 characters.
- No active submission.
- No support-system outage.

The form clears its fields and staged attachments only after a successful action. Failed submissions retain the user's input for correction or retry.

### TicketReplyComposer

The reply composer reuses the global chat input layout and attachment pipeline. It allows a text-only, attachment-only, or combined reply once uploads are ready. A failed send preserves the draft and staged files; successful sends clear attachments. Closing is reversible and therefore uses a confirmation dialog with an optional resolution note rather than a destructive visual treatment.

## Mutation and Error Handling

`useTicketActions` funnels create, reply, close, and reopen operations through the ticket-action endpoint. The request selects `create_ticket` or `update_ticket` and carries the HubSpot `external_id`; the local mirror UUID remains the React mutex and cache identity. Mixing these identifiers would cause either HubSpot lookup failures or incorrect row locking.

Mutation safety has three layers:

1. A form-level single-flight guard prevents same-tick duplicate creates.
2. A per-row mutex disables concurrent actions on one ticket.
3. A global depth-one queue prevents a burst of actions from exceeding server write limits.

Successful status changes update ticket rows in place across every `['tickets']` cache slot and invalidate only engagement queries for the timeline. This keeps the drawer mounted while the status badge changes. The trade-off is that a row can remain visible briefly in a filter it no longer matches until a later refetch.

Errors are mapped by `mapTicketActionError`:

| Code | User-facing behavior |
| --- | --- |
| `TICKET_NOT_FOUND` | Remove the affected row from all ticket cache slots. |
| `TICKET_OWNERSHIP_DENIED` | Show an ownership error without removing the row. |
| `HUBSPOT_DISCONNECTED` | Show outage messaging and disable ticket actions. |
| `RATE_LIMITED` | Show retry guidance, including `Retry-After` when available. |
| `HUBSPOT_5XX` | Show a transient error and persistent reply-failure banner. |
| `HUBSPOT_400_VALIDATION` | Ask the user to revise unsupported content. |
| `HUBSPOT_404_THREAD` | Explain that the conversation no longer accepts replies. |
| `HUBSPOT_REPLY_UNKNOWN` | Show a retryable reply failure. |

Reply-specific failures persist in the drawer until dismissed or cleared by a successful send. System and terminal-row errors remain at the toast or page level to avoid duplicating signals.

## Realtime Ticket Updates

`TicketLiveProvider` is the module's optional realtime boundary. It consumes the shared SSE subscription and owns:

- Connection state.
- Server-pushed unread summaries.
- Per-ticket unread counts and newest-unread routing.
- Query invalidation for list and engagement data.
- Read receipts and local zeroing while the server response reconciles state.
- Retry after a no-stream response when a newly created ticket gains ownership.

The stream carries metadata, not message bodies. `ticket-message` and `ticket-status` events invalidate the relevant queries, while `ticket-summary` frames are the authoritative unread source. Event invalidations are trailing-debounced for 1.5 seconds. The currently open ticket is masked from unread indicators and marked read on open, after streamed updates, and when the drawer closes.

There is no polling path. Focus and mount refetches provide a fallback for hosts without a working stream, while stream events provide push-driven freshness when available.

## Linked Delivery Integration

`TicketLinkedDeliveryCard` converts the ticket's `TicketClickupSummary` into the shared `DeliveryItem` shape and renders it with `DeliveryRow`. The server-provided `delivery_href` is used for internal navigation, preserving the canonical delivery filtering and host navigation behavior. Missing ClickUp data, deleted tasks, or not-yet-synchronized tasks result in no linked card rather than a fabricated link.

## Loading and Empty States

Loading behavior is deliberately monotonic:

- Identity loading renders the final composition with inert controls.
- A cold ticket-list query renders one page of row skeletons.
- A cold engagement query renders a full conversation skeleton.
- Background refetches retain existing content.
- Anonymous users see a sign-in empty state without network fetches.
- Authenticated users with no tickets see an actionable empty state explaining how to open one.
- Filtered empty results offer a reset action.

The loading variants preserve dimensions and query ownership so layout does not jump when data arrives.

## Public Contracts

The principal exported contracts are:

- `TextareaProps` for native textarea-compatible usage.
- `TicketCenterProps` and `HelpCenterListProps` for host composition.
- `TicketOpenFormProps`, `TicketReplyComposerProps`, and `TicketDetailDrawerProps` for lower-level assembly.
- `UseTicketsListFilters` and `UseTicketsListReturn` for list access.
- `UseTicketEngagementsReturn` for timeline access.
- `UseTicketActionsOptions` and `UseTicketActionsReturn` for mutations.
- `TicketData`, `OptimisticTicket`, `TicketsCacheSlot`, and ticket stream contracts for wire and cache compatibility.

The ticket wire types intentionally duplicate the server projection because the frontend library is independently published. Any server change to the find-ticket projection, engagement response, or stream payload must update the corresponding client contract and compatibility tests together.

## Integration Checklist

1. Mount the host's query and chat runtime providers above the ticket surface.
2. Resolve authenticated identity through the existing chat identity mechanism.
3. Use `TicketCenter` for a compact embed or `HelpCenterList` for a page-level Help Center.
4. Mount `TicketLiveProvider` when the host exposes ticket stream and read endpoints.
5. Supply runtime endpoint overrides when requests must pass through a reverse proxy.
6. Preserve the server's `external_id` and the local ticket `id` as distinct identifiers.
7. Keep cache updates typed as `TicketsCacheSlot`, never as a bare ticket array.
8. Ensure attachment uploads complete before allowing create or reply submission.

## Maintenance Considerations

- Keep `TICKET_TEXT_MAX_CHARS`, error mapping, and toast copy centralized in `types.ts` and the action hook.
- Treat `find-ticket` responses as objects containing `tickets`, pagination, and sync metadata.
- Keep engagement bodies behind the ownership-checked list-engagements path.
- Do not introduce polling without revisiting the stream and focus-refetch contract.
- Preserve URL-backed drawer state in the Help Center so deep links remain shareable.
- Update frontend wire contracts whenever the independently deployed server projection changes.
