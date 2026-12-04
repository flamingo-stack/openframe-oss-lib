# Frontend Core Contexts Hooks Nats

## Purpose

The Frontend Core Contexts Hooks Nats module is the runtime integration layer for OpenFrame's reusable frontend library. It combines host-provided React contexts, browser and framework compatibility shims, stateful hooks, data-fetching helpers, accessibility utilities, and a browser-safe NATS client.

The module is designed for two environments:

- The OpenFrame hub, where Next.js routing and canonical API paths are available.
- Embedded applications, where the library must operate behind a reverse proxy, with a host router and host-specific endpoint configuration.

The module does not own an application shell. Instead, it exposes stable seams that host applications configure at the root and hooks that individual components consume below those providers.

## Architectural Overview

```mermaid
flowchart LR
    Host["Host Application"] --> Runtime["Runtime Contexts"]
    Host --> Shims["Framework Shims"]
    Runtime --> Surfaces["Reusable Components"]
    Shims --> State["URL And Navigation State"]
    State --> Data["API And GraphQL Data"]
    Nats["NATS Provider And Client"] --> Realtime["Realtime Consumers"]
    UI["UI And Accessibility Hooks"] --> Surfaces
    Data --> Surfaces
    Realtime --> Surfaces
```

### Runtime Seams

The runtime contexts separate concerns so an embedder can configure only the capabilities it needs:

- `AssistantRuntimeContext` supplies the assistant identity, prompt source, opening behavior, and analytics callback for ask surfaces.
- `ChatRuntimeContext` supplies chat, ticket, search, attachment, image, caption, content-link, and navigation configuration.
- `EndpointsRuntimeContext` supplies endpoint overrides for announcements, access codes, contact forms, FAQs, storage views, icons, and poster resolution.
- `PageTopicsContext` derives a page topic and page address from the host pathname, allowing FAQ and assistant surfaces to agree without receiving topic props.

Optional hooks return `null` when a provider is absent. Strict hooks throw immediately, which makes missing configuration visible in chat, contact, and other required flows.

### Data And State Flow

```mermaid
sequenceDiagram
    participant Host as "Host Provider"
    participant Hook as "Consumer Hook"
    participant Router as "Router Or URL Shim"
    participant API as "Configured API"
    participant View as "UI Surface"

    Host->>Hook: Provide runtime or endpoint values
    Hook->>Router: Read pathname and search parameters
    Hook->>API: Fetch or submit using resolved endpoint
    API-->>Hook: Return data or error
    Hook-->>View: Expose stable state and callbacks
    View->>Hook: Write filters, pagination, or user actions
    Hook->>Router: Push or replace URL state
```

## Runtime Contexts

### Assistant Runtime

`AssistantRuntime` describes what an ask surface can do without coupling that surface to a particular chat implementation. `available` gates rendering. `name` and `icon` identify the assistant. `askPromptsUrl` points to the host's question catalog, while `open` receives an `AssistantOpenRequest` containing an optional prompt and topic. `onAsk` receives the prompt identifier and topic for analytics.

The nearest provider wins. This supports page regions with their own embedded chat: all ask surfaces below that provider open the nearest chat rather than requiring individual prop plumbing. With no provider, or with `available: false`, ask surfaces are intentionally inert.

### Chat Runtime

`ChatRuntime` is the main embedding contract for the chat panel. Its endpoint group includes:

- Streaming chat, commands, history, conversation lists, document search, and link resolution.
- Ticket-agent and ticket live-stream endpoints.
- Empty-state and per-agent configuration.
- Entity-card list resolution.
- Attachment upload, attachment viewing, and server-resolved identity.
- Image proxy, Open Graph placeholder, captions, and optional Supabase storage origin.

Its navigation group distinguishes `host` mode from `embed` mode. Host mode delegates same-tab routing to `navigate`. Embed mode resolves relative URLs against `defaultContentOrigin` and opens cross-context destinations in a new tab. `openExternal` must remain synchronous so browsers do not block a new tab outside the original user gesture.

