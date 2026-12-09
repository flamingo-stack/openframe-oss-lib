# Utils Put File With Progress

The Utils Put File With Progress module provides one browser-side primitive for uploading a `Blob` to a signed URL. It uses `XMLHttpRequest` rather than `fetch` so callers can observe upload progress, cancel an in-flight request, and enforce a request timeout.

The module contains one public option contract, `PutFileOptions`, and the `putFileWithProgress` function that implements the upload lifecycle. It is shared by attachment upload flows that use different storage providers and therefore accepts the headers required by each signed URL.

## Purpose And Scope

Utils Put File With Progress is responsible for the transport mechanics of a single `PUT` upload:

- Sending the bytes in a supplied `Blob` to a caller-provided URL.
- Passing signed-upload headers without changing their names or values.
- Reporting computable browser upload progress as a fraction from `0` to `1`.
- Supporting cancellation through an `AbortSignal`.
- Applying a configurable timeout, defaulting to 30 minutes.
- Resolving only for HTTP `2xx` responses.
- Converting HTTP failures, network errors, timeouts, and cancellations into rejected promises.

It does not create signed URLs, select a storage provider, transform file contents, retry failed uploads, or persist upload metadata.

## Module Architecture

The module has a deliberately small boundary. The public function owns the request lifecycle, while `PutFileOptions` carries caller policy into that lifecycle.

```mermaid
flowchart TD
    Caller["Attachment Upload Caller"] --> Options["PutFileOptions"]
    Caller --> Upload["putFileWithProgress"]
    Options --> Upload
    Upload --> Xhr["XMLHttpRequest PUT"]
    Xhr --> SignedUrl["Signed Upload URL"]
    Xhr --> Progress["Progress Callback"]
    Xhr --> Promise["Promise<void>"]
    AbortSignal["AbortSignal"] --> Xhr
```

### Public Components

#### PutFileOptions

`PutFileOptions` is the configuration contract for an upload:

| Property | Type | Behavior |
| --- | --- | --- |
| `headers` | `Readonly<Record<string, string>>` | Optional headers required by the signed URL, such as an upload token or pinned content type. Values are sent as provided. |
| `onProgress` | `(fraction: number) => void` | Optional callback receiving `loaded / total` when the browser reports a computable total greater than zero. |
| `signal` | `AbortSignal` | Optional cancellation signal. Aborting it causes the upload promise to reject with `Upload cancelled`. |
| `timeoutMs` | `number` | Optional XMLHttpRequest timeout in milliseconds. The default is 30 minutes. |

#### putFileWithProgress

The function accepts a URL, a `Blob`, and optional `PutFileOptions`, then returns `Promise<void>`:

```typescript
putFileWithProgress(
  url: string,
  file: Blob,
  options?: PutFileOptions,
): Promise<void>
```

A fulfilled promise means that the server returned a `2xx` status. The function does not return the response body.

## Upload Lifecycle

The request is created inside a promise and configured before the file bytes are sent. A private `AbortController` coordinates listener cleanup so completion, failure, and cancellation all detach the event handlers.

```mermaid
flowchart TD
    Start["Start Upload"] --> AlreadyAborted{{"Signal Already Aborted?"}}
    AlreadyAborted -->|"Yes"| Cancelled["Reject: Upload cancelled"]
    AlreadyAborted -->|"No"| Create["Create XMLHttpRequest"]
    Create --> Configure["Register Events and Configure PUT"]
    Configure --> Send["Send Blob Bytes"]
    Send --> Event{{"Request Event"}}
    Event -->|"Progress"| Report["Report loaded / total"]
    Report --> Event
    Event -->|"2xx Load"| Success["Resolve Promise"]
    Event -->|"Non-2xx Load"| HttpFailure["Reject with Status Details"]
    Event -->|"Error"| NetworkFailure["Reject: Network Error"]
    Event -->|"Abort"| CancelledDuring["Reject: Upload Cancelled"]
    Event -->|"Timeout"| Timeout["Reject: Upload Timed Out"]
    Success --> Cleanup["Detach Listeners and Finish"]
    HttpFailure --> Cleanup
    NetworkFailure --> Cleanup
    CancelledDuring --> Cleanup
    Timeout --> Cleanup
```

