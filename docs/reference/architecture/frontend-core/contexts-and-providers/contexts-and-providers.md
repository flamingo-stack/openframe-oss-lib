# Contexts And Providers

The Contexts And Providers module defines the runtime seams that let OpenFrame Frontend Core operate in both the hub application and embedded hosts. It centralizes endpoint configuration, chat behavior, assistant-launch behavior, page identity, page topics, and Help Center presentation choices without forcing those concerns through every component's props.

The module is part of the `frontend-core` library and is published with the `@flamingo-stack/openframe-frontend-core` package. Its contracts are intentionally small: hosts provide values at an application boundary, while deeply nested components and hooks consume them through React hooks or the page-record external store.

## Responsibilities

The module provides six related capabilities:

- **Assistant runtime** — describes whether an Ask Mingo surface can open chat, how prompts are sent, and which assistant identity and prompt source are shown.
- **Chat runtime** — supplies chat and supporting API endpoints, attachment configuration, navigation policy, identity configuration, and record URL behavior.
- **Endpoints runtime** — supplies non-chat API paths such as announcements, access codes, contact forms, FAQs, related content, storage, icons, and video posters.
- **Help Center title sizing** — gives all Help Center pages one host-selected heading size.
- **Page record state** — exposes the record represented by the currently visible page to chat and command surfaces.
- **Page topics** — derives a stable topic and display address from the current route for FAQ, quick-action, and topic-label surfaces.

## Architecture Overview

Providers are mounted near the host application's root. Consumers remain colocated with the feature that needs the value. React's nearest-provider rule allows an embedded region to override a root configuration, which is especially important when a page contains its own chat instance.

```mermaid
flowchart TD
    HostApp["Host Application"] --> RuntimeProviders["Runtime Providers"]
    RuntimeProviders --> AssistantProvider["Assistant Runtime Provider"]
    RuntimeProviders --> ChatProvider["Chat Runtime Provider"]
    RuntimeProviders --> EndpointProvider["Endpoints Runtime Provider"]
    RuntimeProviders --> TitleProvider["Help Center Title Provider"]
    RuntimeProviders --> TopicProvider["Page Topics Provider"]
    PageRecord["Page Record Component"] --> RecordStore["Page Record External Store"]
    AssistantProvider --> AskSurfaces["Ask Surfaces"]
    ChatProvider --> ChatTree["Chat Tree"]
    EndpointProvider --> APIConsumers["API Consumers"]
    TitleProvider --> HelpCenter["Help Center Pages"]
    TopicProvider --> TopicSurfaces["FAQ and Quick-Action Surfaces"]
    RecordStore --> ChatTree
```

## Provider Composition

The contexts are independent rather than being combined into one large provider. This lets a host configure only the capabilities it uses and prevents unrelated changes from invalidating all consumers. For example, an application can provide endpoint overrides without enabling chat, or can use page topics for FAQ content without changing navigation behavior.

```mermaid
flowchart LR
    Root["Application Root"] --> Endpoints["Endpoints Runtime"]
    Endpoints --> PublicContent["Announcements, Forms, FAQs"]
    Root --> Chat["Chat Runtime"]
    Chat --> ChatPanel["Chat Panel and Chat Hooks"]
    Root --> Assistant["Assistant Runtime"]
    Assistant --> Launchers["Ask Cards and Prompt Launchers"]
    Root --> Topics["Page Topics"]
    Topics --> ContextualContent["Page FAQ and Quick Actions"]
    Root --> Title["Help Center Title Size"]
    Title --> PageHeaders["Help Center Page Headers"]
    Root --> Record["Page Record State"]
    Record --> RecordAwareChat["Record-Aware Chat"]
```

## Runtime Selection Rules

The runtime contexts follow a consistent set of rules:

1. A provider supplies host-specific configuration.
2. A consumer uses the nearest provider in the React tree.
3. Optional hooks return `null`, `undefined`, or a default when configuration is absent.
4. Required hooks throw a descriptive error when a consumer cannot operate without configuration.
5. Provider values should be memoized by the host. Changing an object reference can cause downstream effects, memoized factories, and fetches to run again.

The page-record facility follows the same host-boundary idea but is not a React context. It uses `useSyncExternalStore` because a page can declare its record deep in the tree while the chat reads the latest record elsewhere.

## Assistant Runtime

The Assistant Runtime contract is defined by `AssistantRuntime` in `assistant-runtime-context.tsx`. It is the integration seam for Ask Mingo surfaces such as FAQ ask cards, prompt launchers, and assistant entry points.

