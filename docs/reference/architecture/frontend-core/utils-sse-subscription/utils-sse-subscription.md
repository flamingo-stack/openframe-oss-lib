# Utils Sse Subscription

The Utils Sse Subscription module provides the shared, fetch-based Server-Sent Events (SSE) client for OpenFrame frontend hosts and library consumers. It authenticates through the existing `embedAuthedFetch` adapter, parses standard SSE frames, exposes transport and server-subscription health, and keeps long-lived streams alive through reconnects, liveness checks, visibility changes, and credential changes.

The module is implemented in [`openframe-frontend-core/src/utils/sse-subscription.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/sse-subscription.ts).

## Purpose And Scope

`createSseSubscription` is a lifecycle primitive rather than a domain-specific stream implementation. Callers provide a URL and an event handler; the module owns the connection, parsing, retry, liveness, and browser lifecycle policy.

It exists instead of the browser `EventSource` API because cross-origin embedders must send OpenFrame bearer credentials through request headers. A normal authenticated `fetch` can carry those headers and exposes `response.body` for streaming, while `EventSource` cannot accept the required authentication adapter.

The module supports two broad stream categories:

- **Long-lived streams**, such as per-user streams, can opt into `pauseWhenHidden` so hidden tabs do not retain server-side invocations and terminal failures can recover when the user returns.
- **Finite streams**, such as workflow and invocation monitors, remain active in background tabs. Their terminal event handlers must call `close()`; otherwise the intentionally non-terminating reconnect policy can reopen a completed stream after the server closes it.

## Exported Components

### `SseSubscriptionOptions`

`SseSubscriptionOptions` configures a subscription:

| Option | Required | Description |
| --- | --- | --- |
| `url` | Yes | SSE endpoint passed to the selected fetch implementation. |
| `onEvent` | Yes | Receives each parsed frame as `(eventName, data)`. JSON data is decoded when possible; otherwise the raw string is delivered. |
| `fetchImpl` | No | Fetch-compatible implementation. Defaults to `embedAuthedFetch`, which supplies adapter headers and credentials. |
| `onStatusChange` | No | Receives transport lifecycle changes. |
| `onConnectedChange` | No | Receives changes to the consolidated server-confirmed connection state. |
| `pauseWhenHidden` | No | Enables hidden-tab suspension, presence retries, online reconnects, and long-lived authentication recovery. Defaults to `false`. |
| `silenceTimeoutMs` | No | Maximum period without response bytes before the connection is aborted. Defaults to 45 seconds. |
| `maxBackoffMs` | No | Maximum transport retry backoff. Defaults to 30 seconds. |
| `initialBackoffMs` | No | Initial transport retry backoff. Defaults to 1 second. |

The client sends `GET` with `Accept: text/event-stream` and an `AbortSignal`. The explicit `Accept` header prevents the default authenticated fetch behavior from applying JSON request defaults intended for POST requests.

### `SseSubscription`

The returned handle exposes two operations:

- `close()` permanently stops the subscription, aborts the active request, removes browser listeners, cancels timers, unsubscribes from credential notifications, and emits `closed`.
- `reconnectNow()` invalidates the current connection and starts a new connection immediately. It is a no-op after `close()`.

### `SseTransportStatus`

The transport status model is:

| Status | Meaning |
| --- | --- |
| `connecting` | A connection attempt is in progress. |
| `open` | HTTP streaming is open, but the server has not necessarily confirmed its Realtime subscription. |
| `reconnecting` | A retry is scheduled after a retryable failure or stream termination. |
| `no-stream` | The endpoint returned `204`; the caller decides when to try again. |
| `terminal` | A non-retryable response ended the attempt. It is final unless `pauseWhenHidden` is enabled. |
| `suspended` | A hidden-tab subscription was paused after its grace period. |
| `closed` | The caller permanently stopped the subscription. |

## Architecture Overview

The module sits between a domain stream consumer and an authenticated HTTP endpoint. The domain handler receives normalized frames, while the subscription object coordinates browser, transport, server-health, and authentication signals.

```mermaid
flowchart LR
    Consumer["Domain Stream Consumer"] -->|"createSseSubscription"| Subscription["Sse Subscription"]
    Subscription -->|"Authenticated GET"| Fetch["embedAuthedFetch"]
    Fetch --> Endpoint["SSE Endpoint"]
    Endpoint -->|"HTTP Response Body"| Parser["Frame Parser"]
    Parser -->|"eventName, data"| Consumer
    Parser -->|"status frames"| Health["Server Health Policy"]
    Health -->|"connected state"| Consumer
    Browser["Browser Lifecycle Signals"] --> Subscription
    Credentials["Credential Change Signal"] --> Subscription
```

The module uses three distinct concepts of health:

1. **HTTP transport state**: whether the fetch and response body are available.
2. **Byte-level liveness**: whether the server has sent any bytes within the silence threshold.
3. **Server-confirmed subscription state**: whether a `status` frame with `subscribed` confirms the backend Realtime subscription.

An HTTP `open` status is therefore not equivalent to `connected: true`. The latter is asserted only after the server confirms the subscription.

## Connection Lifecycle

A subscription starts connecting immediately when `createSseSubscription` is called. Each connection receives a generation number. Aborts and explicit reconnects increment the generation so an older asynchronous read loop cannot schedule a competing reconnect after a newer connection has started.

```mermaid
stateDiagram-v2
    [*] --> connecting
    connecting --> open: HTTP 2xx with body
    connecting --> no_stream: HTTP 204
    connecting --> reconnecting: Network error, 408, 429, or 5xx
    connecting --> terminal: Other nonretryable 4xx
    open --> open: Bytes received
    open --> reconnecting: Stream closes or transport fails
    open --> reconnecting: Silence timeout
    open --> reconnecting: Subscribe confirmation timeout
    open --> open: Server subscribed
    open --> reconnecting: Server reconnect failed
    reconnecting --> connecting: Backoff expires
    terminal --> connecting: Presence signal when enabled
    no_stream --> [*]: Caller chooses next attempt
    connecting --> suspended: Hidden grace expires
    open --> suspended: Hidden grace expires
    suspended --> connecting: Page becomes visible
    connecting --> closed: close()
    open --> closed: close()
    reconnecting --> closed: close()
    terminal --> closed: close()
    suspended --> closed: close()
```

### Opening A Stream

The `connect` function performs these steps:

1. Stop if the subscription is closed or suspended.
2. Increment the connection generation and reset per-attempt state.
3. Emit `connecting` and create an `AbortController`.
4. Call the configured fetch implementation with the SSE `Accept` header.
5. Classify the response before reading the body.
6. For a successful response with a body, emit `open`, arm liveness timers, and begin reading chunks.
7. Require a server `status: subscribed` frame within 15 seconds. If that confirmation does not arrive, perform a hard reconnect.

### Response Classification

The response policy deliberately separates retryable transport failures from terminal application responses:

| Response | Behavior |
| --- | --- |
| `204` | Emit `no-stream` and do not start an automatic retry loop. |
| `408`, `429`, or `5xx` | Schedule a transport retry with capped exponential backoff and jitter. |
| `401` with `pauseWhenHidden` | Retry on a slow authentication backoff, starting at approximately 30 seconds and doubling up to 5 minutes. |
| Other `4xx` with `pauseWhenHidden` | Emit `terminal`, retain a stalled marker, and permit a later presence-triggered retry. |
| Other `4xx` without `pauseWhenHidden` | Emit `terminal` and stop retrying. |
| Network error or aborted read | Retry if the connection generation is still current. |
| Successful response without a body | Treat it as a transport failure and retry. |

The optional `x-block-layer` response header is logged for attribution when readable. It never determines whether a response is retryable because an intermediary may remove the header.

## SSE Frame Parsing

The reader accumulates decoded chunks in a buffer because an SSE frame or line terminator can be split across reads. It normalizes CRLF, LF, and bare CR line endings to LF and uses a blank line as the frame boundary.

```mermaid
flowchart TD
    Bytes["Response Bytes"] --> Decode["TextDecoder"]
    Decode --> Normalize["Normalize Line Terminators"]
    Normalize --> Buffer["Append To Buffer"]
    Buffer --> Boundary{{"Blank Line Found?"}}
    Boundary -->|"No"| Buffer
    Boundary -->|"Yes"| Fields["Read event: and data: Fields"]
    Fields --> Comment["Ignore Comment Lines"]
    Comment --> Json["Parse JSON When Possible"]
    Json --> Lifecycle["Handle status Lifecycle"]
    Lifecycle --> Handler["Call onEvent"]
```

For each frame:

- `event:` sets the event name. An empty or absent event name becomes `message`.
- Every `data:` line contributes a data segment. Multiple segments are joined with newline characters.
- Comment lines beginning with `:` are ignored by the parser.
- JSON data is parsed into an object, array, scalar, or other JSON value when valid. Invalid JSON remains a string.
- `status` frames are processed by the lifecycle policy before being forwarded to `onEvent`.
- Exceptions from `onEvent` and `onConnectedChange` are caught and logged so consumer callback failures do not break stream management.

Comment frames still count as liveness because the read loop resets the silence timer as soon as it receives any bytes, before frame parsing discards comments.

## Server Health And Connected State

The server can send `status` frames that describe the health of the backend Realtime subscription. The client handles these frames before forwarding them to the domain callback.

| Server status | Client behavior |
| --- | --- |
| `subscribed` | Cancel the confirmation and server-grace timers, then set `connected` to `true`. |
| `retrying` | Set `connected` to `false`, cancel the initial confirmation timer, and wait up to 90 seconds for server recovery before hard reconnecting. |
| `reconnect_failed` | Set `connected` to `false`, cancel server grace, and schedule a hard reconnect after 30 seconds to avoid reconnect stampedes. |

Any transport transition sets `connected` to `false`. The callback is transition-based: repeated assignments of the same value do not produce duplicate notifications.

```mermaid
sequenceDiagram
    participant Client as Sse Subscription
    participant Server as SSE Server
    participant Consumer as Domain Consumer
    Client->>Server: Authenticated GET with text/event-stream
    Server-->>Client: HTTP stream opens
    Client-->>Consumer: status open
    Server-->>Client: status subscribed
    Client-->>Consumer: connected true
    Server-->>Client: Domain event frame
    Client-->>Consumer: onEvent(eventName, data)
    Server-->>Client: status retrying
    Client-->>Consumer: connected false
    Server-->>Client: status reconnect_failed
    Client-->>Consumer: reconnect after 30 seconds
```

## Retry And Backoff Policy

Transport retries use capped exponential backoff:

- The delay starts at `initialBackoffMs`, defaulting to 1 second.
- Each automatically scheduled transport retry doubles the delay until `maxBackoffMs`, defaulting to 30 seconds.
- A random jitter of up to 25 percent of the selected delay is added.
- A successful HTTP stream resets both transport and authentication backoff counters.
- An explicit `reconnectNow()` resets the transport backoff and invalidates the previous connection.

The server-health paths have separate pacing rules. A `retrying` status receives a 90-second grace period, while `reconnect_failed` schedules the next attempt at a fixed 30-second delay. A pending failed-reconnect delay takes precedence over a transport retry so an already planned attempt cannot be bypassed.

A silence timeout aborts the current reader. The reader then follows the normal transport recovery path. The default timeout is 45 seconds, which is intentionally three times the approximately 15-second server keepalive cadence. Consumers should not lower it below the server's keepalive tolerance without accounting for network jitter.

## Visibility, Online, And Credential Recovery

`pauseWhenHidden` is opt-in because short-lived monitors must continue in background tabs. When enabled, the module registers `visibilitychange`, `online`, and `focus` listeners.

### Hidden Tabs

A hidden page receives a 45-second grace period. This prevents brief application switching from churning connections. After the grace period:

1. The subscription is marked suspended.
2. Timers are cleared.
3. The active request is aborted.
4. The status becomes `suspended`.
5. The server no longer holds an invocation for the hidden tab.

When the page becomes visible, the grace timer is canceled. If the subscription was suspended, it resumes with a fresh connection. A fresh connection also re-delivers server-pushed state rather than relying on events that may have occurred while the page was hidden.

### Presence Signals

A visible transition or window focus can retry a stalled terminal stream, but only when at least 30 seconds have elapsed since the last connection attempt. This prevents repeated focus events from creating request storms.

The `online` event performs an unconditional hard reconnect unless the subscription is suspended. This handles network return even when no terminal response was recorded.

### Authentication Changes

Only the default `embedAuthedFetch` path subscribes to host credential-change notifications. A credential change triggers a reconnect only while a long-lived stream is waiting on a `401` retry timer.

This avoids tearing down a healthy stream for routine token rotations. It also avoids a refresh-notification loop: a credential change observed while a request is in flight is not used to start a second concurrent request.

## Cleanup And Concurrency Guarantees

The implementation maintains independent handles for retry, silence, server confirmation, server recovery, failed-reconnect pacing, and hidden-tab grace timers. Cleanup is intentionally selective:

- Connection timers are cleared when a connection is invalidated.
- The hidden grace timer remains tied to page visibility while a hidden reconnect is being processed.
- `close()` clears every timer and listener, aborts the request, and prevents all later callbacks and reconnects.
- The generation counter ensures a stale asynchronous loop cannot reconnect after `reconnectNow()`, suspension, or closure.
- `setStatus` clears connected state on every transport transition, while the server's `subscribed` frame can reassert it.

These rules are especially important for finite streams. A domain handler should process its terminal event and immediately call `close()` to prevent the generic reconnect behavior from treating the server-side close as a transient transport failure.

## Integration Guidance

Use this module when a consumer needs an authenticated, streaming HTTP connection and wants the shared lifecycle policy. Keep domain concerns in the callbacks:

- `onEvent` should decode or route domain payloads and close finite subscriptions on their terminal event.
- `onStatusChange` should render transport state, such as connecting, reconnecting, no stream, suspended, or terminal.
- `onConnectedChange` should render the stronger server-confirmed health state rather than treating HTTP `open` as a successful backend subscription.
- Set `pauseWhenHidden` for long-lived per-user streams where background resource reduction and presence recovery are desirable.
- Leave `pauseWhenHidden` disabled for short-lived workflow or invocation monitors that must finish while the page is backgrounded.
- Choose a silence threshold at or above 2.5 times the server keepalive cadence; the default 45 seconds provides additional jitter tolerance.

The module is a shared utility in the frontend core library. It does not own domain payload schemas, server endpoint authorization, replay or catch-up semantics, or application-level terminal-event interpretation. Those responsibilities remain with the consuming stream hooks and providers.

## Operational Considerations

- A persistent `reconnecting` state can indicate network failure, an unavailable endpoint, an expired session, or a server-side Realtime failure. Inspect both transport status and forwarded server `status` frames.
- `no-stream` is not an error retry state. It means the endpoint currently has no stream for the requested identity, and the caller must decide when to try again.
- A stream that stays `open` but never becomes connected is presumed unhealthy after the 15-second confirmation window and is hard-reconnected.
- Frequent silence reconnects generally indicate a mismatch between `silenceTimeoutMs` and the server keepalive cadence or an intermediary that buffers the response body.
- `reconnect_failed` uses deliberate pacing because each client reconnect can create another complete server invocation while the server is also retrying its own Realtime channel.
- Callback exceptions are isolated and logged, but callback failures can still prevent an application from updating its UI or closing a finite subscription. Consumers should keep callbacks small and defensive.

## Component Reference

| Component | Kind | Responsibility |
| --- | --- | --- |
| `SseSubscriptionOptions` | TypeScript interface | Defines endpoint, callbacks, fetch adapter, retry, liveness, and visibility configuration. |
| `SseSubscription` | TypeScript interface | Defines permanent close and immediate reconnect controls. |
| `SseTransportStatus` | TypeScript union | Describes transport and lifecycle states exposed to consumers. |
| `createSseSubscription` | Factory function | Creates the subscription, installs optional browser integrations, starts the first connection, and returns the control handle. |
| `parseFrame` | Internal function | Converts buffered SSE field text into an event name and parsed payload. |
| `handleServerStatus` | Internal function | Applies backend Realtime health signals to confirmation, grace, and reconnect policy. |
| `scheduleReconnect` | Internal function | Applies capped exponential backoff, jitter, and retry state. |
| `doReconnect` | Internal function | Invalidates the active generation, aborts the old request, clears lifecycle timers, and starts a fresh connection. |