### Initialization

Before constructing the request, the function checks whether the supplied signal is already aborted. This prevents opening or sending a request that the caller has already cancelled.

For an active upload, the function:

1. Creates an `XMLHttpRequest`.
2. Creates an internal `AbortController` used only to detach event listeners.
3. Registers a one-shot listener for the caller's `AbortSignal`.
4. Registers progress and terminal event listeners on the request.
5. Opens the request with the `PUT` method.
6. Applies every supplied header with `setRequestHeader`.
7. Assigns the configured timeout.
8. Sends the supplied `Blob`.

The URL is used as supplied. URL signing and any storage-specific authorization are external responsibilities.

### Progress Reporting

Progress is handled through `xhr.upload` rather than the request object itself. The callback runs only when both conditions are true:

- The browser marks the event as `lengthComputable`.
- The reported total is greater than zero.

The reported value is calculated as:

```text
fraction = loaded / total
```

The implementation does not synthesize a final progress event, clamp the value, or report progress when the browser cannot determine the total. Consumers should treat progress as advisory browser telemetry rather than a complete upload protocol.

### Completion And HTTP Statuses

The `load` handler first performs cleanup, then evaluates the HTTP status:

- `200` through `299`: resolve with `undefined`.
- Any other status: reject with an error containing the status code and either the response text or status text.

Because the promise has no response value, callers that need response metadata must obtain it through another API or change the module contract deliberately.

## Cancellation And Cleanup

Cancellation has two entry points:

1. If `signal.aborted` is already true before request creation, the promise rejects immediately.
2. If the signal aborts while the request is active, the signal handler calls `xhr.abort()`.

The XMLHttpRequest `abort` event then rejects the promise with `Upload cancelled`. The cleanup routine marks the request completed, aborts the internal listener controller, and aborts the XHR if it is not already in the `DONE` state.

The internal controller is separate from the caller's signal. Its purpose is lifecycle management: aborting it removes the module's registered listeners after any terminal path and helps prevent finished uploads from retaining callbacks.

```mermaid
sequenceDiagram
    participant Caller as Caller
    participant Signal as AbortSignal
    participant Upload as Upload Function
    participant Xhr as XMLHttpRequest

    Caller->>Upload: putFileWithProgress(url, blob, options)
    Upload->>Xhr: Configure and send Blob
    Signal-->>Upload: abort event
    Upload->>Xhr: abort()
    Xhr-->>Upload: abort event
    Upload->>Upload: Detach listeners
    Upload-->>Caller: Reject Upload cancelled
```

## Failure Semantics

The function rejects with an `Error` on every non-success path. The current messages are:

| Condition | Error message |
| --- | --- |
| Signal is already aborted or request is cancelled | `Upload cancelled` |
| HTTP status is outside the `2xx` range | `Upload failed with status {status}: {responseText or statusText}` |
| Network-level XHR failure | `Network error during upload` |
| XMLHttpRequest timeout | `Upload timed out` |

All terminal handlers invoke cleanup before resolving or rejecting. This makes completion, HTTP failure, network failure, timeout, and cancellation mutually exclusive from the caller's perspective: the returned promise settles once.

## Data And Control Flow

The module moves only the file payload and upload configuration through the browser request. It does not inspect or modify the `Blob`.

```mermaid
flowchart LR
    File["Blob"] --> Send["XMLHttpRequest.send"]
    Url["Signed URL"] --> Open["XMLHttpRequest.open PUT"]
    Headers["Signed URL Headers"] --> SetHeaders["setRequestHeader"]
    Timeout["timeoutMs or 30 Minute Default"] --> XhrTimeout["xhr.timeout"]
    Send --> Storage["Storage Service"]
    Storage --> Status["HTTP Status"]
    Storage --> Events["Upload Events"]
    Events --> Callback["onProgress"]
    Status --> Promise["Resolve or Reject Promise"]
```

