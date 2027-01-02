# Utils Put File With Progress

The Utils Put File With Progress module provides one browser-side primitive for uploading a `Blob` or `File` to a signed URL. It uses `XMLHttpRequest` rather than `fetch` so callers can observe upload progress, cancel an in-flight transfer, and enforce a request timeout.

The module contains one public option contract, `PutFileOptions`, and one upload function, `putFileWithProgress`. It is intentionally storage-provider neutral: callers supply the signed URL and any headers required by the storage service.

## Purpose And Scope

The Utils Put File With Progress module is responsible for the transport mechanics of a signed `PUT` upload:

- Sending the supplied bytes to the supplied URL.
- Applying caller-provided request headers without modifying them.
- Reporting browser-provided upload progress as a fraction from `0` to `1`.
- Cooperating with an external `AbortSignal`.
- Applying a configurable timeout, defaulting to 30 minutes.
- Resolving only for HTTP 2xx responses.
- Converting HTTP failures, network failures, timeouts, and cancellations into rejected promises.

It does not create signed URLs, authenticate the user, persist attachment metadata, retry failed requests, or interpret storage-provider response bodies.

## Module Position In The Frontend Library

The module is part of the `frontend-core` library's utility layer. It sits below attachment-oriented hooks and upload UI, providing a narrow asynchronous transport boundary.

```mermaid
flowchart TD
    Caller["Attachment Uploader or Other Caller"] --> Contract["PutFileOptions"]
    Caller --> Upload["putFileWithProgress"]
    Upload --> Browser["Browser XMLHttpRequest"]
    Browser --> Storage["Signed Storage URL"]
    Browser --> Progress["Upload Progress Callback"]
    Browser --> Errors["Promise Resolution or Rejection"]
```

The source comment identifies two intended integration contexts: the hub's Guide uploader using Supabase signed URLs and the OpenFrame attachment uploader using tenant presigned URLs. Both integrations provide storage-specific headers through `PutFileOptions.headers`.

## Public API

### `PutFileOptions`

`PutFileOptions` is an optional configuration object for `putFileWithProgress`.

| Property | Type | Default | Behavior |
| --- | --- | --- | --- |
| `headers` | `Readonly<Record<string, string>>` | None | Headers required by the signed URL or storage provider. Each entry is passed to `XMLHttpRequest.setRequestHeader`. |
| `onProgress` | `(fraction: number) => void` | None | Receives the computable share of bytes uploaded, from `0` to `1`. |
| `signal` | `AbortSignal` | None | Cancels the request when aborted. Cancellation rejects with `Error('Upload cancelled')`. |
| `timeoutMs` | `number` | `1,800,000` ms | Maximum request duration passed to `XMLHttpRequest.timeout`. |

The options object itself defaults to `{}`, so callers may invoke the function with only a URL and a `Blob`.

### `putFileWithProgress`

```typescript
putFileWithProgress(
  url: string,
  file: Blob,
  options?: PutFileOptions,
): Promise<void>
```

The function treats `file` as an opaque byte source. A `File` is accepted because it extends `Blob`; no filename, MIME type, or metadata is inferred by this utility.

The returned promise:

- Resolves with `undefined` after a 2xx response.
- Rejects for every non-2xx HTTP response.
- Rejects if the browser reports a network error.
- Rejects when the XHR timeout expires.
- Rejects when the request is cancelled before or during the upload.

## Upload Lifecycle

The function creates a fresh `XMLHttpRequest` for every call. It first handles an already-aborted signal, then installs all event listeners, opens a `PUT` request, applies headers, configures the timeout, and sends the blob.

```mermaid
sequenceDiagram
    participant Caller
    participant Utility as "putFileWithProgress"
    participant XHR as "XMLHttpRequest"
    participant Storage as "Signed Storage URL"

    Caller->>Utility: URL, Blob, options
    alt Signal already aborted
        Utility-->>Caller: Reject Upload cancelled
    else Request can start
        Utility->>XHR: Create and configure PUT request
        Utility->>XHR: Apply supplied headers
        Utility->>XHR: Set timeout
        Utility->>XHR: Send Blob
        XHR->>Storage: PUT file bytes
        Storage-->>XHR: HTTP response
        XHR-->>Utility: Progress, load, error, abort, or timeout event
        Utility-->>Caller: Resolve on 2xx or reject on failure
    end
```

