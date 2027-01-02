# Forms And User Feedback

Forms And User Feedback is a set of React and TypeScript hooks in `openframe-frontend-core` for reliable visitor interactions. It combines contact-message submission, clipboard feedback, recoverable form drafts, and shared toast notifications.

The module is intentionally host-agnostic. Runtime contexts provide endpoint URLs and navigation behavior, while the hooks manage state, validation boundaries, browser lifecycle events, and user-visible feedback.

## Scope And Responsibilities

Forms And User Feedback provides four related capabilities:

- **Contact submission**: Sends JSON contact messages to the runtime-provided contact endpoint, exposes submission state, reports success or failure, and optionally redirects.
- **Clipboard actions**: Writes text through the shared clipboard utility, displays success or failure feedback, and exposes a temporary `copied` state.
- **Form rescue**: Persists non-empty public-form progress locally and, when configured, remotely. It restores drafts from resume links or local storage and closes attempts after successful submission.
- **Toast normalization**: Presents a single toast API for the hooks while translating the hook-level `destructive` variant to the UI toaster's `error` variant.

The source implementation is in the [OpenFrame frontend core hooks](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/hooks).

## Architecture Overview

```mermaid
flowchart LR
    FormUI["Form or interactive UI"] --> Contact["Contact submission"]
    FormUI --> RescueAdapter["React Hook Form adapter"]
    RescueAdapter --> Rescue["Form rescue"]
    FormUI --> Clipboard["Clipboard hook"]
    Contact --> Endpoints["Runtime endpoint context"]
    Rescue --> Endpoints
    Contact --> ContentFetch["Embedded content fetch"]
    Rescue --> ContentFetch
    Clipboard --> ClipboardWriter["Shared clipboard writer"]
    Contact --> ToastHook["Toast hook"]
    Clipboard --> ToastHook
    ToastHook --> Toaster["UI toaster and Sonner dismissal"]
    Rescue --> BrowserStorage["Local storage and page lifecycle"]
    Contact --> Navigation["Imperative navigation"]
```

### Core Components

| Component | Responsibility | Important outputs |
| --- | --- | --- |
| `useContactSubmission` | Coordinates contact-message submission | `submit`, `isSubmitting`, `isSuccess`, `setIsSuccess` |
| `postContactMessage` | Performs the contact HTTP request | Resolves on any successful response, throws a visitor-safe error otherwise |
| `contactSentToast` | Builds the success toast payload | Success title, description, and variant |
| `useRedirectOnceSent` | Performs delayed post-success navigation | No return value; cleans up its timer |
| `useCopyToClipboard` | Wraps clipboard writes with state and notifications | `copy`, `copied` |
| `useFormRescue` | Tracks, saves, restores, and completes form attempts | `track`, `submitFields`, `complete` |
| `useRescuedForm` | Adapts form rescue to `react-hook-form` | A stable `FormRescueHandle` |
| `useToast` and `toast` | Normalizes notification calls | `toast`, `dismiss`, and `promise` |

## Contact Submission

### Data Contract

`ContactMessage` requires the following fields:

- `name`
- `email`
- `helpCategory`
- `message`

It also supports optional contact fields such as `linkedin_url`, `companySize`, `referralSource`, and `rdt_cid`. Its permissive index signature allows tracking metadata, A/B-test fields, and future form-specific values to pass through to the API. The API remains responsible for deciding which fields it stores.

`ContactSubmissionOptions` supports:

- `userId`: Optional authenticated-user identifier added to the request as `user_id`.
- `successRedirectUrl`: Optional URL used after a successful submission.
- `successToastMessage`: Optional host-specific text appended to the success description.
- `onSuccess`: Optional callback invoked after the success state is set.

