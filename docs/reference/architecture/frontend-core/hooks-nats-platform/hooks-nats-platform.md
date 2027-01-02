# Hooks Nats Platform

The Hooks Nats Platform module contains React hooks that connect frontend components to two shared platform capabilities:

- NATS client lifecycle management through `useNatsClient`.
- Platform configuration loading and presentation through `usePlatformConfig`, `usePlatformByValue`, and `useValidatePlatform`.

The module is part of the `@flamingo-stack/openframe-frontend-core` package. It is intentionally small, but it sits at an important boundary: one hook manages a long-lived real-time transport, while the other turns an HTTP configuration response into stable filter and selector data for the user interface.

## Module Scope

The module currently contains two source files:

| Area | Source file | Primary responsibility |
| --- | --- | --- |
| NATS client hook | [`use-nats-client.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/nats/use-nats-client.ts) | Creates, observes, connects, and closes a shared NATS client from React lifecycle events. |
| Platform configuration hook | [`use-platform-config.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/platform/use-platform-config.ts) | Fetches, validates, caches, and transforms platform configuration records for UI consumers. |

The module consumes the lower-level NATS integration layer exposed from `src/nats` and platform utilities exposed from `src/utils/platform-config`. The hooks do not implement transport protocols or platform-option formatting themselves; they coordinate those capabilities with React state and effects.

## Architecture Overview

```mermaid
flowchart LR
    Consumer["React consumer"] --> NatsHook["useNatsClient"]
    Consumer --> PlatformHook["usePlatformConfig"]

    NatsHook --> NatsFactory["createNatsClient"]
    NatsFactory --> SharedNats["NATS integration layer"]
    NatsHook --> NatsState["status, connection, and error state"]

    PlatformHook --> PlatformApi["/api/config/platforms"]
    PlatformApi --> Decoder["runtime payload decoder"]
    Decoder --> PlatformCache["module-level platform cache"]
    PlatformCache --> PlatformTransforms["platform option utilities"]
    PlatformTransforms --> PlatformState["configs and selectable options"]
```

The two paths are independent at runtime. NATS state is driven by client status events, whereas platform state is driven by a one-time HTTP request shared by all hook instances in the browser session.

## Component Inventory

### NATS Client Types

`UseNatsClientOptions` contains the lifecycle option exposed by the hook:

- `autoConnect?: boolean` — defaults to `true`; when enabled, the client connects after the hook is mounted and closes when the effect is cleaned up.

`UseNatsClientResult` provides the observable result of the hook:

- `client` — the created `NatsClient`, or `null` when no client options were supplied.
- `status` — the current `NatsStatus` value.
- `isConnected` — a convenience boolean equivalent to `status === 'connected'`.
- `lastError` — the most recent connection or status error, if one was reported.

### Platform Configuration Result

`UsePlatformConfigResult` exposes four categories of data:

- `platforms` — normalized `PlatformConfig` records.
- `platformOptions` — simplified options created by `platformOptionsOf`.
- `selectableOptions` — richer selector records, including presentation metadata, created by `transformPlatformConfigsToOptions`.
- `isLoading` and `error` — request lifecycle state.

The module also exports `PLATFORM_OPTIONS_SKELETON_COUNT`, whose value is `3`. UI filters can use this value while the platform request is pending.

## NATS Client Lifecycle

### Client Creation

`useNatsClient` accepts `NatsClientOptions | null`. The client is created with `createNatsClient` inside `useMemo`:

- `null` options produce no client and no connection effect.
- A non-null options object produces a client instance.
- The caller should memoize `clientOptions`; otherwise, a new object identity can recreate the client and restart the connection lifecycle on every render.

The hook keeps its connection status and error state in React state. When the client identity changes, it synchronously resets the status to `disconnected` and clears the previous error. This prevents status from one client from being displayed for a newly created client.

### Connection and Cleanup Flow

