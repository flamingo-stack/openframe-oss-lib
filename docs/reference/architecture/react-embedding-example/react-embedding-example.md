# React Embedding Example

## Overview

The React Embedding Example module adapts the OpenFrame frontend library's assistant experience for an embedded application. Its primary responsibility is to provide a server-backed assistant identity and connect shared frontend-core ask surfaces to the embed application's own chat opener and content proxy routes.

The module deliberately does not define a display name or icon locally. Instead, it reads the configured identity from the platform and falls back to the administrator-facing AI agent only when the platform has not configured a complete identity. This keeps the launcher, FAQ ask card, and other assistant entry points consistent with the server configuration.

The module also provides the Vite environment typing needed to configure a public hub origin for embed-mode content links.

## Module Responsibilities

- Resolve the assistant's display name and glyph from platform configuration.
- Reuse the chat panel's empty-state configuration request through `useEmptyStateConfig`.
- Fall back to the administrator-audience AI agent when the configured chat identity is incomplete.
- Expose a stable `AssistantRuntime` to shared OpenFrame frontend components.
- Route assistant prompts through the embed's content proxy.
- Route assistant launches through the embed-specific `openEmbedChat` function.
- Type the optional `VITE_HUB_ORIGIN` Vite environment variable.

## Architecture Overview

The module sits between server-backed embed endpoints and reusable frontend-core assistant components. The identity provider owns configuration lookup, while the runtime provider translates that result into the shared assistant runtime contract.

```mermaid
flowchart TD
    Platform["Platform Configuration"] --> EmptyState["/api/chat/empty-state"]
    Platform --> Agents["/api/ai-agents"]
    EmptyState --> Identity["useAssistantIdentity"]
    Agents --> Identity
    Identity --> Runtime["AssistantRuntimeProvider"]
    Runtime --> Context["AssistantRuntimeContext"]
    Context --> AskSurfaces["Shared Ask Surfaces"]
    Runtime --> Prompts["/content Proxy for Ask Prompts"]
    Runtime --> Opener["Embed Chat Opener"]
```

### Runtime Boundary

`AssistantRuntimeProvider` is the integration boundary for shared frontend-core components. It publishes a runtime with the following behavior:

| Runtime field | Source or behavior |
| --- | --- |
| `available` | Always `true` for this embed. |
| `name` | Platform chat identity, then the administrator AI agent, then `null` while unavailable. |
| `icon` | Platform chat identity, then the administrator AI agent, then `undefined` when absent. |
| `askPromptsUrl` | The embed endpoint represented by `EP.askPrompts`. |
| `open` | The embed-specific `openEmbedChat` function. |

This prevents shared components from using the frontend library's default launcher behavior when the embed requires its own chat-opening flow.

## Assistant Identity Resolution

The identity resolution process has two server reads, evaluated in order.

1. `useEmptyStateConfig(EP.emptyState)` reads the platform's configured chat identity. The `name` and `icon` values are the preferred source because they are also used by the chat panel.
2. If the platform is loaded and either identity field is missing, `useQuery` calls `fetchAssistantAgent` through `embedAuthedFetch`. The response is searched for the agent whose audience is `admin`.
3. The resolved name is selected with `config.name ?? agent?.name ?? null`.
4. The resolved icon is selected with `config.icon ?? agent?.icon ?? null`.
5. When an icon exists, it is rendered as an `EntityIcon` node with a 32-pixel size and full-size styling.

The fallback query is enabled only after the platform configuration has loaded and is known to be incomplete. This avoids an unnecessary agent request when the platform has already supplied the complete identity.

```mermaid
flowchart TD
    Start["Start Identity Resolution"] --> Load["Load Chat Empty-State Configuration"]
    Load --> Loaded{{"Configuration Loaded?"}}
    Loaded -->|"No"| Pending["Return Name as Null and No Icon"]
    Loaded -->|"Yes"| Complete{{"Name and Icon Configured?"}}
    Complete -->|"Yes"| ConfigIdentity["Use Platform Identity"]
    Complete -->|"No"| AgentQuery["Query Administrator AI Agent"]
    AgentQuery --> AgentResult{{"Agent Found?"}}
    AgentResult -->|"Yes"| Merge["Merge Platform and Agent Fields"]
    AgentResult -->|"No"| Merge
    ConfigIdentity --> Render["Render Assistant Runtime"]
    Merge --> Render
    Pending --> Render
```

### Error Handling and Query Semantics

`fetchAssistantAgent` treats a non-successful HTTP response as an error rather than as an empty result. This distinction is important because React Query can retry a failed read, while a successful response with no matching administrator agent is a valid empty fallback.

The AI-agent query uses:

- An `AbortSignal` supplied by React Query for cancellation.
- An authenticated fetch through `embedAuthedFetch`.
- A query key containing `assistant-agent` and the configured AI-agent endpoint.
- `enabled: needsAgent`, so the request is conditional.
- `staleTime: Infinity`, so the fallback identity is not repeatedly refetched during the session.

The empty-state configuration remains the authoritative source for any field it provides. The agent fallback fills only missing values.

## Runtime Provider