## Integration Model

The source comment identifies two consumers of this shared utility:

- The hub Guide uploader, which uses Supabase signed URLs through `use-chat-attachments.ts`.
- The OpenFrame attachment uploader, which uses tenant presigned URLs through `use-openframe-attachment-uploads.ts`.

Both callers provide storage-specific headers through `PutFileOptions`. The utility therefore keeps storage concerns at the edge: callers acquire the signed URL and know which headers it requires, while the module provides identical progress, cancellation, timeout, and status handling for both flows.

```mermaid
flowchart TD
    Guide["Guide Attachment Uploader"] --> Supabase["Supabase Signed URL"]
    OpenFrame["OpenFrame Attachment Uploader"] --> Tenant["Tenant Presigned URL"]
    Supabase --> Shared["Utils Put File With Progress"]
    Tenant --> Shared
    Shared --> Progress["Shared Progress and Cancellation Behavior"]
    Shared --> Storage["Signed Storage PUT"]
```

## Usage Pattern

A caller supplies the signed URL and file, then optionally supplies the headers, progress callback, cancellation signal, and timeout:

```typescript
const controller = new AbortController();

await putFileWithProgress(signedUploadUrl, fileBlob, {
  headers: {
    'Content-Type': fileBlob.type,
  },
  onProgress: (fraction) => {
    renderUploadProgress(fraction);
  },
  signal: controller.signal,
  timeoutMs: 30 * 60 * 1000,
});
```

To cancel an active upload, the caller aborts its controller:

```typescript
controller.abort();
```

Callers should handle the rejected promise when cancellation, timeout, network failure, or a non-`2xx` response is an expected possibility.

## Operational Considerations

### Browser Requirements

The implementation depends on browser `XMLHttpRequest`, upload progress events, `AbortController`, and event-listener abort signals. It is intended for a browser runtime rather than a server-only environment.

The signed URL's server must also permit the browser request, including any required cross-origin policy and headers. Those policies are controlled by the storage service and are not configured by this module.

### Timeout Behavior

The default timeout is `30 * 60 * 1000` milliseconds, or 30 minutes. A caller can provide a different value for smaller or larger files and network conditions. Timeout behavior is delegated to `XMLHttpRequest`; when it fires, the promise rejects with `Upload timed out`.

### Retry Behavior

There is no retry loop. Retrying an upload is a caller concern because a signed URL may be single-use, time-limited, or bound to specific request headers. A retrying caller should obtain or validate a suitable signed URL before starting another request.

### Progress Limitations

Some browsers or storage responses may not provide a computable upload total. In that case, `onProgress` is not called for that event. Consumers should support an indeterminate or unchanged progress state rather than assuming that every upload produces a continuous sequence from `0` to `1`.

## Design Invariants

The implementation preserves the following invariants:

- A request is never sent when its signal was already aborted.
- Only `2xx` HTTP statuses fulfill the promise.
- The file is sent as the original `Blob`; no buffering or conversion is performed here.
- Caller-provided headers are passed through as supplied.
- Terminal paths clean up listeners before settling the promise.
- An upload cancellation is distinguishable from a network error and a timeout by its error message.
- The public result is completion-only, represented by `Promise<void>`.

## Maintenance Guidance

Changes to this module should preserve compatibility for both attachment upload callers. In particular:

- Keep the `PutFileOptions` fields optional unless all callers can be migrated together.
- Preserve the `2xx` success rule unless the signed storage contracts change.
- Keep cancellation and timeout errors distinguishable so UI layers can avoid showing a generic failure for user-initiated cancellation.
- Avoid replacing `XMLHttpRequest` with `fetch` unless an alternative upload-progress mechanism is introduced.
- Ensure any new event listener is connected to the internal cleanup signal.
- Treat header changes as storage-contract changes; signed URLs commonly depend on exact header values.