### Initial Cancellation Check

Before constructing the XHR, the function checks `signal?.aborted`. If it is already true, the promise rejects immediately with `Upload cancelled` and no network request is opened.

This check avoids a race in which a caller has cancelled before handing the signal to the utility. It also ensures that an already-cancelled upload does not trigger progress or storage-side activity.

### Request Configuration

The request is configured in this order:

1. `xhr.open('PUT', url)` selects the HTTP method and signed URL.
2. Each entry in `headers`, when present, is passed to `xhr.setRequestHeader`.
3. `xhr.timeout` receives `timeoutMs` or the 30-minute default.
4. `xhr.send(file)` begins transmitting the blob.

Headers are sent as given. The utility does not add a default content type, authorization header, cache policy, or custom metadata. This allows the signing service and storage provider to determine the exact header set.

## Progress Reporting

Progress is subscribed through `xhr.upload`, not through the response-side XHR object. The callback runs only when the browser reports a computable total greater than zero:

```typescript
if (event.lengthComputable && event.total > 0) {
  onProgress?.(event.loaded / event.total);
}
```

Consequences for callers:

- `onProgress` may never run when the browser cannot determine the total size.
- The callback receives a ratio rather than a percentage. A caller that renders a percentage can multiply by `100`.
- The utility does not synthesize an initial `0` or final `1`; consumers should derive completion from the resolved promise when needed.
- Progress events represent upload transmission, not server-side processing or persistence.

## Cancellation And Cleanup

The implementation uses an internal `AbortController`, named `listeners`, as a listener-lifetime controller. Every event listener is registered with `listeners.signal`, including the caller's abort listener. Calling `listeners.abort()` removes the registered listeners together.

The `cleanup` function also guards against duplicate terminal events:

1. If the upload has already completed, cleanup returns.
2. Otherwise, it marks the operation complete.
3. It aborts the listener controller.
4. It aborts the XHR if the XHR is not already in the `DONE` state.

The caller's signal is connected to `handleSignalAbort`, which calls `xhr.abort()`. That causes the XHR `abort` event to run `handleAbort`, which performs cleanup and rejects with `Upload cancelled`.

```mermaid
stateDiagram-v2
    [*] --> Configuring
    Configuring --> Uploading: send Blob
    Configuring --> Cancelled: signal already aborted
    Uploading --> Uploading: progress event
    Uploading --> Succeeded: load with 2xx
    Uploading --> Failed: load with non-2xx
    Uploading --> Failed: network error
    Uploading --> TimedOut: timeout event
    Uploading --> Cancelled: caller aborts signal
    Succeeded --> CleanedUp
    Failed --> CleanedUp
    TimedOut --> CleanedUp
    Cancelled --> CleanedUp
    CleanedUp --> [*]
```

The cleanup guard is important because aborting an XHR can produce an event while another terminal event is being handled. Only the first terminal path settles the promise and tears down the request.

## Completion And Error Semantics

| Event or condition | Promise result | Error message |
| --- | --- | --- |
| Signal is aborted before setup | Reject | `Upload cancelled` |
| XHR `load` with status 200–299 | Resolve | None |
| XHR `load` with any other status | Reject | `Upload failed with status <status>: <response text or status text>` |
| XHR `error` | Reject | `Network error during upload` |
| XHR `abort` | Reject | `Upload cancelled` |
| XHR `timeout` | Reject | `Upload timed out` |
| Header or XHR setup throws synchronously | Promise behavior depends on the browser/runtime event loop | The implementation does not add a separate synchronous error wrapper |

A non-2xx response is a failed upload even when the storage service returns a response body. The response body is included in the error when `xhr.responseText` is available; otherwise, the status text is used.

