# Nats Integration

The Nats Integration module provides the browser-facing NATS transport used by OpenFrame frontend features. It wraps `nats.ws` behind a typed client, exposes connection state through React context, coordinates shared WebSocket connections, and supplies subscription hooks that recover after reconnects.

The module is designed for browser and Tauri runtimes. The NATS dependency is loaded dynamically so the module can be imported safely by Next.js server bundles without attempting to create a WebSocket connection during server rendering.

## Purpose and Scope

Nats Integration covers four related responsibilities:

- **Client API:** publish, request, subscribe, and ordered JetStream operations using bytes, strings, or JSON.
- **Connection lifecycle:** connect, close, status mapping, exponential retry, pause and terminal policies, and connection ownership.
- **Shared connection management:** reuse one connection per WebSocket URL across multiple React consumers while delaying closure after the last release.
- **React integration:** provide connection state through `NatsProvider` and automatically manage ordinary subscriptions with `useNatsSubscription`.

The module does not define application-specific subjects or payload schemas. Those belong to consumers such as chat and other frontend features.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["Frontend Consumer"] --> Hook["useNatsSubscription"]
    Consumer --> Provider["NatsProvider"]
    Hook --> Context["Nats React Context"]
    Provider --> Shared["Shared Connection Registry"]
    Shared --> Lifecycle["Connection Lifecycle"]
    Lifecycle --> Client["NatsClient"]
    Client --> Dynamic["Dynamic nats.ws Import"]
    Dynamic --> WebSocket["NATS WebSocket Server"]
    Client --> JetStream["JetStream Ordered Consumer"]
```

### Main Components

| Source file | Responsibility |
| --- | --- |
| `openframe-frontend-core/src/nats/nats.ts` | Defines the transport contracts and implements the browser-side NATS client. |
| `openframe-frontend-core/src/nats/shared-connection.ts` | Maintains URL-keyed shared connections and drives reconnect behavior. |
| `openframe-frontend-core/src/nats/nats-provider.tsx` | Makes a shared client and lifecycle status available to React descendants. |
| `openframe-frontend-core/src/nats/use-nats-subscription.ts` | Bridges ordinary NATS subscriptions to React effects and reconnect events. |

## Runtime Boundaries

NATS connections are client-side only. `createNatsClient` checks for `window` immediately before connecting and throws a descriptive error when called without browser WebSocket support. Importing the module remains safe in server code because `nats.ws` is loaded only through a dynamic import.

The provider also tolerates an unavailable URL. A `getWsUrl` callback can return `null`, which means that no connection is acquired. This is useful while authentication or tenant discovery is incomplete. The provider re-evaluates the callback when `urlRevision` changes because it does not subscribe to external authentication state itself.

## Nats Client API

### Connection Configuration

`NatsClientOptions` maps application settings to `nats.ws` connection options. It supports one or more server URLs, a monitoring name, token or user/password authentication, connection timeout, reconnect-related settings, ping health checks, and an optional inbox prefix.

The shared-connection layer normally disables the underlying library reconnect mechanism and owns retries itself. This gives all consumers of a URL one coordinated retry schedule instead of allowing each client or hook to reconnect independently.

### Publish and Request Operations

`NatsClient` exposes three encodings for each operation:

- `publishBytes`, `publishString`, and `publishJson` send fire-and-forget messages.
- `requestBytes`, `requestString`, and `requestJson` implement request/reply with a configurable timeout.
- `NatsPublishOptions` and `NatsRequestOptions` allow NATS headers to be supplied either as a record or as native NATS headers.

String and JSON methods use codecs from `nats.ws`. Encoding failures and asynchronous publish failures are reported through the client status stream as `error` events.

### Ordinary Subscriptions

`subscribeBytes`, `subscribeString`, and `subscribeJson` consume a subject through an async iterator. A subscription can:

- join a queue group for load balancing;
- stop after a maximum number of messages;
- stop through an `AbortSignal`; and
- be explicitly cancelled through `NatsSubscriptionHandle.unsubscribe()`.

The implementation always unsubscribes in its iterator cleanup path. Callback exceptions are converted into client error status events rather than being allowed to escape and terminate unrelated lifecycle work.

### Status Events

The client normalizes native NATS events to the following status vocabulary:

| Status | Meaning |
| --- | --- |
| `connecting` | An initial connection attempt is in progress. |
| `connected` | The transport is available, including after a successful reconnect. |
| `disconnected` | The transport has been lost or a stale connection was detected. |
| `reconnecting` | A retry-related native event was observed. |
| `closed` | The connection has been closed and is no longer active. |
| `error` | A transport, request, subscription, or status-loop error was reported. |

Native update, low-memory, and ping-timer events are intentionally ignored when they do not describe reachability. Stale connections map to `disconnected`, ensuring consumers do not mistake a mobile or backgrounded socket for a live connection.

## Shared Connection Management

`shared-connection.ts` stores connections in a map keyed by WebSocket URL. This allows distinct endpoints to remain active at the same time and prevents one surface from closing another surface's connection.

```mermaid
flowchart LR
    Acquire["acquireClient(url)"] --> Lookup["URL-keyed Registry"]
    Lookup --> Existing["Existing Shared Connection"]
    Lookup --> New["Create NatsClient"]
    Existing --> RefCount["Increment Reference Count"]
    New --> RefCount
    RefCount --> Lifecycle["Attach Connection Lifecycle"]
    Lifecycle --> Retry["Single Retry Owner"]
    Release["releaseClient(url)"] --> Grace["Close Grace Period"]
    Grace --> Close["Drain and Close When Unreferenced"]