A `composeContentUrl` callback is the content-link authority for page views, chat cards, chips, and search results. Hosts should memoize the complete runtime value. Changing its object identity needlessly invalidates chat input, slash-command, and document-chat memoized consumers.

`useChatRuntime` is optional; `useRequiredChatRuntime` throws when chat internals render outside a provider.

### Endpoints Runtime

`EndpointsRuntime` centralizes non-chat paths. It supports announcement polling, access-code validation and consumption, contact submission, form-rescue drafts, private storage mirrors, FAQ retrieval, icon images, and YouTube poster resolution.

`useEndpointsRuntime` is appropriate for optional surfaces. `useRequiredEndpointsRuntime` is appropriate when a feature cannot function without a configured endpoint. Endpoint values should be memoized by hosts to avoid unnecessary effect re-registration and refetches.

### Page Topics

`PageTopicsProvider` establishes a host mount path, an optional explicit pathname, and a topic-stamp preference. `usePageTopic` derives the topic from the normalized path, while `usePageAddress` preserves the displayed address. `usePageTopicStamp` exposes the inherited display preference. Nested providers can override the base path or stamp behavior for a subtree.

## Framework And Embedding Shims

### Dynamic Loading

The dynamic shim defaults to `React.lazy`, which allows Vite, CRA, and other non-Next hosts to load library components. Those hosts must provide a `Suspense` boundary. A Next.js host can call `registerDynamic` once during initialization to delegate to the real `next/dynamic`, preserving SSR, loading, and prefetch behavior.

### Navigation

The navigation shim exposes the subset of `next/navigation` used by the library. A Next.js host registers the real hooks with `registerNavigation`. Without registration, the fallback reads `window.location`, uses `URLSearchParams`, and implements same-origin push and replace through the History API with a synthetic `popstate` event. Cross-origin or malformed URLs use browser navigation. Dynamic route parameters remain unavailable in the fallback and should be derived from the pathname by an embedder when required.

The registration API merges partial implementations, so a host can provide only the navigation functions it uses.

## NATS Realtime Layer

The NATS portion provides a browser-oriented WebSocket client, shared connection ownership, a React provider, and subscription hooks. The client lazily imports `nats.ws`, so the library remains safe to import in server bundles; connection use itself is guarded and requires a browser runtime.

```mermaid
flowchart TD
    Provider["NatsProvider"] --> Shared["Shared Connection Registry"]
    Shared --> Client["NatsClient"]
    Client --> Publish["Publish And Request"]
    Client --> Subscribe["Subject Subscriptions"]
    Client --> JetStream["Ordered JetStream Consumer"]
    Subscription["useNatsSubscription"] --> Provider
    Subscription --> Subscribe
    Reconnect["Lifecycle And Backoff"] --> Shared
```

### NATS Client Contract

`NatsClient` supports:

- Byte, string, and JSON publishing.
- Byte, string, and JSON request/reply operations with timeout and headers.
- Queue subscriptions, maximum-message limits, and abort signals.
- Ordered JetStream subscriptions with replay, start-sequence, recovery, and caught-up callbacks.
- Status observation through `onStatus`.

`NatsClientOptions` maps browser-safe configuration to `nats.ws`, including servers, credentials, reconnect behavior, ping settings, inbox prefixes, connect timeout, and optional exponential backoff. Header objects are converted to native NATS headers only after the lazy module loads.

The status mapper uses exact NATS event values. Disconnects, stale connections, reconnecting events, errors, and successful reconnects are represented by the module's `NatsStatus` vocabulary. Ordered consumers report recreation separately from connection status because a consumer can be rebuilt while the WebSocket remains open.

### Shared Connections And Lifecycle

`shared-connection` maintains one shared connection per WebSocket URL. Reference counting prevents one mounted surface from closing another surface's socket. A short close grace period allows a remount to reuse the connection without an immediate teardown.

