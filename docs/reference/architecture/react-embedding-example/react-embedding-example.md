# React Embedding Example

The React Embedding Example module adapts the shared OpenFrame frontend library for an embedded chat experience. Its primary responsibility is to provide the assistant identity and runtime contract that shared “ask” surfaces consume, while keeping identity, content requests, authentication, and chat opening behavior under the host embed’s control.

The module is intentionally small. It contains two TypeScript source concerns:

- `src/providers/assistant-identity.tsx` resolves the assistant name and icon, then exposes an `AssistantRuntimeContext` provider.
- `src/vite-env.d.ts` declares the Vite environment contract used to configure the public hub origin.

The implementation is part of the `@flamingo-stack/openframe-frontend-core` integration surface. The library supplies the shared UI components, chat configuration hook, runtime context, authenticated fetch helper, and entity-icon rendering used here; the embedding module supplies host-specific endpoints and the host-specific chat opener.

## Purpose and Scope

The React Embedding Example module solves four integration problems:

1. **Server-owned identity** — the displayed assistant name and glyph come from platform configuration rather than hard-coded embed defaults.
2. **Fallback identity discovery** — when chat configuration is incomplete, the module looks up the administrator-facing AI agent.
3. **Shared-surface integration** — FAQ cards and other library-owned “ask” surfaces receive a stable runtime contract through `AssistantRuntimeContext`.
4. **Embed-specific navigation** — clicking an ask surface invokes `openEmbedChat`, rather than allowing the shared library to assume a standalone chat route.

It does not define the underlying chat transport, authentication implementation, or API route constants. Those responsibilities are delegated to the shared frontend library and the local endpoint configuration imported as `EP`.

## Architecture Overview

The module sits between the host application, the shared frontend library, and platform content APIs. Identity resolution is server-first, while chat opening remains local to the embedding application.

```mermaid
flowchart LR
    Host["Embedded React host"] --> Provider["AssistantRuntimeProvider"]
    Provider --> Identity["useAssistantIdentity"]
    Identity --> EmptyState["useEmptyStateConfig"]
    EmptyState --> Content["Content proxy"]
    Identity --> AgentQuery["React Query fallback"]
    AgentQuery --> AgentApi["Admin AI-agent endpoint"]
    Identity --> Runtime["AssistantRuntimeContext"]
    Runtime --> AskSurfaces["Shared ask surfaces"]
    Runtime --> EmbedOpener["openEmbedChat"]
    EmbedOpener --> HostChat["Embed chat shell"]
```

### Main Participants

| Participant | Responsibility |
| --- | --- |
| `AssistantRuntimeProvider` | Supplies the runtime value consumed by shared ask surfaces. |
| `useAssistantIdentity` | Combines platform chat configuration with the administrator-agent fallback. |
| `useEmptyStateConfig` | Reads the configured chat identity through the content proxy. |
| `fetchAssistantAgent` | Reads and filters the fallback agent by the `admin` audience. |
| `AssistantRuntimeContext` | Carries availability, identity, prompts URL, and the open action into shared components. |
| `openEmbedChat` | Opens the embed’s chat experience when a user selects an ask action. |
| `ImportMetaEnv` | Describes the optional Vite environment value for the public hub origin. |

## Identity Resolution

`useAssistantIdentity` follows a deliberate precedence order:

1. Read the platform’s configured chat identity through `useEmptyStateConfig(EP.emptyState)`.
2. Wait until that request has loaded.
3. If either the configured name or icon is missing, enable the fallback agent query.
4. Request the agent list through `embedAuthedFetch` and select the agent whose audience is `admin`.
5. Prefer the configured chat name and icon, then fall back independently to the agent’s name and icon.
6. Render the selected icon as one memoized `EntityIcon` element.

The fallback query is enabled only after the platform configuration is known to be incomplete. This prevents an unnecessary agent request when the platform already supplies a complete identity.