The implementation is documented in [`use-contact-submission.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-contact-submission.ts).

### Request Behavior

`postContactMessage` sends a `POST` request to the `contactUrl` supplied by `useRequiredEndpointsRuntime`. The request uses JSON and adds `user_id` even when the value is absent. A successful HTTP response resolves without reading the response body. This is important because a successful endpoint may return an empty body.

Failure handling is deliberately visitor-oriented:

- A transport or connection failure becomes `We could not send your message. Check your connection and try again.`
- A non-success response is parsed when possible and passed through the shared API error formatter.
- If the server gives no usable reason, the fallback is `We could not send your message. Please try again.`

### Submission State Flow

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Submitting: submit called
    Submitting --> Success: request resolves
    Submitting --> Failure: request throws
    Success --> Idle: caller resets state
    Success --> Redirecting: success URL exists
    Redirecting --> [*]: delayed navigation
    Failure --> Idle: error toast and caller handling
    Submitting --> Submitting: duplicate submit ignored
```

When the request resolves, `useContactSubmission` sets `isSuccess`, emits `contactSentToast`, and invokes `onSuccess` from an effect when supplied. The `submit` function rethrows failures after displaying the destructive toast, so a form can implement additional local error behavior.

### Redirect Semantics

`useRedirectOnceSent` waits `1,500` milliseconds before navigating. The delay gives the visitor time to read the success toast. It clears the timer when dependencies change or the component unmounts.

Relative URLs are treated as host-owned routes and passed to `executeNavigationImperative` with `hostRoute: true`. Absolute URLs use the normal navigation rule. Navigation always uses the same tab.

## Clipboard Feedback

`useCopyToClipboard` exposes a single asynchronous `copy` operation:

```typescript
const { copy, copied } = useCopyToClipboard({
  successDescription: 'Invite link copied',
});

await copy(inviteLink);
```

The value may be a string or a deferred clipboard value represented by the shared `ClipboardValue` type. The hook delegates the actual write to `writeClipboard`, which keeps browser clipboard behavior centralized.

### Success And Failure Behavior

On success, the hook:

1. Shows a success toast.
2. Sets `copied` to `true`.
3. Resets `copied` after `resetDelay`, which defaults to two seconds.
4. Replaces an existing reset timer when another copy occurs.

On failure, it shows an error toast and returns `false`. If a deferred value itself failed to resolve, its error message is preferred when available; otherwise the configured `errorDescription` is used. A successful copy returns `true`.

The hook tracks unmount state so a clipboard promise that resolves after unmount cannot update React state. Cleanup also clears the pending reset timer.

The implementation is in [`use-copy-to-clipboard.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-copy-to-clipboard.ts).

## Form Rescue

Form rescue protects partially completed public forms from accidental navigation, tab closure, or interrupted sessions. It is designed as a non-blocking enhancement: network and storage failures are swallowed, and no rescue operation delays the primary form submission.

The implementation is in [`use-form-rescue.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-form-rescue.ts).

### Attempt Lifecycle

```mermaid
flowchart TD
    Mount["Form mounts"] --> ResumeCheck{"Resume token available?"}
    ResumeCheck -->|"Yes and remote drafts configured"| RemoteRestore["Fetch remote draft"]
    ResumeCheck -->|"No"| LocalRestore["Read local draft"]
    RemoteRestore -->|"Matching draft"| Restore["Restore sanitized values"]
    RemoteRestore -->|"Missing or invalid"| LocalRestore
    LocalRestore -->|"Valid recent draft"| Restore
    LocalRestore -->|"No valid draft"| Ready["Ready for input"]
    Restore --> Ready
    Ready --> Edit["Track visible field change"]
    Edit --> LocalSave["Write local draft"]
    Edit --> Debounce["Schedule debounced remote save"]
    Debounce --> RemoteSave["Send progress and metadata"]
    Ready --> Hidden["Tab hidden or page leaves"]
    Hidden --> Keepalive["Final keepalive save"]
    Ready --> Submit["Host submits form"]
    Submit --> Complete["Close attempt and clear local draft"]
    Complete --> Fresh["Start fresh attempt"]
```

### What Is Stored

Only fields named by `fieldNames` are considered visible and eligible for rescue. Before persistence, values are sanitized by the shared form-rescue utilities. The progress record includes:

- A generated `attempt_id`.
- The form identifier.
- Sanitized visible values.
- Names of filled fields.
- The last edited field.
- Completion percentage.
- The current source path.
- Optional UTM values from the page URL.
- An optional resume token.
- Optional humanity signals supplied by the host.

Hidden or unlisted fields are never added by `useFormRescue`. This limits accidental capture of values that the form did not explicitly make eligible for rescue.

### Local Drafts

Local drafts use the storage prefix `form-rescue:v1:` followed by the form identifier. A draft contains an attempt identifier, sanitized values, and a timestamp. Drafts older than seven days are ignored. Storage errors, including blocked or full storage, do not prevent the remote rescue path or the primary submit path from operating.

### Remote Drafts

When `EndpointsRuntime.formDraftsUrl` is available, progress is sent with `POST` after a debounce interval defined by the shared rescue utility. Saves are fire-and-forget. The hook also performs a final keepalive save when the document becomes hidden or the page emits `pagehide`.

A resume token in the URL takes precedence over the device-local draft when the remote endpoint is configured. If the token is invalid, the form does not match, or the request fails, the hook falls back to the local draft.

### Completion And Resubmission

`submitFields()` returns the rescue fields that the host should spread into the real submission body:

- The current attempt field.
- The resume field when a resume token exists.

After a successful submission, `complete()` records the submitted event, clears the local draft, and resets the internal attempt state. This allows a second submission from the same mounted page to create a new attempt rather than reusing the completed one. `completeFormRescue` provides the same completion behavior for flows whose form component has already unmounted.

### Rescue Events

The hook emits shared rescue events for meaningful lifecycle transitions:

- A visitor starts filling a form.
- An email-like value captures a lead.
- Progress is saved.
- A resume link restores a draft.
- A tab or page is abandoned.
- A submission completes.

Event payloads include the form identifier and, where available, attempt identifier, filled fields, last field, and completion percentage.

## React Hook Form Integration

`useRescuedForm` is the preferred integration for `react-hook-form` forms. It wires three concerns into one adapter:

1. It subscribes to `watch` and forwards changes to `useFormRescue`.
2. It restores saved values through `setValue`.
3. It exposes `submitFields()` and `complete()` to the host submit handler.

The implementation is in [`use-rescued-form.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-rescued-form.ts).

Restoration is conservative: a saved value only fills an empty field and never overwrites input already entered by the visitor. One level of nested form state is flattened before tracking, so values such as `formFields.company` can be stored using the configured field name `company`. For nested restoration, `fieldPath` maps the rescue field name back to its `react-hook-form` path.

Forms that do not use `react-hook-form` can call `useFormRescue` directly and invoke `track` from their own change handling.

## Toast Notification Boundary

The `useToast` hook and `toast` function form the notification boundary used by contact submission and clipboard actions. The implementation is in [`use-toast.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-toast.ts).

`ToastOptions` supports a title, description, variant, duration, and dismissibility. The hook exposes:

- `toast`: Show a normalized application toast.
- `dismiss`: Dismiss Sonner notifications.
- `promise`: Access Sonner promise notifications for consumers that need them.

The adapter translates `destructive` to the toaster's `error` variant and leaves supported variants such as `success`, `info`, and `warning` unchanged. Passing a string to `toast` is shorthand for a title-only notification.

```mermaid
flowchart LR
    Caller["Feature hook"] --> ToastAPI["toast options"]
    ToastAPI --> Normalize["Normalize variant"]
    Normalize --> Show["showToast"]
    Show --> UI["Application toaster"]
    ToastAPI --> Sonner["Sonner dismissal and promises"]
```

## Dependency And Runtime Boundaries

Forms And User Feedback depends on runtime-provided services rather than hard-coding deployment details:

| Boundary | Used by | Purpose |
| --- | --- | --- |
| Endpoints runtime | Contact submission and form rescue | Supplies contact and draft endpoint URLs; missing required contact context is an error |
| Embedded content fetch | Contact submission and remote rescue | Performs host-aware HTTP requests, including keepalive requests |
| Chat runtime | Post-success redirect | Supplies navigation context for embedded and host pages |
| Shared API error formatter | Contact submission | Converts server failure payloads to visitor-facing messages |
| Shared form-rescue utilities | Form rescue | Defines sanitization, identifiers, completion metrics, event names, and request fields |
| Shared clipboard writer | Clipboard hook | Centralizes browser clipboard writes and deferred values |
| UI toaster and Sonner | All notifications | Renders messages and handles dismissal or promise notifications |

The hooks do not own server persistence, API schema validation, clipboard permissions, or application routing. Those concerns remain behind the corresponding runtime and utility boundaries.

## Operational Guidance

### Building A Contact Form

1. Mount the required endpoints runtime provider.
2. Call `useContactSubmission` with only the host-specific options needed.
3. Disable the submit control while `isSubmitting` is true.
4. Pass a `ContactMessage` to `submit`.
5. Render an in-place success state from `isSuccess`, or provide a success redirect.
6. Catch the rethrown error if the form needs field-level or custom handling.

### Adding Form Rescue

1. Define a rescue form identifier through the shared form-rescue configuration.
2. List only visitor-visible fields in `fields` or `fieldNames`.
3. Pass the same humanity signals to rescue saves and the actual form submit.
4. Spread `submitFields()` into the successful submission request.
5. Call `complete()` only after the server confirms success.
6. Treat rescue as best-effort and keep the primary submission independent of it.

### Using Clipboard Feedback

1. Call `useCopyToClipboard` in a client component.
2. Customize default words at hook creation when a feature has consistent terminology.
3. Supply per-copy words when one component copies multiple kinds of data.
4. Use the returned boolean to distinguish a completed copy from a refused or failed copy.

## Failure Modes And Safeguards

- **Missing contact endpoint provider**: `useRequiredEndpointsRuntime` fails early, making misconfiguration visible during integration.
- **Network failure during contact submission**: A stable connection message is shown and the error is rethrown.
- **Server rejection**: The API-provided reason is used when available, with a safe fallback otherwise.
- **Duplicate contact submission**: Calls made while a request is active are ignored.
- **Unmount during clipboard resolution**: State updates and timer scheduling are suppressed after unmount.
- **Unavailable local storage**: Rescue continues with remote saving when possible.
- **Unavailable remote draft endpoint**: Rescue falls back to local storage only.
- **Stale local draft**: Drafts older than seven days are discarded.
- **Visitor-entered values overwritten during restore**: Restoration fills only empty fields.
- **Rescue save failure**: The failed save is swallowed; later edits can trigger another attempt.
- **Premature rescue completion**: Hosts should call `complete()` only after the primary submission succeeds.

## Source Reference

- [`use-contact-submission.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-contact-submission.ts)
- [`use-copy-to-clipboard.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-copy-to-clipboard.ts)
- [`use-form-rescue.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-form-rescue.ts)
- [`use-rescued-form.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-rescued-form.ts)
- [`use-toast.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-toast.ts)
