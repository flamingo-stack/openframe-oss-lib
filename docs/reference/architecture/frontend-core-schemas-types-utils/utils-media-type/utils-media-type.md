# Utils Media Type

The Utils Media Type module is the shared media-classification utility for the OpenFrame frontend library. It defines the canonical `image` and `video` discriminator values, provides type guards for media records, classifies uploaded files, partitions media collections, normalizes media names for comparison, and computes content-based identity keys.

The module is intentionally a leaf with zero imports. This makes it safe for media models, uploaders, content-management flows, and UI components to depend on one consistent interpretation of media types without duplicating string comparisons.

## Purpose And Scope

The Utils Media Type module addresses two related classification problems:

1. **Published media records** use the `media_type` field to distinguish images from videos.
2. **Picked files** may expose an incomplete or unreliable MIME type, so upload classification falls back to the file extension.

It also supplies two forms of file identity:

- A normalized name key for matching files whose names differ only by extensions, timestamps, punctuation, or casing.
- A SHA-256 content key for identifying identical file bytes regardless of filename.

The module does not upload files, decode media, validate file contents, persist records, or determine whether a media URL is reachable.

## Architecture Overview

The module has no runtime dependencies. Consumers provide media records or file-like values, and the module returns canonical classifications or derived keys.

```mermaid
flowchart LR
    Consumer["Frontend Consumer"] --> MediaGuards["Media Type Guards"]
    Consumer --> FileClassifier["File Media Classifier"]
    Consumer --> Identity["Media Identity Helpers"]
    MediaGuards --> Constants["MEDIA_TYPE Constants"]
    FileClassifier --> Constants
    FileClassifier --> Extensions["Image and Video Extension Lists"]
    Identity --> Browser["Browser File APIs"]
```

## Public API

### `MEDIA_TYPE`

`MEDIA_TYPE` is an immutable constant object containing the canonical published media values:

| Key | Value | Meaning |
| --- | --- | --- |
| `IMAGE` | `image` | A publishable image media record or file classification |
| `VIDEO` | `video` | A publishable video media record or file classification |

The object is declared with `as const`, so TypeScript preserves the literal value types rather than widening them to `string`.

### `PublishableMediaType`

`PublishableMediaType` is the union of the values in `MEDIA_TYPE`:

```typescript
type PublishableMediaType = 'image' | 'video'
```

It is used by classification functions to distinguish supported publishable media from unknown or unsupported values.

### `MediaTyped`

`MediaTyped` is the structural input shape used by the media-record predicates. It contains an optional nullable `media_type` field:

```typescript
interface MediaTyped {
  media_type?: string | null;
}
```

The interface is intentionally minimal. Any object with a compatible `media_type` property can be passed to the predicates and partitioning helper.

### `isVideoMedia`

```typescript
function isVideoMedia(media: MediaTyped | null | undefined): boolean
```

Returns `true` only when `media.media_type` equals `MEDIA_TYPE.VIDEO`. Nullish records and all other values return `false` through optional chaining and strict equality.

### `isImageMedia`

```typescript
function isImageMedia(media: MediaTyped | null | undefined): boolean
```

Returns `true` only when `media.media_type` equals `MEDIA_TYPE.IMAGE`. It safely accepts nullish records and rejects unknown media values.

### `isPublishableMediaType`

```typescript
function isPublishableMediaType(
  mediaType: string | null | undefined,
): mediaType is PublishableMediaType
```

Checks whether an arbitrary media type is one of the two supported publishable values. Its type-predicate return narrows a validated value to `PublishableMediaType` in TypeScript control flow.

This function validates the discriminator value only. It does not inspect a complete media record or verify that the referenced asset is actually an image or video.

### `partitionMediaByType`

```typescript
function partitionMediaByType<T extends MediaTyped>(
  media: readonly T[],
): { videos: T[]; images: T[] }
```

Splits a read-only media collection into `videos` and `images`. Each output is created with `Array.prototype.filter`, so the relative order of items in each group is preserved and the input array is not mutated.

Items with null, missing, or unsupported `media_type` values are excluded from both output arrays. Because the function applies two independent filters, a valid item appears in exactly one output group.

## File Classification

### Accepted MIME Types