```mermaid
flowchart TD
    Start["Identity hook starts"] --> ReadConfig["Read empty-state chat configuration"]
    ReadConfig --> Loaded{{"Configuration loaded?"}}
    Loaded -->|"No"| Loading["Return loading-compatible identity"]
    Loaded -->|"Yes"| Complete{{"Name and icon both configured?"}}
    Complete -->|"Yes"| UseConfig["Use configured name and icon"]
    Complete -->|"No"| ReadAgent["Read admin-audience agents"]
    ReadAgent --> AgentFound{{"Matching agent found?"}}
    AgentFound -->|"Yes"| Merge["Fill missing values from agent"]
    AgentFound -->|"No"| Partial["Keep configured values or null"]
    UseConfig --> Render["Memoize icon element"]
    Merge --> Render
    Partial --> Render
    Loading --> Render
    Render --> Result["Return AssistantIdentity"]
```

### Configuration Source

The first source is the platform’s empty-state chat configuration. The implementation uses the same configuration request as the shared chat panel, which allows the configured identity to remain consistent across the embed and the library’s own chat surfaces. The endpoint is supplied by `EP.emptyState`; the source code documents it as the `/api/docs/empty-state` content-proxy request.

The configuration is authoritative when present:

- `config.name` wins over the fallback agent name.
- `config.icon` wins over the fallback agent icon.
- A missing name does not prevent a configured icon from being used.
- A missing icon does not prevent a configured name from being used.

### Agent Fallback

The fallback reads `EP.aiAgents` using an authenticated request relative to the current embed origin. The response is expected to contain an optional `agents` array. The query selects the first agent with audience `admin`, matching the host’s `ASSISTANT_AUDIENCE` value.

A non-successful HTTP response throws an error rather than being interpreted as “no agent.” This preserves React Query’s retry and error semantics and avoids caching a failed server read as a valid empty identity.

The fallback query has an infinite stale time. Once obtained, the agent identity is not repeatedly refreshed during the lifetime of the mounted provider.

## Runtime Provider

`AssistantRuntimeProvider` is the integration boundary for shared “ask” surfaces. It performs three operations:

1. Resolve the current name and icon with `useAssistantIdentity`.
2. Build an `AssistantRuntime` value containing:
   - `available: true`
   - the resolved `name`
   - the resolved `icon`
   - `askPromptsUrl: EP.askPrompts`
   - `open: openEmbedChat`
3. Provide that value through `AssistantRuntimeContext`.

The runtime object is memoized on `name` and `icon`. This keeps the context value stable while the identity is unchanged and ensures consumers update when server-provided identity data arrives.

The provider always reports the assistant as available. Availability therefore represents the embedding module’s ability to offer the assistant surface, not the success of an individual identity request. During loading, the name can be `null` and the icon can be `undefined`; shared consumers can render their loading or packaged-mark behavior accordingly.

```mermaid
sequenceDiagram
    participant Host as "Embedded host"
    participant Provider as "AssistantRuntimeProvider"
    participant Config as "Empty-state config"
    participant Agent as "Admin agent endpoint"
    participant Surface as "Shared ask surface"

    Host->>Provider: Mount provider
    Provider->>Config: Read configured identity
    Config-->>Provider: Name and icon, or missing fields
    alt Identity is incomplete
        Provider->>Agent: Read agents with authenticated fetch
        Agent-->>Provider: Agent list
    else Identity is complete
        Config-->>Provider: Use configured identity
    end
    Provider->>Surface: Provide runtime context
    Surface->>Provider: Invoke open action
    Provider-->>Host: Delegate to embed chat opener
```

## Component Responsibilities

### `AgentIdentity`

`AgentIdentity` is an internal data shape for the fallback agent response. It contains:

- `name` — the agent’s display name.
- `audience` — the audience used to select the correct agent.
- `icon` — an `EntityIconValue`, or `null` when no glyph is configured.

This shape is intentionally separate from the public `AssistantIdentity` return type. The former describes server data; the latter describes render-ready values for shared React consumers.

### `useAssistantIdentity`

`useAssistantIdentity` is the main identity hook. It combines two asynchronous inputs and returns a small presentation contract:

```typescript
interface AssistantIdentity {
  name: string | null
  icon: ReactNode | undefined
}
```

The hook uses `useMemo` to create the icon node only when the selected icon changes. The rendered node uses a fixed size of `32` and the `size-full` class so the shared launcher or ask card can control its containing layout.

### `AssistantRuntimeProvider`