Only one lifecycle attached to a shared connection owns retry scheduling. Other lifecycles observe status and can take ownership if the current owner stops. This prevents duplicate dials and keeps failed-dial counts, pauses, terminal decisions, and backoff state attached to the connection rather than to one component.

Reconnect decisions can be `continue`, `pause`, or `terminal`. The default lifecycle uses fast retries, exponential delays, jitter, a failure pause, visibility and online resume signals, and a minimum pause duration. A terminal connection stays disconnected until a fresh acquire resets it.

### React Provider And Hooks

`NatsProvider` obtains a URL from `getWsUrl`, acquires the matching shared connection, starts its lifecycle, and exposes:

- `client` for direct operations.
- `status` and `isReady` for connection state.
- `reconnectionCount` for consumers that must resubscribe or refetch after recovery.
- `terminal` for a lifecycle that has stopped retrying permanently.

`useNats` requires a provider. `useOptionalNats` permits optional realtime behavior. `useNatsSubscription` subscribes only when a client is ready, unsubscribes on dependency changes, and resubscribes after `reconnectionCount` changes. The JSON variant decodes payloads and ignores malformed messages without taking down the subscription.

`useNatsClient` is the lower-level hook for callers that do not need `NatsProvider`. It creates a client when options are non-null, optionally connects on mount, reports status and errors, and closes the client on cleanup. Its `clientOptions` input should be memoized; changing its identity creates a new connection lifecycle.

## URL State And GraphQL Integration

The state hooks make filters, search, sorting, and pagination shareable through the URL while preserving host routing behavior.

### REST Parameters

`useApiParams` accepts a manual parameter schema and returns parsed `params`, `pendingParams`, `urlSearchParams`, and type-aware setters. It supports strings, numbers, booleans, arrays, objects, defaults, absent-value policy, prefixes, reset keys, and push-versus-replace history.

Important behavior includes:

- Empty and default values are omitted according to the shared URL inclusion rules.
- Array values use repeated URL keys.
- Prefixes isolate multiple tables on one page.
- Reset keys can clear cursor and page state in the same URL write as a filter change.
- A write queue preserves rapid successive updates before router commits arrive.
- Stable references reduce unnecessary consumer effects and memo invalidation.

### GraphQL Parameters

`useQueryParams` derives its schema from a GraphQL `DocumentNode`. It extracts variable definitions, optionally introspects the authenticated GraphQL endpoint, flattens input-object fields, applies custom mappings and defaults, validates URL-name conflicts, and converts URL state into GraphQL variables.

The supporting flow is:

1. `graphql-parser` maps GraphQL scalar and list wrappers to JavaScript-oriented types.
2. `GraphQLIntrospector` loads input-object fields and caches the introspection result in memory and local storage for 24 hours.
3. `flatten-schema` converts nested paths such as `filter.severity` into URL-facing parameters.
4. `url-converter` translates between repeated query keys and nested variables.
5. `useQueryParams` exposes readiness, loading, error, mutation, clearing, and reset operations.

If introspection is unavailable, scalar variables still work and nested inputs remain at the top-level object boundary rather than silently inventing field mappings.

### Cursor Pagination

`useCursorPager` composes URL state with Relay-style page information. It stores a cursor, display-only page index, and optional backward direction. Next navigation pushes history. Previous navigation chooses the safest available route: browser history, first page, server-side backward pagination, or no action.

The hook detects stale cursors when filters change, removes them without a new history entry, and exposes query variables plus footer props. `CURSOR_PAGER_KEYS` is intended for a filter hook's `resetKeys`, making a filter change and cursor reset one navigation.

`useCursorPaginationState` provides a simpler search-and-cursor abstraction for list screens. It coordinates debounced search, initial loading, URL synchronization, cursor reset, and caller-supplied fetch callbacks.

`useTablePagination` adapts either client-page state or server cursor state into the common pagination props consumed by table components.

## Platform, Content, And Form Data Hooks

### Platform Configuration

