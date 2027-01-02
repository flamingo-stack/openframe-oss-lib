# Ui File Upload

The Ui File Upload module provides a reusable client-side React control for selecting, validating, displaying, removing, and downloading files. It supports browser file inputs and drag-and-drop, as well as asynchronous host pickers that return file-like handles. The same component can operate in a simple controlled mode or coordinate with an external upload workflow through managed file entries.

The implementation is published by the `@flamingo-stack/openframe-frontend-core` package in `openframe-frontend-core/src/components/ui/file-upload.tsx`.

## Purpose and Scope

Ui File Upload is a presentation and input boundary. It does not upload bytes, call an API, create presigned URLs, or persist attachments. Instead, it:

- Collects files from the browser input, a dropzone, window-level drops, or an optional host picker.
- Validates file type, individual size, and aggregate file count.
- Returns accepted files through `onChange`.
- Displays either caller-controlled `File` values or externally managed upload states.
- Delegates managed-file removal and download actions to callbacks supplied by the host.
- Presents validation and caller-provided errors through `FieldWrapper`.

```mermaid
flowchart LR
    User["User"] --> Sources["Input, Dropzone, or Host Picker"]
    Sources --> Validation["Type, Size, and Count Validation"]
    Validation -->|"Accepted files"| Change["onChange Callback"]
    Validation -->|"Rejected files"| Error["Validation Error"]
    Change --> Host["Host Upload or Form State"]
    Host -->|"value"| Simple["Simple Controlled Display"]
    Host -->|"managedFiles"| Managed["Managed Upload Display"]
    Managed -->|"Remove or Download"| Host
```

## Architecture Overview

The module is a single generic React component with three exported data contracts:

- `FileUploadCandidate` describes the metadata needed for validation: `name`, `size`, and `type`.
- `FileUploadValue<T>` is the value returned by the component. Browser input and drop events always produce `File` objects; a custom picker can return a host-specific candidate type as well.
- `ManagedFileEntry` describes the externally owned state of an asynchronous upload.
- `FileUploadProps<T>` configures the component and defines its callbacks.

The component composes two local UI dependencies: `FieldWrapper` provides the field label and error region, while `Button` supplies the clickable dropzone and row actions. The remaining imports are icons and the `cn` class-name utility.

```mermaid
flowchart TD
    Props["FileUploadProps"] --> Component["FileUpload Component"]
    Candidate["FileUploadCandidate"] --> Component
    ManagedEntry["ManagedFileEntry"] --> Component
    Component --> Wrapper["FieldWrapper"]
    Component --> Input["Hidden File Input"]
    Component --> Dropzone["Button Dropzone"]
    Component --> Rows["File or Managed Rows"]
    Rows --> Actions["Remove and Download Actions"]
```

## Data Contracts

### `FileUploadCandidate`

`FileUploadCandidate` is the structural minimum required by validation and rendering:

| Property | Type | Purpose |
| --- | --- | --- |
| `name` | `string` | Display name and extension used for extension matching. |
| `size` | `number` | Size in bytes compared with `maxSize` and formatted for display. |
| `type` | `string` | MIME type compared with exact or wildcard MIME patterns. |

A browser `File` satisfies this shape. A native-shell handle may also satisfy it without exposing file bytes to the WebView.

### `FileUploadValue<T>`

The value type is `T | File`, where `T` extends `FileUploadCandidate` and defaults to `File`. This preserves browser `File` values for normal input and drop events while allowing `pickFiles` to return a host-defined handle type.

### `ManagedFileEntry`

Managed entries represent upload state owned by the parent:

| Property | Type | Purpose |
| --- | --- | --- |
| `id` | `string` | Stable identifier used for removal and download callbacks. |
| `fileName` | `string` | Name rendered in the managed row. |
| `fileSize` | `number` | Size rendered in a human-readable format. |
| `status` | `uploading \| uploaded \| error` | Controls progress, download availability, and error styling. |
| `error` | `string` | Optional failure message shown for an error entry. |

The component never changes a managed entry directly. The parent updates `managedFiles` after handling `onChange`, `onRemoveManagedFile`, or its own upload result.

## Operating Modes

### Simple Controlled Mode

Use `value` and `onChange` when the parent wants the component to represent selected browser files or host handles directly. In multiple mode, accepted files are appended to the current `value` array. In single mode, the selected value replaces the existing value.

Removing a simple file filters it by its displayed array index. If the last file is removed, the component calls `onChange(undefined)`.

### Managed Upload Mode

Set `managedFiles` when an external asynchronous workflow owns upload state. In this mode:

- The visible list comes from `managedFiles`, not `value`.
- New selections still pass through validation and are delivered to `onChange` as new files or handles.
- The parent maps those files to upload entries and supplies updated status objects.
- A download button is shown only when `onDownloadManagedFile` is supplied and the entry is `uploaded`.
- The remove button calls `onRemoveManagedFile` with the entry ID when the component is not disabled.
- The current managed entry count is used for `maxFiles` validation.

Although the prop documentation identifies `onRemoveManagedFile` as required with `managedFiles`, the implementation uses optional chaining. If the callback is absent, the remove action has no effect.

```mermaid
sequenceDiagram
    participant User
    participant Upload as Ui File Upload
    participant Host as Host Upload Workflow
    participant State as Managed File State

    User->>Upload: Select or drop files
    Upload->>Upload: Validate type, size, and count
    Upload-->>Host: onChange with accepted files
    Host->>Host: Start upload and track identifier
    Host->>State: Update uploading entry
    State-->>Upload: managedFiles
    Host->>State: Update uploaded or error status
    State-->>Upload: managedFiles
    User->>Upload: Remove or download entry
    Upload-->>Host: Callback with managed entry id
```

## File Acquisition

### Browser Input

The component always renders a hidden `input` with `type="file"`. Its `accept` and `multiple` attributes mirror the corresponding props. Clicking the dropzone opens this input when `pickFiles` is not provided. After a successful selection or removal, the input value is reset so the same file can be selected again.

### Local Drag-and-Drop

The dropzone handles `dragenter`, `dragover`, `dragleave`, and `drop`. Drag events are prevented from reaching the browser and update the `dragActive` state. A file drop is read from `dataTransfer.files` and follows the same validation path as input selection.

### Window-Level Drops

When `acceptWindowDrops` is enabled and the component is not disabled, listeners are installed on `window`. They:

1. Ignore drag events that do not advertise the `Files` data-transfer type.
2. Prevent the browser's default file-open behavior.
3. Maintain a counter to avoid prematurely clearing active state during nested drag events.
4. Route dropped files to the current file handler.
5. Remove all listeners when the option changes or the component unmounts.

The current handler is stored in a ref. This allows the window listener to remain stable while using the latest props and controlled values.

### Host Picker

When `pickFiles` is supplied, clicking the dropzone calls that asynchronous function instead of the hidden browser input. The function must resolve to an array of `T` values. An empty array is treated as cancellation. A rejected promise is converted to the component's local validation error, using the rejection message when it is an `Error` and otherwise using `Could not open the file picker`.

Host-picker selections use the same type, size, and count validation as browser selections. Window-level drops still produce browser `File` objects.

## Validation and Selection Flow

Validation is performed by `validateFiles` before `onChange` is called. An empty incoming collection is ignored without producing an error. In single-file mode, only the first incoming item is considered. In multiple mode, all incoming items are checked and the new count is compared with the current count.

```mermaid
flowchart TD
    Start["Files Received"] --> Empty{{"Any files?"}}
    Empty -->|"No"| Ignore["Return Without Change"]
    Empty -->|"Yes"| Limit["Limit to First File in Single Mode"]
    Limit --> Type["Check Accepted MIME or Extension"]
    Type -->|"Invalid"| TypeError["Set Type Error"]
    Type -->|"Valid"| Size["Check Maximum File Size"]
    Size -->|"Too Large"| SizeError["Set Size Error"]
    Size -->|"Valid"| Count{{"Multiple Count Within Limit?"}}
    Count -->|"No"| CountError["Set Count Error"]
    Count -->|"Yes"| Emit["Call onChange"]
    Emit --> Reset["Reset Browser Input"]
```

### Accepted Type Matching

The `accept` value is split on commas, trimmed, and compared case-insensitively. The following patterns are supported:

- `*/*` or an empty pattern set accepts every file.
- A pattern beginning with a dot matches the file-name suffix, such as `.pdf`.
- A pattern ending in `/*` matches a MIME type family, such as `image/*`.
- Any other pattern requires an exact MIME type match, such as `application/pdf`.

The component reports `File "name" is not an accepted type` for a type failure.

### Size and Count Limits

`maxSize` defaults to 10 MiB, using 1,048,576 bytes per MiB. `maxFiles` defaults to 10 and is checked only when `multiple` is true. The count includes existing simple values or existing managed entries. The component reports the formatted size limit or the configured maximum count in its error message.

Validation is all-or-nothing for the incoming batch: when any candidate fails, none of the candidates in that acquisition event are sent to `onChange`.

## Rendering and Interaction States

The outer control is wrapped in `FieldWrapper`. The displayed error is selected in this order:

1. The caller-provided `error` prop.
2. The internal validation or picker error.
3. No error when neither exists.

When files exist, rows render before the dropzone. A single-file component hides the dropzone after a file is selected. Multiple-file mode keeps it visible so more files can be attached.

