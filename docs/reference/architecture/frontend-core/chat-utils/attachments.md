# Attachments

The Attachments module provides the framework-independent attachment pipeline for OpenFrame chat composers. It validates files before upload, coordinates bounded uploads, models tray state transitions, reconciles server-side processing, calculates chat and message limits, and produces the text and accessibility data displayed by the attachment tray.

The module is part of the `@flamingo-stack/openframe-frontend-core` package. It is implemented as pure TypeScript utilities and small stateful helpers, so host applications can connect the behavior to React or another view layer without duplicating validation, upload, or presentation rules.

## Responsibilities

The module covers five closely related responsibilities:

- **Validation:** Detects empty files, oversized files, disallowed formats, and archives before upload. Type detection uses file signatures and text-content probing rather than trusting a filename or browser-provided media type.
- **Upload orchestration:** Creates a server-side draft, uploads bytes to the returned target with progress, and calls the host completion operation.
- **Tray state management:** Converts validation results into tray entries and applies upload and server-status transitions as immutable updates.
- **Limit accounting:** Tracks per-message and per-chat file counts, including files staged locally and sends whose server-side count has not refreshed yet.
- **Presentation and accessibility:** Generates captions, error notes, counters, pending messages, token summaries, accessible names, and the rule that prevents Send while attachment work is incomplete.

## Module Architecture

```mermaid
flowchart TD
    Pick["Picked, dropped, or pasted files"] --> Validation["Attachment validation"]
    Validation --> Stage["Stage checks in tray"]
    Stage --> Queue["Bounded upload queue"]
    Queue --> Upload["Create draft, PUT bytes, complete upload"]
    Upload --> Server["Server processing and status"]
    Server --> Tray["Apply immutable tray updates"]
    Tray --> View["Captions, counter, accessibility, Send gate"]
    Tray --> Message["Ready attachments on message send"]
    Message --> Tally["Chat count reconciliation"]
    Tally --> Validation
```

The implementation deliberately separates pure state and presentation functions from network orchestration. The upload hook or composer owns timers, requests, abort controllers, and rendered state; the Attachments utilities provide deterministic operations that can be tested independently.

## Core Components

### Attachment Validation

Source: [`openframe-attachment-validation.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/openframe-attachment-validation.ts)

`OpenFrameAttachmentCounts` supplies the current staged message count and chat count. `validateOpenFrameAttachments` processes files in input order and returns one `OpenFrameAttachmentCheck` for each file.

Validation proceeds as follows:

1. Reject files larger than the profile's `maxFileBytes` without reading their contents.
2. Derive the filename extension using the attachment profile.
3. Reject a known extension that is not allowed by the profile. An archive receives `ARCHIVE_NOT_ALLOWED` when archives are disabled.
4. Reject zero-byte files as `EMPTY_FILE`.
5. Read file bytes using `Blob.arrayBuffer` where available, with a `FileReader` fallback for older webviews.
6. Identify binary formats from magic bytes through `file-type`.
7. Require a sniffed media type to be present in the profile. A ZIP or other archive remains an archive even if its filename was changed.
8. For extension-based text formats with no magic signature, probe up to 8,192 bytes and verify that the content decodes without NUL characters. UTF-8, UTF-16 byte-order marks, and the CSV fallback are handled to match server interpretation.
9. Apply message and chat limits after type validation. A file refused only because of a limit retains its detected media type so it can be retried when a slot becomes available.

The client-side result is an early rejection mechanism, not a security boundary. The server performs its own checks after upload.

```mermaid
flowchart TD
    File["Candidate file"] --> Size{{"Within size limit?"}}
    Size -->|"No"| TooLarge["TOO_LARGE"]
    Size -->|"Yes"| Extension["Check extension and archive policy"]
    Extension --> Empty{{"Has bytes?"}}
    Empty -->|"No"| EmptyError["EMPTY_FILE"]
    Empty -->|"Yes"| Sniff["Read bytes and inspect signature"]
    Sniff --> Signature{{"Known signature?"}}
    Signature -->|"Yes"| Allowed{{"Media type allowed?"}}
    Signature -->|"No"| Text["Probe allowed text type"]
    Text --> TextResult{{"Decodes as text?"}}
    TextResult -->|"No"| TypeError["TYPE_NOT_ALLOWED"]
    TextResult -->|"Yes"| Limits["Apply message and chat limits"]
    Allowed -->|"No archive"| ArchiveError["ARCHIVE_NOT_ALLOWED"]
    Allowed -->|"No other type"| TypeError
    Allowed -->|"Yes"| Limits
    Limits --> Result["Accepted or limit-refused result"]
```

### Upload Handlers and Queue

Source: [`openframe-attachment-upload.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/openframe-attachment-upload.ts)