```mermaid
sequenceDiagram
    participant Component as "React component"
    participant Hook as "useNatsClient"
    participant Client as "NATS client"
    participant Transport as "NATS integration layer"

    Component->>Hook: Render with memoized client options
    Hook->>Client: createNatsClient(options)
    Hook->>Client: Register onStatus listener
    Hook->>Client: connect() when autoConnect is enabled
    Client->>Transport: Establish shared WebSocket connection
    Transport-->>Client: Emit status event
    Client-->>Hook: status and event data
    Hook-->>Component: client, status, isConnected, lastError
    Component->>Hook: Unmount or replace client
    Hook->>Client: Remove status listener
    Hook->>Client: close()
```

The effect subscribes to `client.onStatus` before attempting to connect, so connection transitions and errors can update the hook state. A rejected `connect()` call is also captured directly and converted into `error` state. Cleanup removes the listener and closes the client; close failures are intentionally ignored during teardown.

### Status Semantics

The hook starts with `disconnected`. It reports `isConnected` only for the exact `connected` status. If a status event has status `error`, its event data becomes `lastError`. A rejected connection attempt also becomes `lastError`, and the hook explicitly sets the status to `error`.

The status listener does not replay the current client status when it is attached. For that reason, the hook resets state when swapping clients instead of waiting for the effect to observe a future event. This avoids stale status and error values from the previous client.

### Manual Connection Mode

Setting `autoConnect` to `false` still creates and returns the client, and it still installs status observation. It only suppresses the automatic `connect()` call. Consumers can then use the returned client to control connection timing while retaining lifecycle cleanup from the hook.

## Platform Configuration Loading

### Request Boundary

`usePlatformConfig` requests `/api/config/platforms` without a React Query dependency. The response is accepted in either of these shapes:

- An array of platform rows.
- An envelope containing a `platforms` property whose value is an array.

The decoder rejects non-array payloads. It also skips malformed rows that are not objects or do not provide a non-empty `value` or `name`. The decoder accepts alternate field names for compatibility:

- `value` or `name` supplies the platform value.
- `label` or `display_name` supplies the visible label.

Missing presentational fields receive safe defaults. For example, a missing description becomes an empty string rather than `undefined`.

```mermaid
flowchart TD
    Start["Hook mounts"] --> Cached{{"Cache available?"}}
    Cached -->|"Yes"| UseCache["Commit cached platform records"]
    Cached -->|"No"| InFlight{{"Fetch already running?"}}
    InFlight -->|"Yes"| AwaitFetch["Await shared fetch promise"]
    InFlight -->|"No"| Request["Fetch /api/config/platforms"]
    Request --> HttpOk{{"HTTP response successful?"}}
    HttpOk -->|"No"| Failure["Set error and stop loading"]
    HttpOk -->|"Yes"| Decode["Decode and normalize payload"]
    Decode --> Valid{{"Platform list valid?"}}
    Valid -->|"No"| Failure
    Valid -->|"Yes"| Save["Populate module cache"]
    Save --> Commit["Commit configs and clear loading"]
    UseCache --> Commit
    AwaitFetch --> Commit
```

### Module-Level Deduplication

Two module-level variables coordinate requests:

- `platformCache` stores the successful normalized array.
- `fetchPromise` stores the in-progress request so concurrent hook instances await the same operation.

The cache is populated only after decoding succeeds. Invalid responses are not cached, which allows a later mount to retry. Failed requests clear `fetchPromise` and set an `Error` value for consumers.

The hook also uses identity-aware state commits. When the component already initialized from the same cached array, it avoids scheduling an unnecessary state update. If another instance populated the cache between render and the effect, the effect still commits the newly available array.

### Derived UI Data

After loading, the hook derives two view-oriented collections:

1. `platformOptions` from `platformOptionsOf(platforms)` for simplified option consumers.
2. `selectableOptions` from `transformPlatformConfigsToOptions(platforms)` for controls that need icons and colors.

The hook returns the normalized records as well, allowing consumers to choose between complete configuration data and presentation-specific options without issuing another request.

## Convenience Hooks

### `usePlatformByValue`