`AssistantRuntimeProvider` makes the resolved identity available to all descendants. It is intended to wrap the part of the embed that renders shared ask-capable components. The provider does not mount the chat itself; the source comments identify the chat shell as being mounted separately through the embed’s `AskAi` surface.

### `ImportMetaEnv` and `ImportMeta`

The Vite declaration file extends the standard Vite client types with an optional `VITE_HUB_ORIGIN` value. The value is documented as the public hub origin for new-tab content links in embed mode.

The declaration affects type checking only. It does not read the environment variable, validate it, or apply a default. Runtime consumers must decide how to use the optional value.

## Request and Error Behavior

The identity flow has distinct behavior for configuration and fallback requests:

- The empty-state request is managed by the shared `useEmptyStateConfig` hook.
- The fallback agent request uses `useQuery` with the endpoint included in its query key.
- The fallback request is disabled until the configuration request has loaded and at least one identity field is missing.
- An HTTP failure from the agent endpoint throws an error.
- A successful response with no matching `admin` agent produces no fallback identity.
- Missing values remain `null` or `undefined`, allowing the shared library’s existing presentation behavior to apply.

This distinction is important: an unavailable endpoint is not silently converted into a successful “no agent” result.

## Integration Contract

The embedding host must provide or preserve the following assumptions:

- `EP.emptyState` identifies the platform chat-configuration request.
- `EP.aiAgents` identifies the authenticated agent-list request.
- `EP.askPrompts` identifies the prompt source consumed by shared ask surfaces.
- `openEmbedChat` opens the embed’s chat experience.
- The content proxy and authenticated fetch path are available from the host origin.
- The component tree that needs ask behavior is below `AssistantRuntimeProvider`.

The module depends on these shared frontend exports:

- `EntityIcon` and `EntityIconValue` for identity glyph rendering.
- `useEmptyStateConfig` for platform chat identity.
- `AssistantRuntimeContext` and `AssistantRuntime` for shared-surface integration.
- `embedAuthedFetch` for authenticated host-origin requests.

The module is therefore an adapter rather than a replacement for the shared chat system. It supplies host-specific identity and opening behavior while reusing the library’s common rendering and context contracts.

## Data Flow Summary

```mermaid
flowchart LR
    Config["EP.emptyState"] --> ConfigHook["useEmptyStateConfig"]
    ConfigHook --> ConfigValue["Configured name and icon"]
    ConfigValue --> Merge["Identity merge"]
    Missing["Missing identity field"] --> Enable["Enable fallback query"]
    Enable --> Agents["EP.aiAgents"]
    Agents --> Fetch["embedAuthedFetch"]
    Fetch --> Filter["Select audience admin"]
    Filter --> Merge
    Merge --> Icon["EntityIcon node"]
    Merge --> RuntimeValue["AssistantRuntime"]
    Icon --> RuntimeValue
    RuntimeValue --> Context["AssistantRuntimeContext"]
    Context --> Surfaces["FAQ and other ask surfaces"]
    Surfaces --> Open["openEmbedChat"]
```

## Operational Considerations

### Identity Consistency

Do not add a second hard-coded assistant name or icon in the embed. The provider exists specifically to keep the launcher, FAQ ask card, and other ask surfaces aligned with platform configuration.

### Partial Configuration

The implementation supports partial platform configuration. A configured name can be combined with an agent fallback icon, and a configured icon can be combined with an agent fallback name. Treating the fields independently avoids discarding valid administrator configuration.

### Query Lifecycle

The fallback query uses `staleTime: Infinity`, so changes to the administrator agent will not be observed until the query cache is invalidated or the provider lifecycle is restarted. If live identity updates become a requirement, the cache policy must be revisited deliberately.

### Navigation Ownership

Shared ask surfaces must invoke the runtime’s `open` callback. They should not independently navigate to a presumed standalone chat route, because the embed owns the chat-opening behavior.

## Summary

The React Embedding Example module is a focused integration layer for server-defined assistant identity in an embedded React experience. It reads the configured chat identity first, selectively falls back to the administrator-facing AI agent, memoizes a render-ready icon, and exposes the result through the shared assistant runtime context. Vite environment declarations complete the module by documenting the optional hub-origin configuration used by embed-mode content links.