`OpenFrameUploadHandlers` defines the lifecycle callbacks for one upload:

- `onCreated` receives the server attachment ID immediately after draft creation.
- `onProgress` receives whole-number percentages, with repeated values suppressed.
- `onUploaded` receives the completion status when the host returns one.
- `onFailed` receives a normalized attachment error code.

`uploadOpenFrameAttachment` never rejects for an ordinary upload failure. It reports failures through `onFailed`, ignores callbacks after the abort signal is cancelled, and performs this sequence:

```mermaid
sequenceDiagram
    participant Composer
    participant Uploader
    participant Storage
    participant Server
    Composer->>Uploader: createUpload(name, mediaType, size)
    Uploader-->>Composer: attachment ID, URL, headers
    Composer->>Storage: PUT file with progress
    Storage-->>Composer: progress events
    Composer->>Uploader: completeUpload(attachment ID)
    Uploader->>Server: Validate and process draft
    Server-->>Uploader: optional status
    Uploader-->>Composer: uploaded status
```

`OpenFrameUploadQueue` limits concurrent work while preserving insertion order. `add` starts work immediately when capacity exists; later entries wait. `remove` only removes queued entries, while cancellation of an active upload is controlled by that upload's `AbortSignal`. `clear` drops all work that has not started. Each task releases its slot in a `finally` callback, including when the task fails.

### Tray State And Server Status

Source: [`openframe-attachment-tray.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/openframe-attachment-tray.ts)

`OpenFrameTrayEntry` stores client-side data beside the visible item: the original `File`, detected media type, server attachment ID, abort controller, upload completion time, restoration state, and local limit-refusal state.

A visible attachment follows this general lifecycle:

```mermaid
stateDiagram-v2
    [*] --> Uploading: accepted by client
    [*] --> Error: rejected by client
    Uploading --> Uploading: progress or token update
    Uploading --> Scanning: server reports scan
    Uploading --> Ready: server reports ready
    Uploading --> Error: upload or server failure
    Scanning --> Ready: scan passes
    Scanning --> Error: blocked or failed
    Error --> Uploading: local limit slot refilled
    Ready --> [*]: included in message
```

`stageOpenFrameChecks` creates tray items in pick order. Accepted files start in `uploading` with zero progress and may receive a local image preview. Client-side `MESSAGE_LIMIT` and `CHAT_LIMIT` results are retained as waiting entries rather than permanently rejected. Other validation errors become visible error items and are excluded from sending.

Important transition helpers include:

- `patchOpenFrameItem` applies a shallow immutable update to one item.
- `failOpenFrameItem` changes an item to `error`, clears progress, and records the error code.
- `openFrameUploadPercent` caps visible upload progress at 99%; 100% is reserved for completion by the server.
- `applyOpenFrameServerStatus` maps `ready`, `scanning`, `blocked`, `failed`, and token-estimate updates to tray state. A local image preview is preserved when the server returns a ready thumbnail.
- `isFinalOpenFrameStatus` identifies `ready`, `blocked`, and `failed` as terminal server states.
- `openFrameWaitingFiles` and `overdueOpenFrameFiles` support polling and timeout handling for uploaded files awaiting readiness.
- `countOpenFrameStatusFailure` permits three consecutive failed status reads before waiting files are failed and the failure counter restarts.

### Limit Refill And Chat Tally

The module distinguishes a file refused by the client's current limit calculation from one refused by the server. `openFrameLimitRefills` checks waiting files in tray order against newly available message and chat slots. `applyOpenFrameLimitRefill` moves files that fit back to `uploading` and relabels files still blocked by the applicable limit.

`OpenFrameChatTally` handles an eventually refreshed server attachment count. `base` is the last known server count, while `inFlight` contains IDs taken by sends made locally since that count. This prevents the composer from undercounting files while a message send is not yet reflected in the dialog count.

The tally rules are:

- A missing count leaves an already empty tally empty; a previously initialized tally is reset.
- The first count initializes the tally.
- A lower count starts a new baseline, because another dialog or refresh may have changed the conversation.
- A higher count consumes the oldest locally in-flight IDs corresponding to the increase.
- `openFrameChatTallySent` adds IDs once a send takes files.
- `openFrameChatTallyRestored` removes IDs when a failed send returns files to the tray.
- `openFrameChatFileCount` combines thread IDs, exclusions, and the server tally, using the larger consistent count when older thread pages are not loaded.

### Ready Attachments And Message Serialization

`openFrameReadyAttachments` selects only tray items in the `ready` state and pairs them with their server IDs. `openFrameSentAttachmentOf` converts a ready tray item into the durable message representation: ID, filename, media type, and byte size. It intentionally does not serialize a local thumbnail because that preview belongs to the temporary tray and cannot be relied on after the message is sent.

## Presentation And Accessibility

Source: [`openframe-attachment-view.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/openframe-attachment-view.ts)