### Assistant Runtime Data

- `available` indicates whether a mounted chat can receive an ask action. When it is false, ask surfaces should render nothing.
- `name` and `icon` describe the configured assistant. If no icon is supplied, consumers can use the packaged Mingo mark.
- `source` identifies the chat source targeted by the default open behavior.
- `askPromptsUrl` identifies the GET endpoint for contextual questions. Consumers can add `count`, `topic`, and excluded prompt IDs as query parameters.
- `open` accepts an `AssistantOpenRequest`, allowing a surface to open chat, send an optional prompt, start an optional playbook, and report a topic.
- `onAsk` receives an `AssistantAskEvent` for analytics after a question is sent.
- `askCard` overrides title, description, and question count copy for FAQ-adjacent cards.

The `AssistantOpenRequest` keeps a playbook separate from the prompt text. A host that cannot start a playbook can still send the question alone. `AssistantAskEvent` carries the prompt identifier and optional topic so analytics does not need to infer context from rendered text.

### Assistant Flow

```mermaid
sequenceDiagram
    participant Surface as "Ask Surface"
    participant Runtime as "Assistant Runtime"
    participant Chat as "Mounted Chat"
    participant Analytics as "Analytics Consumer"

    Surface->>Runtime: Read availability and prompt configuration
    Runtime-->>Surface: Return assistant runtime
    Surface->>Runtime: Request prompt list with topic
    Runtime-->>Surface: Return contextual prompts
    Surface->>Runtime: Open with prompt and optional playbook
    Runtime->>Chat: Open chat and submit request
    Runtime->>Analytics: Report prompt id and topic
```

The assistant context is deliberately separate from `ChatRuntime`. Chat runtime configures the chat panel itself; assistant runtime configures page surfaces that want to invoke that panel. A nested provider can therefore direct an Ask surface to a local embedded chat without changing the outer chat configuration.

## Chat Runtime

The Chat Runtime contract is defined by `ChatRuntime` in `chat-runtime-context.tsx`. It is the broadest host integration surface in the module and has four major sections: endpoints, navigation, content URL composition, and an optional source identifier.

### Chat Endpoints

The `endpoints` section includes the required values needed for chat operation:

- `chatStreamUrl` for streaming chat requests.
- `commandsUrl` for slash-command discovery.
- `buildListUrl` for entity-card list requests.
- `attachmentUploadUrl`, `attachmentViewUrlPrefix`, and `identityUrl` for attachment and server-resolved identity flows.

It also supports optional endpoint overrides for customer tickets, conversation lists, search, documentation link resolution, empty-state configuration, AI-agent configuration, image proxying, generated images, captions, and video storage. These optional values let an embedded host route requests through its reverse proxy instead of accidentally calling the hub directly.

The contract intentionally does not accept a client-side `user` field. Display identity is obtained through the server-resolved identity endpoint, keeping the greeting and authorization subject consistent.

### Navigation Policy

The `navigation` section separates host routing from embedding behavior:

- `mode: 'host'` lets the host's router or document navigator handle same-tab navigation.
- `mode: 'embed'` forces external navigation behavior and uses `defaultContentOrigin` when a relative URL needs a content origin.
- `navigate` is a synchronous host callback that can claim an in-app route.
- `openExternal` overrides new-tab behavior and must remain synchronous so browsers preserve the user gesture.
- `ownPage` identifies pages that belong to the current host.
- `opensTabs` allows a host such as a mobile shell to suppress new-tab actions.

`composeContentUrl` supplies the host's record-address rule where multiple platforms share one content surface. The optional `source` is used only when the client legitimately needs a priori platform knowledge, such as the hub's local-storage namespace.

### Required And Optional Reads

`useChatRuntime()` returns the current `ChatRuntime` or `null`. It is appropriate for optional consumers that can provide a no-op or fallback. `useRequiredChatRuntime()` throws when no provider exists and should be used inside chat internals that cannot function without endpoint and navigation configuration.

The error identifies the missing provider and explains how to wrap tests or Storybook stories. This makes missing root composition fail close to the actual misuse rather than producing an unrelated network error.

### Chat Runtime Flow

```mermaid
flowchart TD
    Consumer["Chat Consumer"] --> ReadRuntime["useChatRuntime or Required Hook"]
    ReadRuntime --> RuntimeValue["Chat Runtime Value"]
    RuntimeValue --> EndpointChoice["Choose Host or Proxy Endpoint"]
    RuntimeValue --> NavigationChoice["Choose Host or Embed Navigation"]
    RuntimeValue --> IdentityRequest["Resolve Server Identity"]
    EndpointChoice --> Request["Chat, Search, Ticket, or Attachment Request"]
    NavigationChoice --> LinkAction["Same-Tab Host Route or External Tab"]
    IdentityRequest --> AuthorizedUI["Identity-Aware Chat UI"]
```