`fileMediaType` first checks the lower-cased MIME type supplied by the browser:

- Any value beginning with `image/` maps to `MEDIA_TYPE.IMAGE`.
- Any value beginning with `video/` maps to `MEDIA_TYPE.VIDEO`.

The prefix check supports image and video subtypes without maintaining a MIME-type allowlist.

### Extension Fallback

When the MIME type is empty, missing, or not recognized, classification falls back to the lower-cased extension from `file.name`.

| Category | Extensions |
| --- | --- |
| Images | `jpg`, `jpeg`, `png`, `webp`, `gif`, `avif`, `svg`, `heic`, `heif`, `bmp`, `tiff` |
| Videos | `mp4`, `mov`, `webm`, `m4v` |

This fallback is important for files such as HEIC photographs, which can arrive from mobile browsers with an empty `type` because the browser does not have a decoder for the format.

### `IMAGE_FILE_ACCEPT`

```typescript
const IMAGE_FILE_ACCEPT = 'image/*,.heic,.heif'
```

This value is intended for file inputs that accept pictures. The explicit HEIC and HEIF suffixes supplement `image/*`, which may not expose those formats consistently in browser file pickers.

### `MEDIA_FILE_ACCEPT`

```typescript
const MEDIA_FILE_ACCEPT = 'image/*,.heic,.heif,video/*'
```

This value is intended for file inputs that accept both pictures and videos. It combines the image accept value with `video/*`.

### `fileMediaType`

```typescript
function fileMediaType(file: { type?: string; name: string }): PublishableMediaType | null
```

Determines whether a picked file is an image or video. The decision flow is:

```mermaid
flowchart TD
    Start["Picked File"] --> Mime["Read Lower-Cased MIME Type"]
    Mime --> ImageMime{{"Starts With image/?"}}
    ImageMime -->|"Yes"| Image["Return image"]
    ImageMime -->|"No"| VideoMime{{"Starts With video/?"}}
    VideoMime -->|"Yes"| Video["Return video"]
    VideoMime -->|"No"| Extension["Read Lower-Cased Filename Extension"]
    Extension --> ImageExtension{{"Known Image Extension?"}}
    ImageExtension -->|"Yes"| Image
    ImageExtension -->|"No"| VideoExtension{{"Known Video Extension?"}}
    VideoExtension -->|"Yes"| Video
    VideoExtension -->|"No"| Unknown["Return null"]
```

MIME type takes precedence over the filename extension. If neither source identifies a supported category, the function returns `null`.

## Media Identity Helpers

### `mediaNameKey`

```typescript
function mediaNameKey(name: string): string
```

Converts a media filename or URL-like name into a comparison key. It:

1. Removes the query string after `?`.
2. Keeps only the final path segment after `/`.
3. Decodes percent-encoded characters.
4. Removes the final extension.
5. Removes a trailing hyphen followed by at least ten digits, which represents an upload timestamp or similar generated suffix.
6. Converts the result to lower case.
7. Removes every character other than ASCII letters and digits.

For example, names that differ by path, query parameters, extension, timestamp suffix, punctuation, or casing can produce the same comparison key. This is a naming heuristic, not a cryptographic identity mechanism.

### `fileContentKey`

```typescript
function fileContentKey(file: Blob): Promise<string>
```

Reads the file bytes and returns a lower-case hexadecimal SHA-256 digest. Identical bytes produce the same key regardless of filename.

The implementation has two byte-reading paths:

- It uses `Blob.arrayBuffer()` when available.
- It falls back to `FileReader.readAsArrayBuffer()` for older WebKit environments and test DOM implementations.

After reading the bytes, it calls `crypto.subtle.digest('SHA-256', bytes)`, converts the resulting byte array to two-digit hexadecimal values, and concatenates them into the final key. Read failures reject the returned promise, while digest failures are propagated by the Web Crypto API.

```mermaid
sequenceDiagram
    participant Caller as "Uploader or Consumer"
    participant Utility as "Utils Media Type"
    participant BlobApi as "Blob or FileReader"
    participant Crypto as "Web Crypto"
    Caller->>Utility: "Request fileContentKey(file)"
    Utility->>BlobApi: "Read file bytes"
    BlobApi-->>Utility: "ArrayBuffer"
    Utility->>Crypto: "Digest SHA-256"
    Crypto-->>Utility: "Digest bytes"
    Utility-->>Caller: "Lower-case hexadecimal key"
```