```

### Acquisition and Release

`acquireClient` increments a URL-specific reference count and cancels a pending delayed close. A connection with no remaining references is retained for the default three-second grace period before it is removed and drained. This avoids needless close/reopen cycles during React effect churn and route transitions.

A cached connection is reset as a new ownership epoch only when its reference count reaches zero and it is acquired again. Merely attaching another consumer does not reset failed-dial counts, pauses, or a terminal decision.

### Retry Ownership

Every lifecycle registers a retry scheduler. Only one scheduler is the `retryOwner` and may arm a retry timer. If that lifecycle stops, ownership is handed to another active scheduler. Failure counts, pause state, and timers live on the shared connection rather than on an individual component, so mounting or unmounting a consumer cannot restart or multiply the retry schedule.

The lifecycle validates that its current URL is still the URL it acquired. This prevents a consumer that moved to another endpoint from continuing to refresh credentials or drive retries for the old endpoint.

### Retry Policy

The default policy uses an initial one-second delay, exponential growth up to thirty seconds, and randomized jitter. A configurable fast-retry phase can precede the exponential phase. Five consecutive failed dials trigger a five-minute pause with additional jitter. Visibility and online events can end a pause early after a minimum thirty-second interval, but toggling a tab is not treated as an unrestricted retry button.

`onBeforeReconnect` may return:

- `continue` or no value to perform the dial;
- `pause` to suspend dialing; or
- `terminal` when the connection cannot return, such as when a tenant is permanently unavailable.

A terminal connection remains `disconnected` and stops retrying until a fresh acquire clears the terminal state.

## React Provider

`NatsProvider` acquires the URL returned by `getWsUrl`, attaches a connection lifecycle, and publishes a memoized `NatsContextValue`.

The context exposes:

- `client`, or `null` when no URL is available;
- `status`, including `closed` before acquisition;
- `isReady`, which is true only when the client exists and status is `connected`;
- `reconnectionCount`, incremented after the first successful connection whenever the connection becomes connected again; and
- `terminal`, distinguishing a deliberate terminal stop from an ordinary outage.

`useNats` requires the provider and throws when used outside it. `useOptionalNats` returns `null` instead, allowing reusable components to operate with or without NATS being installed in their tree.

```mermaid
sequenceDiagram
    participant React as "React Provider"
    participant Registry as "Shared Registry"
    participant Client as "NatsClient"
    participant Server as "NATS Server"

    React->>Registry: Acquire URL
    Registry->>Client: Create or reuse client
    Client->>Server: Connect over WebSocket
    Server-->>Client: Connection status
    Client-->>React: connected and ready
    Server-->>Client: Disconnect or stale status
    Client-->>React: disconnected
    React->>Registry: Schedule coordinated retry
    Client->>Server: Reconnect after backoff
    Client-->>React: connected and increment count