`AssistantRuntimeProvider` consumes `useAssistantIdentity` and memoizes the runtime object. The memoization dependencies are the resolved `name` and `icon`, so the context value changes when the server-backed identity changes but remains stable across unrelated renders.

The provider sets `available` to `true` because the embed always mounts an assistant surface. It supplies `EP.askPrompts` for prompt retrieval and `openEmbedChat` for opening the embedded chat. The latter is intentionally not replaced with a library default: the embed owns the navigation and mounting behavior for its chat experience.

```mermaid
sequenceDiagram
    participant Surface as "Shared Ask Surface"
    participant Context as "Assistant Runtime Context"
    participant Provider as "Assistant Runtime Provider"
    participant Chat as "Embed Chat Opener"

    Surface->>Context: Read assistant runtime
    Context-->>Surface: Return name, icon, prompts URL, and opener
    Surface->>Chat: Invoke embed opener
    Chat-->>Surface: Open embed chat experience
```

## API and Type Contracts

### `AgentIdentity`

The internal `AgentIdentity` contract represents the server response selected for the administrator audience:

- `name`: The agent's display name.
- `audience`: The agent audience used for selection.
- `icon`: An `EntityIconValue` or `null`.

The endpoint response is expected to contain an optional `agents` array. A missing array is treated as an empty collection, and no agent is selected.

### `AssistantIdentity`

The exported `AssistantIdentity` contract is tailored for React rendering:

- `name`: A string or `null` while no server identity is available.
- `icon`: A `ReactNode` or `undefined`; when present, it is already rendered as an `EntityIcon`.

The distinction between `null` and `undefined` communicates loading or absence without inventing a local default. The shared frontend library may display its packaged mark when no server glyph is supplied.

### `ImportMetaEnv`

The Vite declaration extends `ImportMetaEnv` with the optional `VITE_HUB_ORIGIN` property. It is documented as the public hub origin for new-tab content links in embed mode. The declaration is type-only and does not read, validate, or provide a runtime value.

## Dependencies and Integration Points

The module uses the following integration points from the OpenFrame frontend library and the local embed application:

| Dependency | Role |
| --- | --- |
| `@flamingo-stack/openframe-frontend-core/components` | Provides `EntityIcon` and `EntityIconValue`. |
| `@flamingo-stack/openframe-frontend-core/components/chat` | Provides the shared empty-state configuration hook. |
| `@flamingo-stack/openframe-frontend-core/contexts` | Provides `AssistantRuntimeContext` and the `AssistantRuntime` contract. |
| `@flamingo-stack/openframe-frontend-core/utils` | Provides authenticated embed fetch behavior. |
| `../components/ask-ai` | Provides the embed-specific chat opener. |
| `../config/endpoints` | Provides the configured empty-state, AI-agent, and prompt endpoint values. |
| Vite client types | Supplies the base `ImportMeta` and `ImportMetaEnv` declarations. |

The module depends on the shared frontend-core package at runtime but does not duplicate its chat UI. Its role is configuration and orchestration: it supplies identity, prompt routing, and open behavior to the shared surfaces.

## Data Flow

```mermaid
flowchart LR
    Config["Chat Configuration"] --> Resolve["Identity Resolver"]
    Agent["Administrator AI Agent"] --> Resolve
    Resolve --> Name["Resolved Name"]
    Resolve --> Icon["Resolved Icon Node"]
    Name --> Runtime["Assistant Runtime"]
    Icon --> Runtime
    PromptRoute["Prompt Endpoint"] --> Runtime
    OpenRoute["Embed Chat Opener"] --> Runtime
    Runtime --> Components["FAQ and Launcher Components"]
```

## Operational Considerations

### Configuration Consistency

The platform chat identity should be configured with both a name and an icon when possible. If either value is absent, the module performs the administrator-agent fallback lookup. Because fallback fields are merged independently, a configured platform name can coexist with an agent-provided icon, or vice versa.

### Authentication

Both server reads are made through the embed's authenticated request path. The AI-agent request explicitly passes an empty headers object in addition to its abort signal, leaving authentication and common request behavior to `embedAuthedFetch`.

### Caching

The empty-state hook is shared with the chat panel, which allows the application to reuse the same cached configuration request. The fallback AI-agent query has an infinite stale time and is only enabled when needed, limiting repeated identity reads.

### Failure Behavior

A failed AI-agent HTTP response is surfaced as a query error and is not converted into a valid empty identity. A successful response without an administrator agent produces no fallback values. In either case, the platform-provided fields remain usable when available.

## Source Component Summary

### Assistant Identity Provider

The `assistant-identity.tsx` source file contains the `AgentIdentity` interface, `fetchAssistantAgent`, the exported `AssistantIdentity` interface, `useAssistantIdentity`, and `AssistantRuntimeProvider`. Together, these definitions implement server-backed identity selection and runtime context integration.

### Vite Environment Declarations

The `vite-env.d.ts` source file references Vite's client declarations and adds the optional `VITE_HUB_ORIGIN` property to the embed's environment typing.

## Limitations

- The module does not define the endpoint values; those are supplied by the local endpoint configuration.
- The module does not implement the chat panel or the chat opener.
- The module does not provide a local identity default when both server sources are empty.
- The environment declaration does not guarantee that `VITE_HUB_ORIGIN` is set at runtime.