`usePlatformConfig` fetches `/api/config/platforms` once per browser session using module-level cache and an in-flight promise. It validates the envelope and tolerantly decodes alternate field names such as `value` or `name`, then returns full configurations, simple dropdown options, rich selectable options, loading state, and errors. `usePlatformByValue` and `useValidatePlatform` build on the same cache.

### Fetching And Downloads

`useSelfFetch` handles configured GET endpoints without requiring React Query. It supports SSR seed data, cancellation on URL changes, explicit reloads, loading scopes, and visibility-based revalidation.

`useDownloads` uses a page-lifetime external store keyed by endpoint so multiple download buttons share one request and one answer. `useVisitorDesktopDownload` combines that server projection with `useVisitorOs` to select the visitor's installer.

`useMeetingBooking` uses React Query for month-scoped availability and a non-retried booking mutation. Availability is deliberately refetched because it is volatile, while a same-page cache makes revisiting a month responsive. A re-entrant submit guard prevents two booking mutations from starting in the same tick.

### Form Rescue And Contact Submission

`useFormRescue` saves visible form progress locally and, when configured, to the host's draft endpoint. It debounces progress, performs a keepalive save when the page hides, restores resume-link data before local drafts, sanitizes values, and supplies attempt fields for final submission. `useRescuedForm` wires this behavior to `react-hook-form` by watching edits and restoring only empty fields.

`useContactSubmission` posts form data through the required endpoint runtime, reports success or failure with toasts, and optionally performs a delayed host-aware redirect. Successful responses do not require a JSON body.

### Authenticated Assets

The asset hooks distinguish native browser loads from bearer-authenticated loads:

- `useAuthedAsset` resolves host URLs, fetches bearer-protected assets into blob URLs, deduplicates requests, reference-counts consumers, and classifies retry conditions.
- `useAuthenticatedImage` provides the older configurable single-image cache with cookie or development bearer authentication.
- `useBatchImages` fetches multiple images concurrently and returns original-to-blob URL mappings.
- `useAgentIdentities` uses React Query to share server-provided agent icons and applies credential-aware retry rules.
- `useClaudeMirrorSrc` probes and revalidates host-provided mirrors for Claude artifacts.
- `useImageFallback` advances through a URL candidate chain without mutating the DOM.
- `useOgPlaceholderUrl` resolves branded placeholder URLs through the chat runtime rather than receiving an ad hoc builder.

## UI, Accessibility, And Browser-State Hooks

### Visibility, Motion, And Timing

`useNearViewport` shares one `IntersectionObserver` per root margin and threshold, fires once, and unobserves after the first qualifying intersection. `useInView` tracks both entering and leaving the viewport and uses stepped thresholds to avoid missed reports during fast scrolling.

`useAutoplay` combines viewport state, tab visibility, reduced-motion preference, pointer holds, and keyboard focus. It does not use hover as a pause mechanism. `useScenarioPlayer` builds on it and `useResumableTimeout` to play scripted scenarios while preserving elapsed time across interruptions.

`useMarqueeEngine` provides the single animation engine for scrolling and transformed marquees. It maintains a floating-point position, smooth velocity envelope, seam wrapping, external-position resynchronization, and glide distances.

### Focus, Navigation, And Layout

`useFocusTrap` provides initial focus, optional Tab containment, Escape handling, and guarded focus restoration for overlays. The container must be script-focusable with `tabIndex={-1}`.

`useNavMenus` manages one open disclosure menu, hover intent, pointer-outside closing, Escape focus restoration, and pathname-based closing.

`useStickyToolbar` measures a conditional toolbar and publishes its height as a CSS custom property for a sticky table header. `useViewportCollisionPadding` observes native safe-area and keyboard insets, combines them with the composer dock, and returns Radix-compatible collision padding.

`useResizablePanelSize` stores only an explicit user choice. The rendered size is derived from the current available room and clamped bounds, so a temporary narrow viewport does not overwrite the user's preferred size.

### Browser Persistence And Interaction

`useLocalStorage` provides validated, cross-tab-synchronized local storage with a state-like setter. `useOnboardingState` persists completed, skipped, dismissed, and reset onboarding state and listens for custom storage update events.