## Endpoints Runtime

The Endpoints Runtime contract is defined by `EndpointsRuntime` in `endpoints-runtime-context.tsx`. It carries API paths used by shared content, forms, and public-facing UI outside the chat panel.

### Endpoint Groups

- `announcementsUrl` supports active announcement loading and refocus revalidation.
- `accessCode.validateUrl` and `accessCode.consumeUrl` support validation and redemption.
- `contactUrl` receives contact-form submissions.
- `formDraftsUrl` optionally enables server-backed form rescue and resume links.
- `storageViewBaseUrl` optionally enables private artifact and Claude embed storage views.
- `faqsUrl` supplies FAQ data for FAQ sections and shared Help Center pages.
- `relatedContentUrl` supplies related records for supported content pages.
- `iconsUrl` supplies server-rendered icon images for contexts where React cannot render the icon directly.
- `youtubePosterBaseUrl` resolves the sharpest available YouTube poster through the host server.

`useEndpointsRuntime()` is the optional read and returns `null` without a provider. `useRequiredEndpointsRuntime()` is for operations such as form submission and access-code validation that cannot proceed without configured paths.

### Endpoint Override Pattern

```mermaid
flowchart LR
    Host["Hub or Embedded Host"] --> Provider["Endpoints Runtime Provider"]
    Provider --> OptionalConsumer["Optional Consumer"]
    Provider --> RequiredConsumer["Required Consumer"]
    OptionalConsumer -->|"No provider: skip or fallback"| SafeBehavior["Graceful Behavior"]
    RequiredConsumer -->|"No provider: throw"| ConfigurationError["Actionable Configuration Error"]
    Provider --> Proxy["Host or Reverse-Proxy Paths"]
```

The runtime contains paths rather than request implementations. Components remain responsible for their own request shape and rendering. This keeps the provider useful across deployments without coupling it to a particular router, fetch client, or server framework.

## Help Center Title Size

`HelpCenterTitleSizeProviderProps` defines the provider input for Help Center title sizing. The context accepts `h1` or `h2` and defaults to `h1` when no provider is mounted.

`HelpCenterTitleSizeProvider` should normally be mounted once at the host root. All supported Help Center surfaces read `useHelpCenterTitleSize()` and pass the result to the shared page layout. A host using the unified Help Center header can retain the default `h1`; a host whose application shell uses a smaller page title can provide `h2`.

This prevents individual pages from hard-coding typography and keeps FAQ, legal, trust-center, release, onboarding, download, and documentation views visually consistent.

## Page Record State

The `PageRecord` component and `usePageRecord()` hook in `page-record.ts` provide record context without React props or a React context provider. A page declares a normalized URI such as `record://device/<id>` and an optional display name.

### Store Behavior

- Each mounted `PageRecord` receives a stable place value at first render.
- Records are normalized through the record-link helpers before entering the store.
- The mounted record with the highest place is treated as the page in front.
- Renaming a record updates the stored value while preserving its place.
- Unmounting removes the record and notifies subscribers.
- Server rendering returns `null` so the store does not leak browser state into the server render.

The name stays client-side and is used for commands such as a device-specific action. The URI is the canonical identity sent to chat-related consumers.

```mermaid
flowchart TD
    Page["Page"] --> Declare["Render PageRecord"]
    Declare --> Normalize["Parse and Normalize record URI"]
    Normalize --> Store["Stated Record Map"]
    Store --> Front["Select Highest Mounted Place"]
    Front --> Hook["usePageRecord"]
    Hook --> Chat["Record-Aware Chat or Command"]
    Declare --> Unmount["Unmount"]
    Unmount --> Remove["Remove Entry and Notify Subscribers"]
```

This design supports layouts, overlays, and nested page regions without passing a record through every intermediate component. It also avoids using ordinary insertion order, which could incorrectly make a renamed record appear to be the foreground page.

## Page Topics

`PageTopicsProviderProps` configures how a host maps its current address to a page topic. `PageTopicsProvider` can be nested and inherits `basePath` and `showTopic` from its nearest ancestor when those values are omitted.

### Topic Resolution