The module does not retry. Retrying, backoff, replacement signed URLs, and user-facing messaging belong to the caller because those decisions depend on the storage provider and upload workflow.

## Typical Usage

The following example shows the intended integration shape. The signed URL and header names are placeholders for values returned by an application-specific upload service; the utility itself does not obtain them.

```typescript
const controller = new AbortController();

try {
  await putFileWithProgress(signedUrl, file, {
    headers: signedUploadHeaders,
    signal: controller.signal,
    timeoutMs: 30 * 60 * 1000,
    onProgress: (fraction) => {
      updateUploadProgress(fraction);
    },
  });

  markUploadComplete();
} catch (error) {
  showUploadError(error);
}

// A cancel action can call this while the request is active.
controller.abort();
```

A caller should retain the `AbortController` for as long as the upload can be cancelled. It should also avoid treating progress reaching `1` as proof that the server accepted the file; only promise resolution confirms a successful 2xx response.

## Integration Responsibilities

### Responsibilities Of The Caller

The caller must:

- Obtain a valid signed or presigned URL before invoking the function.
- Supply all headers required by the signing process and storage provider.
- Keep the URL and headers consistent with the signature.
- Decide whether and when to cancel the upload.
- Display progress and translate errors into product-specific UI states.
- Persist or submit attachment metadata after the upload resolves.
- Decide whether a failed upload should be retried and whether a new signed URL is required.

### Responsibilities Of The Module

The Utils Put File With Progress module:

- Uses `PUT` consistently.
- Sends the exact supplied `Blob`.
- Exposes browser upload progress.
- Enforces the configured timeout.
- Makes terminal outcomes observable through the returned promise.
- Removes event listeners and stops unfinished XHR work after completion.

## Operational Considerations

### Signed URL Expiration

The timeout controls how long the browser waits; it does not extend the signed URL's lifetime. A timeout longer than the URL validity period can still end in a provider-level authorization or expiration error. Callers should request URLs with enough validity for the expected file size and network conditions.

### Content Type And Headers

Because signed storage URLs commonly bind selected headers into their signature, callers must not assume that adding a convenient header is harmless. The utility intentionally passes only the entries supplied by the caller and does not infer a content type from the `Blob`.

### Browser Support

The implementation requires browser APIs for `XMLHttpRequest`, upload progress events, `AbortController`, `AbortSignal`, and abortable event listener registration. It is therefore intended for browser execution rather than a server-only runtime.

### Large Files

The file is sent as one XHR body. The module does not chunk, resume, hash, or checkpoint an upload. Applications that require resumability or multipart transfers need a different transport layer or a storage-specific protocol above this utility.

## Design Invariants

The following invariants describe the behavior maintainers should preserve:

1. Only 2xx responses resolve the promise.
2. An already-aborted signal performs no request setup.
3. Caller headers are forwarded without mutation.
4. Progress is reported only for computable, non-zero totals.
5. Every terminal event performs listener cleanup.
6. A request is settled at most once.
7. External cancellation results in the stable message `Upload cancelled`.
8. The default timeout remains 30 minutes unless explicitly overridden.

## Testing Guidance

Tests for this module should use an `XMLHttpRequest` test double and cover at least:

- Successful 2xx responses.
- Non-2xx responses with both response text and status text.
- Computable progress events and ignored non-computable progress events.
- Cancellation before the function is called.
- Cancellation while the XHR is active.
- Network errors.
- Timeout events.
- Header forwarding and timeout assignment.
- Cleanup after each terminal event.
- Protection against duplicate settlement when multiple terminal signals occur.

The most important observable contract is the promise outcome and its error message. Progress and cleanup should also be asserted because attachment upload UI depends on them even though they are not represented in the resolved value.

## Summary

The Utils Put File With Progress module is a small, provider-neutral upload adapter. It turns a signed URL, a `Blob`, and optional transport controls into a cancellable `PUT` operation with progress reporting. Its narrow scope keeps signing, attachment lifecycle, retry policy, and user experience in the surrounding upload features while centralizing browser-specific XHR behavior in one reusable function.
