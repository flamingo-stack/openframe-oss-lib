# Utils Media Type

The Utils Media Type module is the frontend library's single source of truth for classifying publishable media. It defines the `image` and `video` discriminator values, provides type guards for media rows, classifies selected files, creates stable comparison keys, and computes content hashes for duplicate detection.

The module is intentionally a leaf with no imports. This keeps media classification consistent across uploaders, media rows, marketing content, program media, and vendor media without duplicating string comparisons.

Source: [Media Type source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/media-type.ts)

## Purpose And Scope

Utils Media Type addresses two related but distinct concerns:

- **Published media rows:** Classify records through their optional `media_type` discriminator.
- **Picked files:** Infer a publishable type from a browser-provided MIME type, then fall back to the filename extension when the MIME type is absent or unhelpful.

It also supplies two file identity strategies:

- `mediaNameKey` creates a normalized name-based comparison key.
- `fileContentKey` creates a SHA-256 key from file bytes, independent of the filename.

The module recognizes only two publishable media types. Unknown or unsupported values are rejected by the type predicate and return `null` from file classification.

## Architecture Overview

The module has no runtime dependencies. Its exported constants and functions form a small utility boundary used by higher-level upload and media presentation code.

```mermaid
flowchart TD
    MediaRows["Media Rows"] --> RowGuards["Media Row Type Guards"]
    FilePicker["Browser File Picker"] --> FileClassifier["File Media Classifier"]
    NameInput["File Or Media Name"] --> NameKey["Normalized Name Key"]
    FileBytes["File Bytes"] --> ContentKey["SHA-256 Content Key"]
    Constants["Media Constants"] --> RowGuards
    Constants --> FileClassifier
    RowGuards --> PublishableTypes["Publishable Media Type"]
    FileClassifier --> PublishableTypes
```

## Public API

### `MEDIA_TYPE`

`MEDIA_TYPE` is a readonly object with the canonical discriminator values:

| Member | Value | Meaning |
| --- | --- | --- |
| `MEDIA_TYPE.IMAGE` | `image` | A publishable image |
| `MEDIA_TYPE.VIDEO` | `video` | A publishable video |

The object is declared with `as const`, so consumers receive literal types rather than a general string type.

### `PublishableMediaType`

`PublishableMediaType` is the union derived from `MEDIA_TYPE`:

```typescript
type PublishableMediaType = 'image' | 'video';
```

The derived form ensures that the type and runtime constants cannot drift apart.

### `MediaTyped`

`MediaTyped` describes the minimum shape needed by the row predicates and partition helper:

```typescript
interface MediaTyped {
  media_type?: string | null;
}
```

The discriminator is optional and nullable because media rows may be incomplete, may come from older data, or may not have been classified yet. The interface is local to the module; callers generally provide any object with a compatible `media_type` field.

## Media Row Classification

### `isVideoMedia`

`isVideoMedia(media)` returns `true` only when `media.media_type` is exactly `video`. It safely accepts `null` and `undefined`, returning `false` for both.

### `isImageMedia`

`isImageMedia(media)` returns `true` only when `media.media_type` is exactly `image`. It also treats `null`, `undefined`, missing fields, and all other strings as non-images.

### `isPublishableMediaType`

`isPublishableMediaType(mediaType)` checks whether a nullable string is one of the two supported discriminator values. Because it is a TypeScript type predicate, a successful check narrows the input to `PublishableMediaType`.

```typescript
const mediaType: string | null = getMediaType();

if (isPublishableMediaType(mediaType)) {
  // mediaType is narrowed to 'image' | 'video'.
}
```

### `partitionMediaByType`

`partitionMediaByType(media)` returns an object containing `videos` and `images` arrays. Each array is built with `filter`, so the relative order of matching records is preserved.

The function does not mutate the input array and does not include unknown, missing, or nullable media types in either output:

```typescript
const { videos, images } = partitionMediaByType(mediaRows);
```

The two output arrays are independent filtered arrays. A record with a valid discriminator appears in exactly one output.

## File Type Detection

### Accepted File Inputs

`fileMediaType(file)` accepts an object with a required `name` and an optional browser-style `type` MIME string. It returns `PublishableMediaType` for recognized files and `null` for unsupported files.

The classifier uses MIME type first:

1. A MIME type beginning with `image/` produces `MEDIA_TYPE.IMAGE`.
2. A MIME type beginning with `video/` produces `MEDIA_TYPE.VIDEO`.
3. If neither prefix matches, the lowercased filename extension is checked.
4. If no extension is recognized, the function returns `null`.

This order allows a browser's MIME declaration to take precedence while still supporting files such as HEIC images whose browser `type` may be empty.

### Supported Image Extensions

The extension fallback recognizes:

- `jpg`
- `jpeg`
- `png`
- `webp`
- `gif`
- `avif`
- `svg`
- `heic`
- `heif`
- `bmp`
- `tiff`

### Supported Video Extensions

The extension fallback recognizes:

- `mp4`
- `mov`
- `webm`
- `m4v`

Extensions are matched case-insensitively because the filename is lowercased before the final path segment is inspected. The classifier does not inspect file contents, decode media, or validate that the bytes actually match the declared type.

### File Input Accept Hints

The module exports two strings for use in file input configuration:

- `IMAGE_FILE_ACCEPT` is `image/*,.heic,.heif`.
- `MEDIA_FILE_ACCEPT` is the image accept string followed by `,video/*`.

The explicit HEIC and HEIF entries supplement `image/*`, which may not expose those formats consistently in browser file pickers.