```

The provider stores callback and configuration inputs in refs so the lifecycle observes current callbacks without restarting on every render. Its effect is keyed by `urlRevision`; callers should bump that value when authentication or tenant state changes the result of `getWsUrl`.

## Subscription Hook

`useNatsSubscription` creates a normal NATS subscription only when all of these conditions hold:

1. a provider supplies a client;
2. the provider reports `isReady`;
3. the subject is non-null and non-empty; and
4. the hook is enabled.

The effect cleans up the subscription when any condition changes. It includes `reconnectionCount` in its dependencies, so a subscription is recreated after a successful reconnect. The message callback is held in a ref, allowing callers to change callback logic without resubscribing solely because a function identity changed.

The returned `isSubscribed` value is derived from the same readiness predicate rather than stored separately. This avoids an observable false-to-true flap during reconnect-driven teardown and recreation.

`useNatsJsonSubscription` adds a `TextDecoder`, parses each payload as JSON, and ignores malformed payloads. It passes the decoded value and original NATS message to the caller.

## JetStream Ordered Subscriptions

`subscribeJetStreamOrdered` creates an ephemeral ordered consumer without acknowledgements. It supports two delivery policies:

- `new` starts with messages published after the server creates the consumer;
- `byStartSequence` replays retained messages from `optStartSeq`, with an omitted or zero sequence starting from the first retained message.

The returned handle closes the async iterator and removes the abort listener. An already-aborted signal returns a no-op handle without creating a consumer.

### Replay and Recovery Signals

The API separates initial replay, catch-up, and consumer recovery:

- `onReplayComplete` fires once when the initial consumer backlog is drained.
- `onRecovered` fires when `nats.ws` rebuilds an ordered consumer after inactivity, missed heartbeats, or a sequence gap.
- `onCaughtUp` fires after the recreated consumer has drained its current backlog and is the appropriate point to refetch persisted history after a gap.

A recreated ordered consumer resumes from the last delivered sequence, but messages that aged out while it was absent cannot be recovered from the live tail. Consumers that maintain persisted history must refetch it after recovery and merge it carefully with live messages.

The implementation listens to the iterator's status channel for the native ordered-consumer recreation event. This is necessary because the WebSocket can remain connected while the server-side ephemeral consumer is rebuilt.

## Data and Control Flow

```mermaid
flowchart TD
    Start["Component Mounts"] --> Ready{{"Client ready?"}}
    Ready -->|"No"| Wait["Wait for Provider State"]
    Ready -->|"Yes"| Subscribe["Create Subject Subscription"]
    Subscribe --> Message["Decode and Handle Message"]
    Message --> Continue["Continue Async Iterator"]
    Continue --> Disconnect{{"Connection recovered?"}}
    Disconnect -->|"No"| Continue
    Disconnect -->|"Yes"| Cleanup["Unsubscribe Old Tail"]
    Cleanup --> Subscribe
    Wait --> Ready
```

For JetStream, the equivalent flow includes a retained backlog and a server-side ordered consumer. Recovery does not imply that every missed message is available; `onCaughtUp` marks the safe synchronization point for a persisted-history refetch.

## Error and Cleanup Behavior

The module favors explicit status reporting and idempotent cleanup:

- Connecting twice joins an in-flight connection promise or returns immediately when already connected.
- Closing aborts the status loop, drains the NATS connection, closes it, and emits `closed`.
- Subscription cleanup attempts are guarded so repeated unsubscribe calls are safe.
- Listener and application callback failures do not take down the status loop.
- Retry timers validate lifecycle ownership, URL identity, terminal state, and connection state before dialing.
- Provider cleanup stops its lifecycle, releases its shared reference, and resets provider-local state.

## Integration Guidance

Use `NatsProvider` near the part of the application that owns authentication and the NATS WebSocket URL. Use `useNats` when NATS is required and `useOptionalNats` for components that can degrade gracefully. Prefer the subscription hook for React subscriptions so reconnect behavior and cleanup remain consistent.

For request/reply operations, set a timeout appropriate to the operation and use JSON methods only when both sides agree on the payload schema. For JetStream consumers, persist the last meaningful stream position when replay continuity matters and refetch history after `onRecovered` followed by `onCaughtUp`.

Do not call connection methods during server rendering, invent application subjects in this module, or create independent reconnect loops around a client acquired from the provider.

## Published Package Context

The NATS integration is part of the published `@flamingo-stack/openframe-frontend-core` package, currently listed by the repository ecosystem facts at version `0.0.108`. The library also publishes the NATS-oriented Rust and Maven artifacts listed by the repository manifest, but this module specifically documents the frontend TypeScript implementation.
