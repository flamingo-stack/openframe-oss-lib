# Chat Core Mingo Welcome

## Purpose

The Chat Core Mingo Welcome module is the reusable welcome and supporting interaction layer for OpenFrame chat surfaces. It supplies the empty-state greeting for Mingo, onboarding and quick-action affordances, file attachment presentation, navigation behavior, record actions, system and ticket event messages, proxy credential diagnostics, and usage-formatting primitives.

The module is implemented in the frontend library and is intentionally host-driven. Components own layout, accessibility, loading states, and presentation, while the embedding application supplies prompts, navigation callbacks, uploaded-file state, signed URLs, chat history, credentials, and backend-derived data.

The primary implementation is [`mingo-welcome.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-welcome.tsx). The surrounding components are part of the published `@flamingo-stack/openframe-frontend-core` package, version `0.0.108` in this repository's ecosystem metadata.

## Scope And Responsibilities

The module covers several closely related responsibilities:

- **Mingo empty state:** greeting, optional onboarding promotion, history loading and error states, scroll affordances, and pinned quick actions.
- **Quick actions:** reusable chips, loading skeletons, responsive rows, “All” menus, animated or static walls, and marquee strips.
- **Onboarding:** step-by-step carousel behavior and slash-command suggestion rendering.
- **Chat navigation:** runtime-aware links and imperative navigation that can close the chat panel for same-tab navigation.
- **Attachments:** staged-file trays, drag-and-drop overlay, status notes, sent-file tiles, image previews, retry behavior, and lightbox integration.
- **Organization context:** an MSP or organization card with card and compact footer variants.
- **Conversation events:** technician join/leave, escalation, ticket lifecycle, and record action behavior.
- **Operational tooling:** proxy credential entry and redacted header previews.
- **Usage presentation:** context thresholds, usage tones, token formatting, and currency formatting.

## Architecture Overview

The components form a presentation layer around host-owned chat state. The main Mingo welcome component selects the conversation state, then delegates specialized rendering to history and quick-action components. Shared UI primitives provide buttons, tags, loading scopes, scrolling fades, drawers, cards, skeletons, avatars, and image galleries.

```mermaid
flowchart TD
    Host["Host Chat Application"] --> Welcome["Mingo Welcome"]
    Host --> Runtime["Chat Runtime Context"]
    Host --> AttachmentState["Attachment State and Signed URLs"]
    Host --> EventData["Conversation and Ticket Events"]
    Welcome --> EmptyState["Greeting and Empty State"]
    Welcome --> History["Mingo Chat History"]
    Welcome --> Promo["Dismissible Guide Promo"]
    Welcome --> ActionWall["Quick Action Wall"]
    ActionWall --> ActionRow["Quick Action Row"]
    ActionWall --> ActionChip["Quick Action Chip"]
    ActionRow --> AllMenu["Responsive All Menu"]
    Runtime --> Navigation["Runtime Navigation Links"]
    AttachmentState --> AttachmentTray["Attachment Tray"]
    AttachmentState --> MessageAttachments["Sent Message Attachments"]
    EventData --> EventMessages["System and Ticket Messages"]
    SharedUI["Shared UI Primitives"] --> Welcome
    SharedUI --> ActionWall
    SharedUI --> AttachmentTray
    SharedUI --> EventMessages
```

## Mingo Welcome State Machine

`MingoWelcome` gives precedence to explicit returning-user content, then to a load error, then to first-page loading, and finally to the new-user greeting. The pinned promo and quick-action region is suppressed while the first page is loading or when an uncached history request fails.

```mermaid
flowchart TD
    Start["Render Mingo Welcome"] --> DialogProvided{{"Dialog history provided?"}}
    DialogProvided -->|"Yes"| HistoryContent["Render Host-Owned History"]
    DialogProvided -->|"No"| LoadFailed{{"Load error?"}}
    LoadFailed -->|"Yes"| ErrorState["Render Error and Retry"]
    LoadFailed -->|"No"| HistoryLoading{{"History loading?"}}
    HistoryLoading -->|"Yes"| HistorySkeleton["Render History Skeleton"]
    HistoryLoading -->|"No"| NewUser["Render Greeting and Scrollable Welcome Region"]
    HistoryContent --> Pinned["Render Pinned Quick Actions"]
    NewUser --> Pinned
    ErrorState --> Hidden["Hide Promo and Quick Actions"]
    HistorySkeleton --> Hidden
    Pinned --> PromoDecision{{"Promo resolved and not dismissed?"}}
    PromoDecision -->|"Yes"| PromoCard["Render Guide Promo"]
    PromoDecision -->|"No"| Actions["Render Quick Action Wall"]
    PromoCard --> Actions
```

## Mingo Welcome Component

### `MingoWelcomeProps`

`MingoWelcomeProps` defines the host contract for the welcome surface:

- `title` and `subtitle` customize the greeting. The default title is `Hey, I'm Mingo` and the default subtitle describes Mingo's technical-task assistance.
- `promo` overrides the informational “New to OpenFrame?” card. Passing `null` hides it. Omitting it uses the default only when `onStartGuideChat` is available.
- `promoStorageKey` and `promoStorage` control the dismissal key and whether dismissal uses local or session storage.
- `quickActions` supplies host-defined actions. Each action can have a short label and a longer `prompt` for the host's send behavior.
- `hasExistingChats` changes the Guide chip from the accent style to the outline style and suppresses the onboarding promo.
- `dialogHistory` replaces the new-user greeting and owns its scroll region for returning users.
- `isLoadingHistory`, `historyPageSize`, `loadError`, and `onRetry` control the first-page loading and failure states.
- `onStartGuideChat` wires the only built-in action, the “Start Guide Chat” mode switch.
- `quickActionsLoading` and `quickActionAccent` control action loading geometry and icon tint.
- `className` extends the root layout classes.

### Rendering And Precedence

The component uses a single `historyLoading` decision composed from the loading scope and `isLoadingHistory`. The render precedence is:

1. `dialogHistory`, when supplied.
2. `loadError`, when no history content is supplied.
3. The history skeleton while the first page is loading.
4. The new-user greeting and scrollable content region.

This prevents a failed or incomplete history request from being presented as an empty account and incorrectly advertising Guide onboarding.

### Promo Persistence

The promo is SSR-safe. The initial render assumes the notification has not been dismissed, while `useIsHydrated` gates access to browser storage. After hydration, the component reads either `window.localStorage` or `window.sessionStorage`. Storage failures are treated as non-fatal: the notification remains visible, and an in-memory state change still hides it after the current dismissal.

The default key is `mingo-welcome:promo-dismissed`. Hosts that render multiple independent chat surfaces should provide distinct keys when their dismissal scopes must not overlap.

### Layout And Scrolling

The greeting region grows to fill available height and scrolls independently. The promo and quick-action wall remain pinned above the composer. `useScrollFade` and `ScrollFadeOverlay` expose top and bottom gradients only when content is hidden in the corresponding direction. The root uses a container query so the promo's leading arrow responds to panel width rather than viewport width.

## Quick Action System

The quick-action system is shared by chat empty states and other product surfaces. Its data flow is:

```mermaid
flowchart LR
    Data["Quick Action Data"] --> Mapper["QuickActionChipFromData"]
    Mapper --> Chip["QuickActionChipButton"]
    Chip --> Tag["Tag Presentation"]
    Chip --> EntityIcon["Entity Icon Resolution"]
    Data --> Row["QuickActionRow"]
    Data --> Wall["QuickActionWall"]
    Wall --> Marquee["QuickActionMarquee"]
    Row --> Menu["Desktop Menu or Mobile Sheet"]
```

### `QuickActionChipButton`

`QuickActionChipButton` supports primary, outline, and question variants; default, large, and compact sizes; selected states; optional lozenges; wrapping; hover/focus callbacks; decorative non-interactive rendering; and loading placeholders. Loading preserves the loaded chip's Tag geometry so a streamed action list does not cause layout jumps.

Icons can be pre-rendered React nodes or declarative `QuickActionIconSpec` values. Declarative icons resolve through `EntityIcon`, supporting URLs, built-in Fae and Mingo marks, registry glyphs, and file fallbacks. Named accents map to design-system classes, while arbitrary configured CSS colors are passed as glyph color values. Explicit per-icon color properties take precedence over theme accents.

`QuickActionThemeSpec` supplies caller-owned accent and optional classification lozenge data. The library deliberately does not maintain a product-wide theme registry; the host resolves identity or agent colors and passes them into the component.

### `QuickActionRow`

The row is a single-line, horizontally scrollable action strip. It supports:

- leading non-action chips such as “Start Guide Chat”;
- a pinned “All” control that is excluded from the action list's data;
- edge fades when more content exists off-screen;
- mouse-wheel-to-horizontal scrolling when vertical wheel input can be consumed;
- keyboard and touch scrolling;
- a desktop overlay menu and a mobile bottom sheet;
- loading skeletons that preserve row height; and
- shared hover and selection callbacks for row chips and menu items.

The `sharedChipAccent` helper derives the “All” glyph tint only when the available chip icon specs share one accent.

### `QuickActionWall` And `QuickActionMarquee`

`QuickActionWall` is the general wall primitive. It supports static or animated modes, horizontal or vertical axes, reverse direction, configurable speed, drag scrolling, fades, synchronized sibling walls, loading skeletons, and brick mode with multiple independent rows. In agent mode, Fae and Mingo walls are capped at two rows to keep actions compact above the composer.

Brick mode distributes original chips across rows before padding each row with stable repeated IDs. The component measures the container and narrowest chip to calculate enough repeats to overflow the available width without flooding narrow panels with unnecessary duplicates.

`QuickActionMarquee` is the single-row preset. It converts marquee items into shared chip data, supports left or right travel, optional interaction, pause-on-hover behavior, plain mode, and reduced-motion behavior supplied by the marquee engine.

## Onboarding And Command Discovery

### `OnboardingCarousel`

`OnboardingCarousel` displays one step at a time with neighboring cards partially visible, progress dots, Previous and Next controls, and a completion action on the final step. It supports left and right arrow-key navigation, clamps navigation to valid indexes, announces the current step through a polite live region, and marks non-current slides inert and hidden from assistive technology.

The component intentionally has no skip action: the supplied sequence is the complete introduction flow. The host decides what `onComplete` does, such as entering chat mode.

### `SlashCommandSuggestions`

`SlashCommandSuggestions` renders filtered slash-command summaries in a menu-style autocomplete surface. It uses `MingoOnboardingCard` for visual consistency with the empty-state onboarding list. Icon selection prioritizes the command's direct icon name, falls back to a legacy source resolver, and ultimately uses the shared icon registry fallback.

The row body calls `onSelect`, while explicit command action buttons call `onAction` and stop propagation. The menu semantics are intentional because rows contain interactive descendants; using an option/listbox structure would conflict with that interaction model.

## Navigation Through The Chat Runtime

`NavLinkAnchorViaRuntime`, `useNavLinkViaRuntime`, and `useNavigateViaRuntime` centralize navigation for markdown links, source actions, inline references, cards, and host chrome rendered inside the chat runtime.

The navigation flow is:

```mermaid
sequenceDiagram
    participant User
    participant NavLink as "Runtime Link"
    participant Runtime as "Chat Runtime"
    participant Panel as "Chat Panel"
    User->>NavLink: Activate destination
    NavLink->>Runtime: Resolve target and platform
    Runtime-->>NavLink: Same-tab or new-tab decision
    NavLink->>Runtime: Execute navigation
    alt Same-tab navigation
        NavLink->>Panel: Close chat panel
    else New-tab navigation
        NavLink-->>User: Keep chat panel open
    end
```

The hooks require `ChatRuntimeContext`; they intentionally throw when mounted outside that provider rather than silently applying a different navigation policy. Caller-provided `onClick` runs first and can cancel navigation with `preventDefault()`. Modifier and middle clicks are preserved for imperative navigation, including new-tab behavior.

## Organization Context

`MspOrganizationCard` presents the organization associated with the chat. The card variant shows a square avatar, the default title “Your IT is managed by {name}”, an optional website, and an optional external-link action. The footer variant is compact and uses a caption above the organization name.

The component supports:

- logo URLs with name-derived initials fallback;
- a title override;
- either an external `href` or an `onOpenWebsite` callback;
- loading skeletons under an explicit loading prop or shared loading scope; and
- an inert-but-visible action while the organization data is loading.

The component does not construct application URLs. The host supplies the destination and owns any authentication or routing policy.

## Attachment Presentation

The attachment components are presentational. The host or uploader owns item identity, upload state, server decisions, signed URLs, and callbacks.

```mermaid
flowchart TD
    Drop["Files Dragged Over Composer"] --> Overlay["Drop Overlay"]
    Select["File Picker or Drop"] --> Items["Attachment Items"]
    Items --> Tray["Attachment Tray"]
    Tray --> Tile["Attachment Tile"]
    Tile --> Notes["Attachment Notes"]
    Send["Sent Chat Message"] --> Sent["Message Attachments"]
    Sent --> FileTiles["File Tiles"]
    Sent --> ImageGrid["Image Thumbnail Grid"]
    ImageGrid --> Gallery["Image Gallery Modal"]
    FileTiles --> HostOpen["Host Open Callback"]
```

### Staged Attachments

`OpenFrameAttachButton` is the one-click file-picker trigger. `OpenFrameDropOverlay` covers a relative composer or thread zone while files are dragged over it and renders customizable drop copy.

`OpenFrameAttachmentTray` renders nothing when empty. In `below` placement, tiles wrap beneath the input and align with the composer text. In `above` placement, tiles stay in a horizontal scrolling row with a right-edge fade.

`OpenFrameAttachmentTile` renders upload, scanning, ready, and error states. It selects a loader, image thumbnail, file-type glyph, or banned-file glyph; preserves the file extension when truncating long names; exposes accessible state text; and shows removal controls according to state. A sent tile can instead be an openable button and can suppress token estimates.

`OpenFrameAttachmentNotes` renders server and client status messages for refused sends, individual file errors, message limits, context limits, uploads in progress, scanning, and files left out. It returns no markup when there is nothing to report.

### Sent Message Attachments

`OpenFrameMessageAttachments` separates sent attachments into file tiles and image thumbnails. Images with an existing thumbnail or preview render immediately. Images without a picture can ask the host for a signed preview through `resolveAttachmentPreview`; pending previews reserve their grid slot, and failed previews can be retried once through the preview hook. Image thumbnails open in `ImageGalleryModal`, while non-image files and image downloads use the host's `onOpenAttachment` callback.

The library never invents file addresses. Thumbnail and preview URLs are supplied by the host or resolved by a host callback, allowing the host to apply authentication and signing rules.

## Conversation And Record Events

### Record Actions

`RecordActionsProvider` supplies chat-local “Ask Mingo” and “Display” handlers for records. `MessageRecordLinkProvider` marks record links inside assistant messages so a record chip can expose the same action menu as its entity card. `held` preserves menu geometry while a turn is running, avoiding reflow as actions become temporarily unavailable.

`SourceActionButton` is the shared visual action for card footers, inline source rows, and list rows. It receives a precomputed `CardDiscussAction`, preventing cards, chips, and source rows from drifting into different action semantics. Loading renders the same button footprint with inert skeleton content.

### System Events

`SystemEventMessage` recognizes the backend's exact join and leave message shapes. A technician joining becomes a “Technician Joined” block with an initials avatar; a technician leaving becomes a “Technician Left” block; other system text remains an informational line.

`TicketEscalatedMessage` renders a fixed “Handed Off to a Technician” title and uses backend-authored text when available, with a safe default body when the wire omits it. The client does not branch on escalation reason values.

`TicketEventMessage` handles resolved, reopened, and unknown ticket event kinds. Resolved events identify the actor when available. Reopened events prefer an explicit reason, then target-status copy, then an actor-type heuristic. Unknown kinds remain visible with a humanized title rather than being discarded, which keeps the component forward-compatible with an open event vocabulary.

## Proxy Credentials Panel

`ProxyCredentialsPanel` is the diagnostic form for chat-proxy headers. It reads saved values only after hydration, then renders `ProxyCredentialsForm` with:

- a platform API key for the `Authorization` header;
- an act-as email for `X-Chat-Act-As`;
- optional identity and visitor-context fields defined by `EMBED_PROXY_OPTIONAL_HEADERS`;
- field-specific validation for HTTPS URLs, localhost origins, country codes, and required values;
- a redacted preview of headers that the next request will carry; and
- save and clear operations backed by the shared embed-proxy storage helpers.

Secrets are never shown in full. Saved keys retain only a recognizable platform prefix and final characters. Clearing removes the stored proxy credentials and returns requests to session behavior. The panel itself does not send requests; embedded surfaces consume the saved values through the proxy-auth utilities.

## Chat Usage Formatting

The pure functions in `usage/chat-usage.ts` keep the Usage panel and token counter consistent:

- `reportedCompactionThreshold` accepts only a numeric ratio in `(0, 1]`.
- `compactionThresholdOf` uses the reported ratio or the design fallback of `0.75`.
- `contextRatio` returns `null` when usage or budget data is unavailable or invalid.
- `chatContextTone` returns `default`, `warning`, or `error`, using basis-point comparisons to avoid floating-point boundary drift.
- `formatTokensFull` renders comma-separated whole-token values.
- `formatTokensShort` renders non-negative K, M, and B values rounded down.
- `formatUsd` renders non-negative US currency with two decimal places.

Unknown data remains unknown: consumers should pass `null` and allow the UI to render its own unavailable-value treatment rather than manufacturing a zero.

## Loading And Error Design

The module follows a consistent loading policy:

- shared `useLoadingScope` state can override local loading props;
- skeletons preserve the geometry of loaded content;
- interactive controls are often visible but inert during loading;
- the Mingo history skeleton prevents a new-user layout flash;
- quick-action rows and walls reserve their eventual height; and
- attachment preview failures fall back to a file representation or a host retry path.

Error handling is deliberately local to the presentation boundary. For example, Mingo renders a retry block for history failure, storage exceptions leave the promo visible, and attachment preview errors do not prevent other attachments from rendering.

## Accessibility And Responsive Behavior

The module uses semantic groups, labels, live regions, inert inactive carousel slides, keyboard handlers, focus-preserving menus, and accessible names for icon-only controls. Responsive behavior is component-owned where it is visual or interaction-specific:

- Mingo uses container queries for panel-relative layout.
- Quick-action rows scroll rather than wrap and offer an “All” menu or sheet.
- Onboarding exposes keyboard arrow navigation and live progress.
- Attachment trays switch between wrapping and horizontal scrolling placements.
- Navigation preserves modifier-click semantics and announces link destinations through normal anchor behavior.
- System and ticket messages reuse the shared informational shell for consistent announcement structure.

## Integration Guidance

A host integrating Chat Core Mingo Welcome should:

1. Mount chat components inside the required runtime and panel providers.
2. Supply host-owned chat history, loading, error, retry, and guide-mode callbacks.
3. Treat `MingoQuickAction.prompt` as the full prompt when sending an action; use the label only as the fallback.
4. Provide signed attachment preview URLs or a `resolveAttachmentPreview` callback instead of asking the library to construct file URLs.
5. Provide `onOpenAttachment` for downloads and non-image file opens.
6. Resolve navigation destinations through the runtime's platform-aware policy.
7. Pass server-derived usage and event data as nullable values when unavailable.
8. Use distinct promo storage keys when multiple independent chat surfaces need independent dismissal behavior.

## Source Map

The following source files define the module's public component contracts and behavior:

- [`mingo-welcome.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-welcome.tsx)
- [`msp-organization-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/msp-organization-card.tsx)
- [`nav-link-anchor-via-runtime.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/nav-link-anchor-via-runtime.tsx)
- [`onboarding-carousel.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/onboarding-carousel.tsx)
- [`openframe-attach-button.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/openframe-attach-button.tsx)
- [`openframe-attachment-notes.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/openframe-attachment-notes.tsx)
- [`openframe-attachment-tile.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/openframe-attachment-tile.tsx)
- [`openframe-attachment-tray.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/openframe-attachment-tray.tsx)
- [`openframe-drop-overlay.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/openframe-drop-overlay.tsx)
- [`openframe-message-attachments.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/openframe-message-attachments.tsx)
- [`proxy-credentials-panel.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/proxy-credentials-panel.tsx)
- [`quick-action-chip.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/quick-action-chip.tsx)
- [`quick-action-marquee.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/quick-action-marquee.tsx)
- [`quick-action-row.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/quick-action-row.tsx)
- [`quick-action-wall.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/quick-action-wall.tsx)
- [`record-actions.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/record-actions.tsx)
- [`slash-command-suggestions.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/slash-command-suggestions.tsx)
- [`source-action-button.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/source-action-button.tsx)
- [`suggestions-display.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/suggestions-display.tsx)
- [`system-event-message.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/system-event-message.tsx)
- [`ticket-escalated-message.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/ticket-escalated-message.tsx)
- [`ticket-event-message.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/ticket-event-message.tsx)
- [`chat-usage.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/usage/chat-usage.ts)

## Related Module Boundaries

Chat Core Mingo Welcome consumes shared chat protocol types, runtime and panel contexts, attachment profiles, UI primitives, icon registries, and loading utilities from the frontend library. The module tree also places it beside broader chat engine, transport, hook, entity-card, and message-type modules. Those neighboring modules own transport, domain typing, and application orchestration; this module owns the reusable welcome-oriented rendering contracts and their local interaction behavior.