## End-To-End Processing Flows

### Published Media Flow

Published media records should use `isImageMedia`, `isVideoMedia`, or `isPublishableMediaType` rather than scattering literal comparisons throughout consumers.

```mermaid
flowchart TD
    Record["Media Record"] --> TypeField["media_type Field"]
    TypeField --> Publishable{{"Publishable Value?"}}
    Publishable -->|"image"| ImageBranch["Image Handling"]
    Publishable -->|"video"| VideoBranch["Video Handling"]
    Publishable -->|"Other or Missing"| Ignore["Not Classified"]
```

### Upload Flow

A typical uploader can use the accept constants to configure the file input, classify the picked file, and optionally derive identity keys before sending it to an upload service. The utility itself stops at classification and key generation.

```mermaid
flowchart LR
    Input["File Input"] --> Pick["Picked File"]
    Pick --> Classify["fileMediaType"]
    Classify --> Supported{{"Image or Video?"}}
    Supported -->|"No"| Reject["Reject or Explain Unsupported File"]
    Supported -->|"Yes"| NameKey["Optional mediaNameKey"]
    NameKey --> ContentKey["Optional fileContentKey"]
    ContentKey --> Upload["Application Upload Logic"]
```

## Design Invariants

- `MEDIA_TYPE.IMAGE` and `MEDIA_TYPE.VIDEO` are the only values considered publishable.
- Media-record predicates use strict equality and do not coerce values.
- Nullish media records are safe inputs to the predicates.
- File MIME types are preferred when they identify a supported category.
- File extension fallback handles missing or unusable MIME types.
- Extension matching is case-insensitive.
- `partitionMediaByType` preserves order within each result and does not mutate its input.
- Unknown media record values are omitted from both partition outputs.
- `mediaNameKey` is a heuristic comparison key and must not be treated as proof of identical content.
- `fileContentKey` is content-based and independent of the file name.
- The module has no imports, so it introduces no dependency cycle or runtime setup requirement.

## Consumer Guidance

Use the canonical constants and predicates when implementing media behavior:

- Use `isImageMedia` and `isVideoMedia` for records with a `media_type` field.
- Use `isPublishableMediaType` when validating or narrowing a standalone discriminator.
- Use `fileMediaType` for browser-selected files, especially when mobile formats may omit MIME metadata.
- Use `partitionMediaByType` when a collection must be rendered or processed in separate image and video groups.
- Use `mediaNameKey` for best-effort duplicate or matching behavior based on names.
- Use `fileContentKey` when duplicate detection must be based on the actual bytes.

Do not infer file type from the filename alone when a recognized MIME type is available, and do not use a name key as a substitute for content hashing when correctness depends on byte identity.

## Error And Edge-Case Behavior

| Input condition | Result |
| --- | --- |
| Media record is `null` or `undefined` | Image and video predicates return `false` |
| `media_type` is missing or `null` | Predicates return `false`; partitioning excludes the item |
| Media type is not `image` or `video` | Publishable check returns `false` |
| File MIME type starts with `image/` | `fileMediaType` returns `image` |
| File MIME type starts with `video/` | `fileMediaType` returns `video` |
| MIME type is empty but extension is supported | Extension determines the result |
| MIME type and extension are both unsupported | `fileMediaType` returns `null` |
| Blob byte reading fails | `fileContentKey` rejects |
| Browser lacks `Blob.arrayBuffer()` | `fileContentKey` uses `FileReader` fallback |
| File name has no extension | Extension fallback cannot classify it unless MIME type succeeds |

## Module Boundaries

The Utils Media Type module is a low-level classification and identity layer. Responsibilities that belong outside this module include:

- Upload transport, retries, and progress reporting.
- Server-side MIME verification and content scanning.
- Image or video transcoding and thumbnail generation.
- Persistence of media records.
- Authorization and publication workflows.
- UI presentation of images and videos.

Keeping those concerns outside the module preserves its role as a deterministic, reusable source of media-type semantics.
