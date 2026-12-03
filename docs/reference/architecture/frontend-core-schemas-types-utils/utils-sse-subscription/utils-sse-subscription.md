# Utils Sse Subscription

The Utils Sse Subscription module provides the shared, fetch-based Server-Sent Events (SSE) client for OpenFrame frontend hosts and library consumers. It authenticates through `embedAuthedFetch`, parses standard SSE frames from a streaming `Response`, exposes transport and server-confirmed connection state, and continuously recovers from transient network and backend failures.

The primitive is designed for two different stream lifetimes:

- **Long-lived streams** can pause while a tab is hidden and recover from authentication or terminal response failures when the user returns.
- **Finite streams** can receive a terminal domain event and call `close()` so the subscription does not reopen a completed stream.

The implementation is in [`openframe-frontend-core/src/utils/sse-subscription.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/sse-subscription.ts). It is exported from the frontend utility barrel and is consumed by `TicketLiveProvider` and the workflow and invocation stream hooks.

## Purpose And Design

The browser `EventSource` API cannot attach the cross-origin OpenFrame bearer headers required by embedded clients. Utils Sse Subscription uses a normal authenticated `fetch` instead, reads `response.body`, and implements the SSE framing rules needed by the application.

The client owns the complete lifecycle policy. A successful HTTP response is only a transport-level open; the server must subsequently emit a `status` frame with `status: subscribed` before the client reports that the Realtime subscription is connected.

Key design properties are:

- **Authenticated streaming:** the default request implementation is `embedAuthedFetch`, which supplies adapter headers and credentials.
- **Never-terminating transport recovery:** network errors, stream closure, silence, 408, 429, and 5xx responses are retried with capped exponential backoff and jitter.
- **Server-confirmed liveness:** `onConnectedChange(true)` is emitted only after a `subscribed` status frame.
- **Byte-level liveness:** any received bytes, including SSE comment keepalives, reset the silence timer.
- **Explicit terminal states:** HTTP 204 produces `no-stream`; other non-retryable responses produce `terminal`, subject to the long-lived-stream behavior described below.
- **Race protection:** connection generations invalidate stale asynchronous read loops before a forced reconnect starts another connection.

## Architecture Overview

```mermaid
flowchart LR
    Consumer["TicketLiveProvider or Stream Hook"] --> Factory["createSseSubscription"]
    Factory --> Fetch["embedAuthedFetch"]
    Fetch --> Response["Fetch Response Body"]
    Response --> Reader["ReadableStream Reader"]
    Reader --> Parser["SSE Frame Parser"]
    Parser --> Lifecycle["Lifecycle Policy"]
    Parser --> Handler["onEvent Callback"]
    Lifecycle --> Status["onStatusChange"]
    Lifecycle --> Connected["onConnectedChange"]
    Lifecycle --> Reconnect["Reconnect Scheduler"]
    Reconnect --> Fetch
    Visibility["Visibility and Network Signals"] --> Lifecycle
    Credentials["Embed Credential Changes"] --> Lifecycle
```

### System Boundaries

Utils Sse Subscription does not establish the server-side Realtime channel itself. The SSE endpoint and its server-side engine emit domain frames and health frames. The client interprets the health frames, forwards all frames to the consumer, and decides when transport recovery is appropriate.

The module also does not decide what a `204 no-stream` means for a domain. It reports `no-stream`; the caller determines whether and when another subscription should be attempted.

## Public API

### `SseSubscriptionOptions`

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `url` | `string` | Required | SSE endpoint URL. |
| `fetchImpl` | `(url, init?) => Promise<Response>` | `embedAuthedFetch` | Fetch implementation used for authentication and testing. |
| `onEvent` | `(eventName, data) => void` | Required | Receives every parsed frame. JSON data is decoded when possible; otherwise the raw string is delivered. |
| `onStatusChange` | `(status) => void` | Optional | Receives transport lifecycle changes. |
| `onConnectedChange` | `(connected) => void` | Optional | Receives changes to server-confirmed Realtime connectivity. |
| `pauseWhenHidden` | `boolean` | `false` | Enables hidden-tab suspension, presence retries, online recovery, and long-lived authentication recovery. |
| `silenceTimeoutMs` | `number` | `45,000` | Maximum period without response bytes before abort and reconnect. |
| `maxBackoffMs` | `number` | `30,000` | Maximum ordinary transport backoff before jitter. |
| `initialBackoffMs` | `number` | `1,000` | Base ordinary transport backoff. |

The silence threshold should remain at least 2.5 times the server keepalive cadence. The default is three times the approximately 15-second keepalive interval.

### `SseTransportStatus`

The transport status values are:

- `connecting`: a connection attempt is starting.
- `open`: HTTP streaming is available, but the server has not necessarily confirmed the Realtime subscription.
- `reconnecting`: a retry timer has been scheduled.
- `no-stream`: the endpoint returned HTTP 204. This is not retried automatically.
- `terminal`: a non-retryable response stopped the stream. For a finite stream this is final; for a long-lived stream it can be retried on presence signals.
- `suspended`: the subscription was paused after the hidden-tab grace period.
- `closed`: the caller permanently stopped the subscription.

### `SseSubscription`

`createSseSubscription` returns two controls:

- `close()`: permanently stops reads, timers, event listeners, reconnects, and callbacks. It is idempotent.
- `reconnectNow()`: invalidates the current connection and starts a new one immediately. It is a no-op after `close()`.

Calling `close()` is required when a finite workflow or invocation stream emits its terminal domain event. Otherwise the transport's normal reconnect behavior can reopen a stream that has already completed.

## Connection And Data Flow

```mermaid
sequenceDiagram
    participant Consumer
    participant Client
    participant Fetch
    participant Server

    Consumer->>Client: createSseSubscription(options)
    Client->>Fetch: GET with Accept text/event-stream
    Fetch->>Server: Authenticated SSE request
    Server-->>Fetch: HTTP stream
    Fetch-->>Client: ReadableStream response body
    Client-->>Consumer: status connecting, then open
    Server-->>Client: status subscribed
    Client-->>Consumer: connected true
    Server-->>Client: event and data frames
    Client-->>Consumer: onEvent(eventName, parsedData)
    Server-->>Client: comment keepalive or data bytes
    Client->>Client: Reset silence timer
```

### Request Construction

Each connection uses a `GET` request with:

- `Accept: text/event-stream`, which prevents the default JSON-oriented content-type behavior from being used for the stream.
- An `AbortSignal`, allowing silence detection, forced reconnects, suspension, and closure to stop the request.
- The configured `fetchImpl`, which defaults to `embedAuthedFetch`.

A response with no body is treated as a retryable transport failure. The client does not consider HTTP open sufficient for connected state.

### Frame Parsing

The parser follows the relevant SSE frame conventions:

1. It normalizes CRLF, LF, and bare CR line endings to LF.
2. It separates frames at blank lines.
3. It reads `event:` into the event name, defaulting to `message`.
4. It collects one or more `data:` lines and joins them with newline characters.
5. It attempts `JSON.parse`; failed parsing leaves the data as a raw string.
6. It ignores comment lines beginning with `:` for delivery, while the read loop still counts their bytes as liveness.
7. It handles `status` frames before forwarding them to `onEvent`.

The implementation retains a trailing CR between reads so a CRLF sequence split across two chunks is not misinterpreted.

## Server Status And Connected State

Server status frames control the consolidated `onConnectedChange` signal:

| Server status | Client behavior |
| --- | --- |
| `subscribed` | Clears the confirmation and server-grace timers and reports `connected: true`. |
| `retrying` | Reports `connected: false`, disarms the initial confirmation timer, and waits up to 90 seconds for server recovery. |
| `reconnect_failed` | Reports `connected: false`, disarms server grace, and schedules a paced reconnect after 30 seconds. |

Any transport transition first clears the confirmed connection state. This prevents consumers from treating an HTTP stream that is reconnecting, suspended, or merely awaiting server confirmation as healthy.

```mermaid
stateDiagram-v2
    [*] --> connecting
    connecting --> open: HTTP response with body
    open --> connected: status subscribed
    open --> reconnecting: confirmation timeout
    connected --> connected: data or keepalive
    connected --> reconnecting: transport drop or silence
    connected --> reconnecting: status reconnect_failed
    connected --> connected_wait: status retrying
    connected_wait --> connected: status subscribed
    connected_wait --> reconnecting: server grace expires
    reconnecting --> connecting: retry timer fires
    open --> no_stream: HTTP 204
    open --> terminal: non-retryable response
    connecting --> closed: close()
    open --> suspended: hidden grace expires
    suspended --> connecting: page becomes visible
```

## Retry And Failure Policy

The client distinguishes transport failures, explicit no-stream responses, and terminal HTTP responses.

### Retryable Transport Conditions

The ordinary capped exponential schedule applies to:

- Network errors and aborted or failed stream reads.
- HTTP 408 and 429.
- HTTP 5xx responses.
- A response that is successful but has no body.
- A server-side stream close after the read loop ends.
- Silence beyond `silenceTimeoutMs`.

The delay is calculated from `initialBackoffMs`, capped at `maxBackoffMs`, and then receives up to 25% random positive jitter. A successful HTTP open resets the ordinary transport attempt counter.

### HTTP 204

HTTP 204 produces `no-stream` and does not schedule a retry. This response means that there is currently nothing to stream for the requested identity. The domain caller owns the decision to try again.

### Terminal Responses

Other non-retryable 4xx responses produce `terminal` for finite streams. The `x-block-layer` response header is logged when available for attribution only; it never controls retry decisions because intermediaries can remove it.

When `pauseWhenHidden` is enabled for a long-lived stream:

- HTTP 401 uses a slow retry schedule beginning at 30 seconds and doubling up to five minutes, with jitter. Visibility and focus do not bypass this timer.
- A host-reported credential change can immediately reconnect a pending 401, but only when the default `embedAuthedFetch` is in use.
- Other terminal 4xx responses remain stalled and can be retried by visibility or focus signals, subject to a 30-second minimum since the last connection attempt.

This behavior deliberately differs for finite streams, whose monitors must reach a final state instead of waiting for a host credential or presence signal.

```mermaid
flowchart TD
    Start["Connection Attempt"] --> Response["Inspect HTTP Response"]
    Response -->|"204"| NoStream["Report no-stream"]
    Response -->|"408, 429, or 5xx"| Backoff["Retry with capped backoff and jitter"]
    Response -->|"Other 4xx"| Terminal["Report terminal"]
    Response -->|"401 and pauseWhenHidden"| AuthWait["Slow authentication retry"]
    Response -->|"2xx with body"| Open["Open transport"]
    Open --> Confirm["Wait for subscribed status"]
    Confirm -->|"Confirmed"| Healthy["Connected"]
    Confirm -->|"Timeout"| Backoff
    Healthy -->|"Silence or stream drop"| Backoff
```

## Hidden Tabs, Network Return, And Credentials

The `pauseWhenHidden` option is opt-in because short-lived streams must continue in background tabs. It is intended for long-lived per-user subscriptions where avoiding an invocation in a hidden tab reduces server load.

When enabled:

1. A hidden document receives a 45-second grace period. This avoids connection churn during brief Cmd-Tab or window-switching activity.
2. After the grace period, the subscription aborts its request, clears connection timers, and reports `suspended`.
3. Visibility restores the subscription and creates a fresh connection, allowing server-pushed state to be delivered again.
4. The `online` event forces an immediate reconnect unless the subscription is suspended.
5. Focus and visibility can retry a stalled terminal stream, but not more often than once every 30 seconds.
6. Credential changes from the host immediately reconnect only a long-lived stream waiting on a 401, and only for the default authenticated fetch adapter.

The hidden-grace timer is intentionally independent of connection timers. A reconnect performed while the page is hidden must still suspend when the grace period expires.

## Lifecycle And Resource Safety

The implementation uses several safeguards for long-running browser sessions:

- **Generation tokens:** every connection and forced reconnect advances a generation. A stale asynchronous read loop cannot schedule a competing reconnect after a newer connection has started.
- **Abort controllers:** silence, suspension, forced reconnect, and closure abort the current fetch or reader.
- **Timer cleanup:** retry, silence, confirmation, server-grace, failed-reconnect, and hidden-grace timers are cleared at the appropriate lifecycle boundary.
- **Listener cleanup:** visibility, online, and focus listeners are registered only when requested and removed by `close()`.
- **Callback isolation:** exceptions from `onEvent` and `onConnectedChange` are caught and logged so consumer callbacks cannot break transport recovery.
- **Terminal callback ordering:** the stalled marker is set before the terminal status callback, allowing a callback that calls `reconnectNow()` to observe consistent state.
- **Reader cleanup:** the stream reader releases its lock in a `finally` block after normal completion or failure.

## Consumer Integration Guidance

A consumer should treat the callbacks as separate concerns:

- Use `onEvent` for domain data and server status details that should be rendered or recorded.
- Use `onStatusChange` for transport UI such as connecting, suspended, and no-stream states.
- Use `onConnectedChange` for health indicators that require confirmed server-side subscription state.
- Enable `pauseWhenHidden` only for long-lived streams.
- Keep the default `silenceTimeoutMs` unless the server keepalive cadence is known and the threshold is adjusted upward accordingly.
- Call `close()` when a finite stream's terminal event arrives.
- Use `reconnectNow()` for an explicit user or host action that should invalidate the current stream immediately.

A minimal TypeScript integration looks like this:

```typescript
const subscription = createSseSubscription({
  url: streamUrl,
  pauseWhenHidden: true,
  onEvent: (eventName, data) => {
    if (eventName === 'status') {
      renderStreamStatus(data)
      return
    }
    applyDomainEvent(eventName, data)
  },
  onStatusChange: (status) => {
    updateTransportIndicator(status)
  },
  onConnectedChange: (connected) => {
    updateRealtimeHealth(connected)
  },
})

function onStreamComplete(): void {
  subscription.close()
}
```

For a finite workflow or invocation monitor, omit `pauseWhenHidden` unless the product explicitly requires background execution, and call `close()` from the terminal-event handler. For a long-lived ticket or per-user stream, enable `pauseWhenHidden` so hidden tabs do not retain server invocations.

## Operational Considerations

A reconnect is not free: each connection can represent a server invocation and may also trigger server-side Realtime retries. The confirmation timeout, server retry grace period, failed-reconnect delay, capped backoff, and jitter therefore work together to prevent reconnect stampedes.

The most important diagnostic distinction is between:

- `open` without `connected`, which means the HTTP transport exists but the server has not confirmed the subscription;
- `connected: false` with `retrying`, which means the server is attempting to recover and the client is deliberately waiting; and
- `no-stream` or `terminal`, which are response-level states requiring domain-specific handling.

When diagnosing a stream, inspect the transport status, the connected callback, server `status` frames, response status, and the optional `x-block-layer` log attribution together. The block-layer header is informational and must not be treated as an authorization or retry contract.

## Module Relationships

Utils Sse Subscription is a frontend utility within the OpenFrame OSS Library. Its directly related runtime pieces are:

- `embedAuthedFetch`, which provides the default authenticated fetch and credential-change notification used by the subscription.
- The hub's SSE engine, which emits `subscribed`, `retrying`, and `reconnect_failed` status frames.
- `TicketLiveProvider`, which consumes the common client for live ticket updates.
- Workflow and invocation stream hooks, which consume finite streams and must close them on terminal events.

These relationships are described here without links to separate module pages because those pages are not part of this documentation generation run.

## Summary

Utils Sse Subscription is the shared browser-side SSE transport primitive for authenticated OpenFrame streams. It combines fetch-based authentication, standards-compatible frame parsing, server-confirmed connectivity, liveness-by-bytes, bounded retry behavior, hidden-tab lifecycle management, and generation-safe cleanup. Its central contract is that transport recovery remains active until the caller closes the subscription, while domain consumers remain responsible for interpreting `no-stream` and terminal events and for closing finite streams when their work is complete.