`useNotificationPermission` tracks browser notification support and permission changes, including focus and visibility fallbacks. `useSearch` debounces input, enforces a minimum query length, maps results, cancels stale work, and exposes loading and error state. `useCopyToClipboard` wraps the Clipboard API with success and failure toasts.

`useAutoLimitTags` measures real CSS widths with `ResizeObserver` to calculate visible chips and overflow badges. `useIsTruncated` measures actual clipping before enabling a tooltip. `useScrollToHash` waits for lazy content, accounts for sticky headers, and avoids treating scroll-spy hashes as navigation.

### Theme And Interaction Compatibility

`useDynamicTheming` manages a small theme model and follows the system dark-mode preference. `useDynamicThemeContext` is a compatibility stub for hosts that supply a richer theme implementation; it preserves the expected API shape while leaving advanced operations as no-ops. `useInteractiveState` provides a compatibility state shape for hover, focus, press, and active states.

## Integration Guidance

### Host Setup

A host should configure framework shims and runtime contexts once near the application root. A typical setup includes:

```typescript
registerDynamic(nextDynamic);
registerNavigation({
  useRouter,
  usePathname,
  useSearchParams,
  useParams,
  redirect,
  permanentRedirect,
  notFound,
});
```

The host should then mount the contexts needed by its surfaces. Chat consumers require `ChatRuntimeContext`; required endpoint consumers require `EndpointsRuntimeContext`; realtime consumers require `NatsProvider`.

### Memoization Requirements

Memoize values and options that represent configuration rather than events:

- `ChatRuntime` and `EndpointsRuntime` provider values.
- NATS client options passed to `useNatsClient`.
- `getWsUrl`, endpoint builders, and navigation callbacks when their identity affects provider effects.
- Search schemas and callback-heavy option objects where a hook documents stable inputs.

Memoization prevents avoidable reconnections, refetches, effect teardown, and large subtree rerenders.

### Server And Browser Boundaries

Hooks that use browser APIs are client-only and are safe to import from server bundles only when they defer browser work until effects or explicit calls. The NATS client follows this rule by lazy-loading `nats.ws` and throwing only when a server-side caller attempts to connect. Framework shims provide server-safe fallback values, but hosts should register real routing behavior when they need framework navigation semantics.

### Error And Recovery Model

Most hooks expose errors as state so the consuming surface can choose its recovery UI. Realtime subscriptions isolate handler failures, authenticated assets classify retryable failures, and form rescue deliberately treats persistence as best effort so it cannot block submission. Strict provider hooks throw for configuration errors; optional hooks return no-op or null behavior when a feature is not configured.

## Published Package And Dependency Context

The repository publishes the frontend package `@flamingo-stack/openframe-frontend-core` at version `0.0.108`. The OpenFrame OSS Frontend consumes a prerelease build from the repository's package preview channel. The NATS Rust Client is an upstream repository dependency for the separately published Rust artifacts; the frontend NATS implementation uses the browser `nats.ws` client through a lazy import.

This module is therefore both a reusable UI library and an integration boundary: hosts supply routing, endpoint, identity, and authentication decisions, while the library supplies consistent state handling, accessibility behavior, data contracts, and realtime lifecycle management.

## Operational Checklist

- Mount the required runtime providers above every consumer that uses strict hooks.
- Register real Next.js dynamic and navigation implementations in Next.js hosts.
- Provide `defaultContentOrigin` whenever chat navigation runs in embed mode.
- Use synchronous external-opening callbacks for user-gesture navigation.
- Memoize provider values and NATS options.
- Pass a stable `clientOptions` object to `useNatsClient`.
- Resubscribe or refetch on NATS reconnection when persisted history may have gaps.
- Connect NATS only in browser-capable runtimes.
- Use cursor reset keys when filters and cursor pagination share a URL.
- Treat endpoint and identity data as server-owned configuration rather than client-supplied display identity.
- Provide a `Suspense` boundary when using the unregistered dynamic shim.