- `basePath` identifies where the host mounts the hub's pages, such as `/help-center`.
- `pathname` overrides the router pathname for prerendered or transitional subtrees.
- `showTopic` controls whether topic stamps are shown by default.
- `usePageTopic()` returns the normalized topic derived from the configured or router pathname.
- `usePageAddress()` returns the displayed page address.
- `usePageTopicStamp()` reports the inherited display preference.

When no provider exists, `usePageTopic()` and `usePageAddress()` return `undefined`, while `usePageTopicStamp()` returns `false`. This makes topic-aware surfaces safe to render outside a page-topics tree.

```mermaid
sequenceDiagram
    participant Host as "Host Router"
    participant Provider as "Page Topics Provider"
    participant Surface as "FAQ or Quick-Action Surface"
    participant TopicUtil as "Page Topic Utilities"

    Host->>Provider: Supply base path and optional pathname
    Surface->>Provider: Read page topic configuration
    Provider->>Host: Read pathname when no override exists
    Provider->>TopicUtil: Resolve topic and page address
    TopicUtil-->>Surface: Return topic and display address
    Surface-->>Surface: Render contextual content and optional stamp
```

The topic is derived from the route rather than passed independently to each surface. This keeps FAQ questions, chat quick actions, and topic labels aligned when the host changes its mount point.

## Integration Guidance

### Mounting Providers

A typical host should mount stable runtime values near the root of the application. The exact provider component is host-owned; this module supplies the contracts and hooks.

```tsx
import { ChatRuntimeContext } from '@flamingo-stack/openframe-frontend-core';
import { EndpointsRuntimeContext } from '@flamingo-stack/openframe-frontend-core';

export function AppProviders({ children }: { children: React.ReactNode }) {
  const chatRuntime = React.useMemo(() => buildChatRuntime(), []);
  const endpointsRuntime = React.useMemo(() => buildEndpointsRuntime(), []);

  return (
    <EndpointsRuntimeContext.Provider value={endpointsRuntime}>
      <ChatRuntimeContext.Provider value={chatRuntime}>
        {children}
      </ChatRuntimeContext.Provider>
    </EndpointsRuntimeContext.Provider>
  );
}
```

The example illustrates the value-stability requirement. Hosts should include only the dependencies that genuinely change the runtime object. A newly allocated value on every render can cause chat command bindings, streaming adapter factories, and endpoint-dependent effects to be recreated.

### Embedded Hosts

An embedded host should:

1. Set `navigation.mode` to `embed`.
2. Provide `defaultContentOrigin` for relative content addresses.
3. Route chat, ticket, search, documentation, attachment, caption, and image requests through the same reverse proxy when cross-origin access is required.
4. Supply `navigate` only when host-owned same-tab routing is intended.
5. Omit `user` configuration and rely on `identityUrl` for server-resolved identity.
6. Memoize each provider value.

### Tests And Storybook

Tests rendering chat internals directly must provide a `ChatRuntimeContext` value or a host runtime provider. Tests for required endpoint consumers must provide `EndpointsRuntimeContext` as well. Optional consumers can intentionally be rendered without providers to verify no-op or fallback behavior.

## Contract Summary

| Contract | Primary Consumers | Missing-Provider Behavior |
| --- | --- | --- |
| `AssistantRuntime` | Ask cards, prompt launchers, assistant surfaces | No assistant surface when unavailable or absent |
| `ChatRuntime` | Chat panel, chat hooks, navigation, attachments | `null` for optional hook, error for required hook |
| `EndpointsRuntime` | Announcements, forms, FAQs, related content, media helpers | `null` for optional hook, error for required hook |
| `HelpCenterTitleSizeProviderProps` | Help Center page layouts | Defaults to `h1` |
| `PageRecordProps` and `StatedPageRecord` | Record-aware chat and commands | No active record returns `null` |
| `PageTopicsProviderProps` and `PageTopicsValue` | FAQ, quick actions, topic labels | Undefined topic and address, topic stamp off |

## Design Principles

- **Host configuration, library behavior:** hosts choose paths and routing while shared components implement feature behavior.
- **Independent seams:** chat, assistant, endpoints, typography, topics, and record state can evolve independently.
- **Server-authoritative identity:** client-provided identity is intentionally excluded from chat runtime configuration.
- **Graceful optionality:** optional surfaces can render safely outside a provider tree.
- **Explicit failure for required capabilities:** required hooks fail with actionable provider errors.
- **Route-derived context:** page topics come from the address, preventing mismatched page labels and prompts.
- **Stable runtime identity:** memoized values protect the chat tree and endpoint consumers from avoidable work.