Each simple row displays a generic file icon, a truncated file name, a formatted size, and an enabled remove action. Each managed row additionally displays:

- A spinner and `Uploading...` for `uploading`.
- The managed error text or `Upload failed` for `error`.
- A download action for `uploaded` entries when a download callback exists.
- Error-tinted row styling for failed uploads.

`maxListHeight` applies an independently scrolling maximum height to the file list. Without it, the list hides overflow rather than scrolling.

The dropzone uses the provided `icon`, or an image-plus icon by default, and displays configurable `label` and `description` text. While dragging files over the dropzone, its border changes to the accent style. When disabled, acquisition handlers return early, the input and dropzone are disabled, and row actions are not rendered.

## Public Props

| Prop | Type | Default | Description |
| --- | --- | --- | --- |
| `value` | `FileUploadValue<T> \| FileUploadValue<T>[]` | — | Controlled simple-mode selection. |
| `onChange` | callback | required | Receives accepted files, an array, or `undefined` after removal. |
| `managedFiles` | `ManagedFileEntry[]` | — | External async-upload entries and display source. |
| `onRemoveManagedFile` | `(id: string) => void` | — | Handles managed-entry removal. |
| `onDownloadManagedFile` | `(id: string) => void` | — | Handles download requests for uploaded entries. |
| `accept` | `string` | `*/*` | Comma-separated MIME, wildcard, or extension patterns. |
| `maxSize` | `number` | 10 MiB | Maximum size per file in bytes. |
| `maxFiles` | `number` | 10 | Maximum total files when `multiple` is enabled. |
| `multiple` | `boolean` | `false` | Enables multiple selection and keeps the dropzone visible. |
| `label` | `string` | `Upload Files` | Primary dropzone text. |
| `description` | `string` | `(Click Here or Drag and Drop)` | Secondary dropzone text. |
| `fieldLabel` | `string` | — | Label passed to `FieldWrapper`. |
| `labelVariant` | `default \| large` | — | Field-label scale passed to `FieldWrapper`. |
| `disabled` | `boolean` | `false` | Disables selection and hides row actions. |
| `error` | `string` | — | Caller-controlled error, with precedence over local errors. |
| `className` | `string` | — | Additional wrapper class name. |
| `icon` | `ReactNode` | image-plus icon | Custom dropzone icon. |
| `maxListHeight` | `number \| string` | — | Maximum file-list height with vertical scrolling. |
| `acceptWindowDrops` | `boolean` | `false` | Routes file drops anywhere in the window to this component. |
| `pickFiles` | `() => Promise<T[]>` | — | Optional asynchronous host picker. |

## Integration Guidance

### Simple Form Integration

Use a controlled `value` and pass the callback into the form state. The component does not mutate the supplied array; in multiple mode it creates a new array containing the previous values and accepted additions.

```tsx
<FileUpload
  value={files}
  onChange={nextFiles => setFiles(nextFiles ?? [])}
  accept="image/*,.pdf"
  multiple
  maxFiles={5}
/>
```

### Asynchronous Upload Integration

Use `onChange` as the handoff point to an uploader. Create a managed entry as soon as an accepted file is received, update its status as the upload progresses, and provide callbacks that use the entry ID for server-side removal or download.

```tsx
<FileUpload
  managedFiles={entries}
  onChange={files => startUploads(Array.isArray(files) ? files : files ? [files] : [])}
  onRemoveManagedFile={id => removeAttachment(id)}
  onDownloadManagedFile={id => downloadAttachment(id)}
  multiple
/>
```

The examples illustrate the component contract; the upload, removal, and download functions remain application responsibilities.

### Native Shell Integration

Provide `pickFiles` when the host can open an operating-system picker that returns metadata-bearing handles instead of browser `File` objects. Define `T` as the host handle type, ensuring each returned object has `name`, `size`, and `type`. The component can validate and display those handles, but it does not read their bytes.

## Invariants and Edge Cases

- `onChange` is never called for a rejected batch.
- In single mode, additional incoming files are silently reduced to the first candidate before validation.
- A cancelled host picker does not clear an existing validation message.
- A picker rejection does not escape as an unhandled promise rejection.
- The browser input remains in the DOM when `pickFiles` is configured, supporting stable client hydration; it is simply not activated by the dropzone.
- Window listeners are not installed when window drops are disabled or the component is disabled.
- The caller's `error` takes precedence over an internal validation error.
- Managed display state takes precedence over `value` for file-list rendering and file-count calculation.
- Download is available only for managed entries whose status is `uploaded`.
- File sizes use binary units and are rounded to one decimal place when needed.

## Source Reference

The implementation is available at [`openframe-frontend-core/src/components/ui/file-upload.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/file-upload.tsx).