```mermaid
flowchart TD
    File["Picked File"] --> Mime["Read MIME Type"]
    Mime --> ImageMime{{"Starts With image/?"}}
    ImageMime -->|"Yes"| Image["Return image"]
    ImageMime -->|"No"| VideoMime{{"Starts With video/?"}}
    VideoMime -->|"Yes"| Video["Return video"]
    VideoMime -->|"No"| Extension["Read Lowercase Extension"]
    Extension --> ImageExtension{{"Known Image Extension?"}}
    ImageExtension -->|"Yes"| Image
    ImageExtension -->|"No"| VideoExtension{{"Known Video Extension?"}}
    VideoExtension -->|"Yes"| Video
    VideoExtension -->|"No"| Unknown["Return null"]
```

## Media Identity Helpers

### `mediaNameKey`

`mediaNameKey(name)` converts a media name or URL-like string into a normalized comparison key. It performs these transformations in order:

1. Removes the query string after `?`.
2. Keeps only the final path segment after `/`.
3. Decodes percent-encoded characters with `decodeURIComponent`.
4. Removes the final extension.
5. Removes a trailing hyphen followed by at least ten digits, which represents an upload timestamp or similar generated suffix.
6. Converts the result to lowercase.
7. Removes every character other than ASCII letters and digits.

For example, a name such as `https://cdn.example.test/Product-1700000000.JPG?download=1` is reduced to a stable key based on `product`.

This helper is useful for a lightweight name-based comparison, but it is not a cryptographic identity. Different files can have the same normalized name.

### `fileContentKey`

`fileContentKey(file)` asynchronously computes the SHA-256 digest of a `Blob`'s bytes and returns the digest as a lowercase hexadecimal string.

The byte-reading strategy is browser-compatible:

- When `Blob.arrayBuffer()` exists, it is used directly.
- Otherwise, a `FileReader` reads the blob as an `ArrayBuffer`.
- Read failures reject with the reader's error, or with a fallback error when no reader error is available.
- The digest is calculated with `crypto.subtle.digest('SHA-256', bytes)`.

Because the key is based on bytes rather than names, two picks of the same file produce the same content key even when their filenames differ.

```mermaid
sequenceDiagram
    participant Picker as File Picker
    participant Utility as Utils Media Type
    participant Crypto as Web Crypto
    Picker->>Utility: fileContentKey(file)
    Utility->>Utility: Read arrayBuffer or use FileReader
    Utility->>Crypto: digest SHA-256 bytes
    Crypto-->>Utility: ArrayBuffer digest
    Utility-->>Picker: Lowercase hexadecimal key
```

## Processing Flows

### Classifying Published Media

Published media rows should be classified through the shared predicates instead of comparing discriminator literals in consuming modules.

```mermaid
flowchart LR
    Row["Media Row"] --> TypeCheck{{"Publishable Type?"}}
    TypeCheck -->|"video"| VideoCollection["Video Collection"]
    TypeCheck -->|"image"| ImageCollection["Image Collection"]
    TypeCheck -->|"Other Or Missing"| Ignored["Not Included"]
```

### Identifying Duplicate Picks

Name and content keys serve different levels of confidence:

1. Generate a name key for fast, inexpensive comparisons.
2. Use a content key when byte-level identity is required.
3. Treat the content key as the stronger duplicate signal because it is independent of naming conventions.

Neither helper changes the file or uploads it. They only derive comparison values.

## Design Decisions And Edge Cases

### Exact Discriminator Matching

The predicates intentionally use exact equality. Values such as `IMAGE`, `video/mp4`, empty strings, and arbitrary custom values are not publishable media discriminators.

### MIME Type Precedence

A recognized MIME prefix wins even if the filename extension suggests something else. This follows the browser's declared type when it is available. Extension fallback exists for browser and device cases where the MIME type is missing or unreliable.

### Nullable And Missing Data

The row predicates are null-safe, and `fileMediaType` treats an absent MIME type as an empty string before checking extensions. Unknown data is rejected rather than guessed.

### Filename Parsing

`mediaNameKey` is designed for comparison, not display. It deliberately removes extensions, query parameters, path prefixes, timestamp-like suffixes, punctuation, and non-ASCII characters. Callers should retain the original name for user-facing labels.

### Runtime Requirements

`fileContentKey` requires Web Crypto support through `crypto.subtle`. Its fallback concerns only blob reading; it does not provide a fallback cryptographic implementation. Environments without Web Crypto cannot compute content keys through this helper.

## Usage Guidance

- Import `MEDIA_TYPE` rather than scattering `image` and `video` literals through upload or presentation code.
- Use `isVideoMedia` and `isImageMedia` for nullable media rows.
- Use `isPublishableMediaType` when narrowing an externally supplied discriminator.
- Use `partitionMediaByType` when both ordered image and video collections are needed.
- Use `fileMediaType` for uploader classification, especially when handling HEIC or HEIF files.
- Use `IMAGE_FILE_ACCEPT` or `MEDIA_FILE_ACCEPT` as file-input hints, while still treating `fileMediaType` as the authoritative client-side classification check.
- Use `mediaNameKey` for tolerant name comparisons and `fileContentKey` for byte-identity comparisons.
- Treat a `null` classification as unsupported or requiring explicit user handling.

## Limitations

Utils Media Type does not:

- Validate media contents or decode files.
- Convert between image and video formats.
- Enforce upload size limits.
- Upload files or persist media rows.
- Determine whether a media URL is reachable.
- Guarantee that two visually identical but differently encoded files share a content key.

Those responsibilities belong to the surrounding uploader, storage, validation, and media-processing layers.

## Summary

Utils Media Type centralizes media classification for the frontend library. Its constants establish the canonical `image` and `video` vocabulary, its predicates safely classify media rows, its file classifier handles MIME and extension variability, and its identity helpers support both normalized-name and cryptographic-content comparisons. Keeping these decisions in a dependency-free leaf prevents inconsistent media behavior across consumers.
