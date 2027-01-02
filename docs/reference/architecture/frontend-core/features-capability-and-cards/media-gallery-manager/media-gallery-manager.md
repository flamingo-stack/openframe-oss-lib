# Media Gallery Manager

The Media Gallery Manager is a reusable client-side React feature for collecting, uploading, displaying, editing, reordering, and removing image and video media. It centralizes intake behavior in `useMediaIntake` and uses that behavior to power both the upload surface and the gallery editor.

The module is implemented in [`media-gallery-manager.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/media-gallery-manager.tsx).

## Purpose and Scope

Media Gallery Manager provides a consistent gallery workflow for screens that attach media to content such as events, releases, People Hub entries, design documents, or categories. Its responsibilities are limited to client-side gallery interaction and upload orchestration:

- Accept multiple files from a file picker or desktop drag and drop.
- Restrict files to images, videos, or both.
- Detect duplicates within a selected batch and against existing gallery items.
- Upload accepted files sequentially through a caller-provided callback.
- Report upload progress, skipped files, and failed uploads.
- Append newly uploaded items to the gallery.
- Render image and video previews.
- Reorder or remove gallery items.
- Optionally edit an item's media type and title.

The caller owns persistence, authorization, URL generation, and the final gallery state. The module reports state changes through `onChange` and delegates storage through `onUpload`.

## Architecture Overview

The module has three layers: the intake hook, the upload area, and the gallery editor. The gallery editor composes the first two layers and adds item-level operations.

```mermaid
flowchart TD
    Consumer["Parent Content Editor"] -->|"media and callbacks"| Manager["MediaGalleryManager"]
    Manager --> Intake["useMediaIntake"]
    Manager --> UploadArea["MediaUploadArea"]
    Manager --> Tiles["Gallery Tiles"]
    Intake -->|"file picker or drop"| Validation["Type and Duplicate Checks"]
    Validation -->|"accepted files"| Upload["Sequential onUpload Calls"]
    Upload -->|"stored URL"| Append["Create MediaItem"]
    Append -->|"onChange"| Consumer
    Tiles -->|"edit, remove, reorder"| Consumer
    Tiles --> Preview["Image or Video Preview"]
```

## Core Types

### MediaItem

`MediaItem` is the persisted or pending gallery record rendered by the manager.

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `id` | `string \| number` | No | Stable identifier for an existing item. New uploads may omit it. |
| `media_type` | `image \| video \| screenshot \| demo` | Yes | Semantic type used by the editor and display logic. |
| `media_url` | `string` | Yes | URL or reference used to render the media. |
| `title` | `string` | No | Optional display title and duplicate-name signal. |
| `description` | `string` | No | Optional metadata preserved by updates. |
| `display_order` | `number` | No | Ordering value assigned when a new item is appended or items are reordered. |

The `media_type` values `screenshot` and `demo` are treated as visual variants of images and videos respectively when rendering. A newly uploaded image is created as `screenshot`; a newly uploaded video is created as `demo`.

### MediaGalleryManagerProps

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `media` | `MediaItem[]` | Required | Current gallery state supplied by the parent. |
| `onChange` | `(media: MediaItem[]) => void` | Required | Receives the gallery after upload, removal, reorder, or metadata edit. |
| `onUpload` | `(file: File, mediaType: PublishableMediaType) => Promise<string>` | Required | Stores one file and returns a non-empty URL or reference. |
| `editableDetails` | `boolean` | `false` | Shows media type selection and an editable title field when enabled. |
| `columns` | `2 \| 3` | `3` | Controls the wide-screen tile count. |
| `className` | `string` | `''` | Additional class names for the gallery wrapper. |

### MediaIntakeExisting

`MediaIntakeExisting` describes the fields used when checking whether a picked file already belongs to a gallery or library:

- `media_url`: an existing stored URL or file reference.
- `title`: the name under which the file was uploaded.

A file is considered already present when its normalized name matches either field. Empty or non-name values do not create a duplicate match.

### MediaIntakeOptions

`MediaIntakeOptions` configures the reusable `useMediaIntake` hook:

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `existing` | `ReadonlyArray<MediaIntakeExisting>` | Required | Existing items used for duplicate detection. |
| `onUpload` | `(file: File, mediaType: PublishableMediaType) => Promise<string>` | Required | Upload callback for one file. |
| `onUploaded` | `(stored) => void` | No value | Called after a file is stored successfully. |
| `kinds` | `image \| video \| both` | `both` | Accepted media categories. |

The `stored` argument passed to `onUploaded` contains the original `File`, its detected publishable media type, and the returned URL.

## Intake Processing

`useMediaIntake` is the single intake implementation used by Media Gallery Manager. It accepts an arbitrary number of files, prepares the batch, and uploads accepted files one at a time.

```mermaid
flowchart TD
    Start["Files Selected or Dropped"] --> Detect["Detect File Media Type"]
    Detect -->|"Unsupported"| Unsupported["Add Name to Unsupported List"]
    Detect -->|"Supported"| Hash["Calculate Content Key"]
    Hash --> Existing{{"Duplicate in Batch or Existing Items?"}}
    Existing -->|"Yes"| Duplicate["Add Name to Duplicate List"]
    Existing -->|"No"| Queue["Add File to Accepted Queue"]
    Queue --> UploadOne["Upload Next File"]
    UploadOne --> Result{{"Non-empty URL Returned?"}}
    Result -->|"Yes"| Stored["Call onUploaded"]
    Result -->|"No or Error"| Failed["Add Name to Failed List"]
    Stored --> More{{"More Accepted Files?"}}
    Failed --> More
    More -->|"Yes"| UploadOne
    More -->|"No"| Notice["Publish Summary Notice"]
    Unsupported --> Notice
    Duplicate --> Notice
```

### File Acceptance

The hook uses the shared media-type utilities to determine whether each file is an image or video. The `kinds` option controls both the input element's accepted MIME pattern and runtime validation:

| `kinds` | Accepted input | User-facing description |
| --- | --- | --- |
| `image` | Image files | Pictures |
| `video` | Video files | Videos |
| `both` | Image and video files | Pictures and videos |

Runtime validation is still performed after file selection or drop, so files supplied by a browser or integration that do not match the input hint are rejected.

### Duplicate Detection

Duplicate detection has two levels:

1. **Within the current batch:** each file is assigned a content key, normally based on SHA-256 content. If content hashing fails, the hook falls back to a combination of file name and size.
2. **Against existing items:** the file name is normalized with the shared media-name utility and compared with the normalized `title` and `media_url` name of every existing item.

A duplicate is skipped before `onUpload` is called. The same file name may therefore be rejected even when the URL itself contains a path or query string, provided the normalized stored name matches.

### Sequential Uploads

Accepted files are uploaded in input order. The hook exposes the names of files still waiting in `pending`, and `busy` is true while that list is non-empty. Sequential processing avoids issuing an uncontrolled burst of storage requests and makes the progress indicator deterministic.

An empty result from `onUpload` is treated as a failed upload. Exceptions are caught, logged, and reported in the final notice; they do not prevent later accepted files from being attempted.

### Notices and Input Reset

After processing, the hook may publish one status message containing any of the following groups:

- Files already present and skipped.
- Files rejected because they are not of the requested kind.
- Files that could not be uploaded.

The hidden file input is cleared after the batch completes so the user can select the same file again in a later batch if the gallery state has changed.

## Gallery Editor Behavior

### Upload Area

`MediaUploadArea` renders the dashed upload surface and can either own its drop handlers or be placed inside a larger drop target. Within Media Gallery Manager, the gallery wrapper owns the handlers, which means a file can be dropped anywhere across the gallery surface.

The upload area displays:

- An upload icon while idle.
- A spinning loader while one or more files are being stored.
- The number of pending files during an upload batch.
- A `Select Files` button that opens the hidden multiple-file input.
- A status notice for skipped or failed files.

The picker and upload button are disabled while the intake is busy. An additional `disabled` property can disable the picker when the host screen must prevent new uploads.

### Preview Tiles

Each `MediaItem` is rendered as a card with a video-ratio preview area. The media kind controls the preview implementation:

- Images use the shared Next Image shim with a cover fit and the `IMAGE_SLOT.card` size hint.
- Items recognized as videos, including `media_type: 'demo'`, use the shared `Video` component with file playback and cover fitting.

The tile key uses the item identifier when available. New items without an identifier use the media URL and current index as a fallback.

### Removing Items

Each tile exposes a remove button on hover. Removing an item filters it from the `media` prop array and sends the resulting array to `onChange`. Removal is a parent-controlled state change; the component does not delete the remote file itself.

### Reordering Items

Tiles are native draggable elements. The interaction distinguishes between two drag sources:

- A desktop file drag is treated as an upload and is allowed to bubble to the gallery intake.
- A tile drag is treated as a reorder operation.

When a tile is dropped on another tile, the item is moved to the target index. Every resulting item receives a zero-based `display_order` matching its new position before `onChange` is called.

### Editing Details

When `editableDetails` is false, a tile shows its media kind and optional title as read-only text. When it is true, the tile additionally provides:

- A select field for `image`, `video`, `screenshot`, or `demo`.
- An optional title input.

Both controls update only the targeted item while preserving the remaining item properties. Pressing Enter in the title field is prevented from submitting an enclosing form.

## Upload-to-Gallery Flow

The gallery uses a batch reference in addition to the current `media` prop. This is important because a parent may not render the result of one upload before the next file in the same sequential batch finishes.

```mermaid
sequenceDiagram
    participant User as User
    participant Manager as Media Gallery Manager
    participant Intake as Media Intake
    participant Storage as Host Storage Callback
    participant Parent as Parent Editor

    User->>Manager: Select or drop multiple files
    Manager->>Intake: Start intake batch
    loop Each accepted file in order
        Intake->>Storage: onUpload(file, mediaType)
        Storage-->>Intake: Stored URL
        Intake->>Manager: onUploaded(file, mediaType, url)
        Manager->>Parent: onChange(updated gallery)
    end
    Intake-->>Manager: Clear pending state and publish notice
```

For every successful upload, the manager creates a new item with the following values:

- `media_type`: `screenshot` for an image, or `demo` for a video.
- `media_url`: the non-empty value returned by `onUpload`.
- `title`: the original file name.
- `display_order`: the length of the gallery before the append.

The batch reference starts from the latest observed gallery and then accumulates successful uploads. This prevents later files from replacing earlier files when parent rendering is asynchronous.

## State and Event Contract

| State or event | Owner | Meaning |
| --- | --- | --- |
| `media` | Parent | Current committed gallery records. |
| `pending` | Intake hook | File names accepted and not yet finished. |
| `busy` | Intake hook | Equivalent to `pending.length > 0`. |
| `dropActive` | Intake hook | A file drag is currently over the active drop target. |
| `notice` | Intake hook | Human-readable summary of skipped or failed files. |
| `onUpload` | Parent or storage adapter | Persists one file and returns its reference. |
| `onUploaded` | Manager | Converts a successful storage result into a `MediaItem`. |
| `onChange` | Parent | Receives every gallery mutation. |

The component does not maintain a separate authoritative copy of the gallery. The `mediaRef` and batch reference exist only to make asynchronous upload callbacks safe between parent renders.

## Integration Guidance

A host screen should provide a stable `media` array and implement `onChange` as the gallery mutation boundary. Its `onUpload` callback should:

1. Validate or authorize the upload according to the host feature.
2. Store the file using the application's media service.
3. Return a usable URL or media reference.
4. Throw or return an empty string when storage fails.

The callback should not mutate the supplied `File`, and it should not update the gallery independently of `onChange`, because the manager already appends successful uploads.

A minimal integration shape is:

```tsx
<MediaGalleryManager
  media={media}
  onChange={setMedia}
  onUpload={async (file, mediaType) => {
    return storeMediaFile(file, mediaType);
  }}
  editableDetails
  columns={3}
/>
```

The example assumes that `media`, `setMedia`, and `storeMediaFile` are supplied by the host screen. The manager does not prescribe a persistence API or backend endpoint.

## Accessibility and Interaction Details

- The hidden file input has an accessible label of `Select media files`.
- The remove button includes the item title in its accessible label when a title exists.
- The upload notice uses a status role so skipped and failed files can be announced.
- Pending cards expose `aria-busy` while their uploads are in progress.
- The upload button is disabled during active processing to avoid overlapping batches.
- Image previews receive an alternative text value based on the item title, falling back to `Media`.

The current reorder affordance is a native draggable card with a visible grip on hover. Applications requiring keyboard reordering should provide an additional host-level interaction because the module's reorder implementation is pointer and drag based.

## Failure Modes and Edge Cases

| Condition | Behavior |
| --- | --- |
| Empty file selection | No upload work is started. |
| Unsupported file | File is skipped and named in the notice. |
| Same content twice in one batch | Only the first occurrence is uploaded. |
| Name matches an existing title or URL | File is skipped as already present. |
| Content hashing fails | Name and size are used as a fallback key for batch comparison. |
| `onUpload` throws | The file is marked failed and later files continue. |
| `onUpload` returns an empty value | The file is marked failed. |
| Parent render lags behind an upload | The batch reference preserves prior successful uploads. |
| File dropped on a tile | It remains an upload rather than a reorder. |
| Tile dropped on itself | No change is emitted. |
| Gallery is empty and idle | An empty-state message invites the first upload. |
| Gallery is empty while uploading | Pending upload cards are rendered instead of the empty state. |

## Dependencies and Extension Points

Media Gallery Manager assembles existing frontend-core primitives rather than implementing storage or playback itself:

- Shared media-type utilities determine accepted kinds, normalized names, content keys, and video classification.
- Shared button, card, input, and select components provide the editor controls.
- The image shim and image-size constants provide optimized image rendering hints.
- The shared video component handles file playback for video and demo items.
- Lucide icons provide upload, media-kind, loading, reorder, add, and remove affordances.

The primary extension points are `onUpload`, `onChange`, `editableDetails`, `columns`, and the intake `kinds` option when `useMediaIntake` is used independently by another screen.

## Operational Considerations

The module intentionally performs uploads sequentially and keeps only file names in visible progress state. Large-file memory, upload cancellation, retry policy, remote deletion, URL expiration, and server-side metadata validation remain responsibilities of the host storage and content systems.

Because duplicate detection uses names for existing records but content keys for files within a batch, callers should still enforce server-side uniqueness where duplicate media would be harmful. The client-side checks improve user feedback and reduce avoidable uploads; they are not a security boundary.