`OpenFrameTraySummary` is the view-model contract for attachment tiles and the surrounding tray. `summarizeOpenFrameTray` computes:

- Message and chat counts and a counter such as `2/10 · 5/20 in chat`.
- Number of pending, refused, and token-estimated files.
- Per-file error notes in tray order.
- A pending note while uploads or scans are active.
- A left-out note while refused files remain.
- A message-limit note when restored files cause the staged set to exceed the message limit.
- A context-capacity note when staged token estimates exceed the remaining context.
- `sendBlocked`, which is true while files are uploading, scanning, over the message limit, or over the remaining context.

Other presentation helpers provide consistent UI behavior:

- `splitFileNameForTile` preserves the last four stem characters and extension while shortening long names.
- `formatTokenEstimate` renders estimates such as `~840`, `~2.6k`, and `~12k`.
- `isImageAttachment` uses the media type when present and falls back to the recognized extension.
- `attachmentCaption` renders size, upload progress, scanning state, token estimate, or a user-facing error caption.
- `attachmentAccessibleName` combines filename, image/file classification, formatted size, and spoken state.
- `readyOpenFrameAttachments` returns the files eligible for message serialization.

Error captions and notes deliberately distinguish local and server outcomes. For example, an archive receives a format-not-allowed caption but a more specific note explaining that archives cannot yet be sent, while a blocked file is identified as blocked by the security scan.

## End-To-End Processing Flow

```mermaid
flowchart LR
    User["User selects files"] --> Check["Validate by profile"]
    Check -->|"Rejected"| ErrorTile["Error tile and note"]
    Check -->|"Accepted"| Staged["Staged uploading tile"]
    Check -->|"Limit only"| Waiting["Waiting limit tile"]
    Staged --> Queue["UploadQueue"]
    Queue --> Draft["Create server draft"]
    Draft --> Put["PUT bytes with progress"]
    Put --> Complete["Complete upload"]
    Complete --> Poll["Read server status"]
    Poll -->|"Scanning"| ScanTile["Scanning tile"]
    Poll -->|"Ready"| Ready["Ready tile"]
    Poll -->|"Blocked or failed"| ErrorTile
    Waiting --> Refill["Recalculate free slots"]
    Refill --> Staged
    Ready --> Send["Serialize on Send"]
    Send --> Count["Update local chat tally"]
```

## Integration Contract

A host composer should provide the following integration pieces:

1. An `OpenFrameAttachmentProfile` describing allowed media types, size, archive policy, per-message limit, per-chat limit, and token-display behavior.
2. An `OpenFrameAttachmentUploader` implementation that creates an upload target and completes the upload through the host API.
3. An abort signal for each active upload and a removal path that cancels active work or removes queued work.
4. A server-status polling or subscription mechanism that applies `applyOpenFrameServerStatus` until a final status is reached.
5. The current chat attachment count and staged attachment IDs for `openFrameChatFileCount`.
6. The tray view model from `summarizeOpenFrameTray` for rendering and Send gating.

The module does not define the server endpoint, persistence model, or rendered UI. Those are supplied by the consuming chat application and its attachment profile and uploader contracts.

## Invariants And Edge Cases

- File extensions and browser MIME types are not authoritative for binary files; magic bytes determine the real type.
- A renamed executable or archive cannot bypass the allowlist.
- Empty files are refused before byte inspection.
- Text files without signatures are accepted only when their extension is allowed and their probe decodes as server-compatible text.
- Upload progress never displays 100% before the server completion step.
- Aborted uploads do not invoke lifecycle callbacks after cancellation.
- A server-rejected limit result is not treated as a locally refillable limit refusal.
- A local image preview takes precedence over a server thumbnail when a file becomes ready.
- A failed send can restore ready files to the tray; those files are excluded from the chat count until resent or removed.
- Send excludes error items, but still waits for uploading and scanning items and for context or message-limit violations.
- The server repeats validation, so client validation improves user experience but must not be treated as authorization or malware protection.

## Related Source Modules

The Attachments module consumes attachment profiles and uploader contracts from the chat protocol layer, plus the shared upload-progress and file-size utilities in the frontend core package. Those contracts define the profile values, server status shapes, error codes, and upload target used by the functions documented here.