`usePlatformByValue(value)` calls `usePlatformConfig` and returns the first platform whose `value` matches the supplied string. It returns `undefined` while no matching platform is available, including during loading or when the value is invalid.

### `useValidatePlatform`

`useValidatePlatform(value)` calls `usePlatformConfig` and returns whether any loaded platform has the supplied value. It is useful for guarding filters or route-derived platform selections against the server-provided configuration.

Both convenience hooks share the same module-level cache because they delegate to `usePlatformConfig`; they do not perform independent requests.

## Error Handling and Recovery

The module uses different error strategies for its two responsibilities:

- NATS errors remain observable through `lastError` and the `error` status. The hook does not silently retry or hide connection failures; retry behavior belongs to the underlying NATS integration layer or the consuming component.
- Platform HTTP failures and malformed payloads become `Error` values, stop the loading state, and leave the successful cache untouched. Because failed data is not cached, a subsequent hook mount can try again.
- Client close failures during React cleanup are ignored because teardown should not surface an asynchronous close exception after the component has been removed.

## Integration Guidance

### NATS Consumers

- Memoize `NatsClientOptions` before passing them to `useNatsClient`.
- Use `isConnected` for simple UI gating, and use `status` when the interface needs to distinguish disconnected, connecting, or error states.
- Inspect `lastError` for diagnostics or user-facing connection feedback.
- Set `autoConnect` to `false` when the component must defer connection until an explicit user or application action.
- Treat the returned client as nullable and handle the case where configuration is not yet available.

### Platform Consumers

- Render loading placeholders using `PLATFORM_OPTIONS_SKELETON_COUNT` while `isLoading` is true.
- Check `error` before assuming that platform options are available.
- Prefer `platformOptions` for basic filters and `selectableOptions` when visual metadata is required.
- Use `usePlatformByValue` when a complete normalized configuration record is needed.
- Use `useValidatePlatform` to validate externally supplied platform values.

## Dependency Relationships

```mermaid
flowchart TD
    HooksModule["Hooks Nats Platform"] --> NatsClientHook["useNatsClient"]
    HooksModule --> PlatformConfigHook["usePlatformConfig"]
    NatsClientHook --> NatsModule["src/nats: NatsClient and createNatsClient"]
    PlatformConfigHook --> PlatformTypes["src/types/platform: PlatformConfig and PlatformOption"]
    PlatformConfigHook --> FeatureTypes["src/components/features: SelectableOption"]
    PlatformConfigHook --> PlatformUtils["src/utils/platform-config: option transforms"]
    NatsModule --> NatsWebSocket["NATS WebSocket transport"]
    PlatformConfigHook --> PlatformEndpoint["/api/config/platforms"]
```

The module therefore belongs to the frontend-core package's integration layer rather than to a standalone backend service. Its public behavior is the combination of React lifecycle semantics, the NATS client contract, the platform configuration endpoint contract, and the shared platform transformation utilities.

## Operational Considerations

- The platform cache lasts for the lifetime of the JavaScript module instance. A full page reload resets it.
- A successful platform response is shared by all hook instances in that browser session, reducing duplicate configuration requests.
- A malformed response is deliberately treated as a failed request rather than being retained in the cache.
- Replacing NATS client options closes the old client through effect cleanup and reports a fresh disconnected state for the new client.
- The module does not define authentication, authorization, NATS subjects, JetStream consumers, or platform endpoint implementation. Those concerns belong to the lower-level integration modules and the API boundary that supplies the configuration response.

## Source Components

- `UseNatsClientOptions` and `UseNatsClientResult` are defined in `openframe-frontend-core/src/hooks/nats/use-nats-client.ts`.
- `UsePlatformConfigResult` is defined in `openframe-frontend-core/src/hooks/platform/use-platform-config.ts`.
- The same platform hook file also defines `PLATFORM_OPTIONS_SKELETON_COUNT`, the payload decoder, the cache coordination, `usePlatformConfig`, `usePlatformByValue`, and `useValidatePlatform`.
