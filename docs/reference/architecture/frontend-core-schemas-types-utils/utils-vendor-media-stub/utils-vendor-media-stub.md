# Utils Vendor Media Stub

The Utils Vendor Media Stub module provides the frontend core's compatibility layer for vendor media. It models vendors that may expose media through lightweight fields or a detailed `vendor_media` collection, then supplies small, pure helpers for selecting, grouping, counting, adding, and removing media URLs.

The module is intentionally storage-agnostic. It does not fetch assets, mutate the supplied vendor object, or persist changes. Read helpers normalize known public-storage URLs through `fixSupabaseStorageUrl` before returning them.

[View the source file](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/vendor-media-stub.ts)

## Purpose And Scope

Utils Vendor Media Stub supports two API representations of a vendor:

- A lightweight representation with `logo` or `logo_url`.
- A detailed representation with a `vendor_media` array containing typed media records.

Its helpers provide a stable interface for UI code that should not need to know which representation supplied the data. The module covers logos, images, and videos only. It does not define upload behavior, validate remote URLs, deduplicate records, or select media based on dimensions or ordering beyond the first matching item returned by the array.

## Architecture Overview

The module sits between vendor-shaped API data and presentation code. Media classification is delegated to the media-type utility, while storage URL cleanup is delegated to the URL-fix utility.

```mermaid
flowchart LR
    VendorData["Vendor API data"] --> VendorModel["VendorWithMedia"]
    VendorModel --> Selection["Selection and grouping helpers"]
    Selection --> MediaType["Media-type predicates"]
    Selection --> UrlFix["Storage URL normalization"]
    MediaType --> UiConsumers["UI consumers"]
    UrlFix --> UiConsumers
    Selection --> UiConsumers
    UiConsumers --> MediaPresentation["Logo, image, and video presentation"]
```

### Module Boundaries

| Area | Responsibility | Behavior |
| --- | --- | --- |
| `VendorMedia` | Describes one vendor media record | Stores a `media_type` and `media_url`. |
| `VendorWithMedia` | Describes vendor data accepted by the helpers | Allows optional identity, slug, legacy logo, direct logo URL, and detailed media. |
| Media-type utility | Classifies image and video records | Supplies `isImageMedia` and `isVideoMedia` to the module. |
| URL-fix utility | Normalizes known storage paths | Collapses storage-path double slashes while preserving the URL protocol. |
| Utils Vendor Media Stub | Coordinates compatibility and selection | Applies precedence, filtering, normalization, and non-mutating array operations. |

## Data Model

### Vendor Media

`VendorMedia` is the normalized record used by the detailed representation:

| Field | Type | Description |
| --- | --- | --- |
| `media_type` | `'logo' \| 'image' \| 'video'` | The supported media category. |
| `media_url` | `string` | The source URL for the media asset. |

### Vendor With Media

`VendorWithMedia` is deliberately permissive so callers can pass responses from different API shapes:

| Field | Type | Description |
| --- | --- | --- |
| `id` | `number \| undefined` | Optional vendor identifier. |
| `title` | `string` | Vendor display title. |
| `slug` | `string \| undefined` | Optional vendor slug. |
| `logo` | `string \| null \| undefined` | Legacy logo field. |
| `logo_url` | `string \| undefined` | Direct logo URL supplied by the lightweight API. |
| `vendor_media` | `VendorMedia[] \| undefined` | Detailed typed media records. |

The helper functions treat a missing `vendor_media` value as an empty collection. They also preserve the distinction between a missing value and an explicit URL only at the input-model level; selection functions return either a URL or `null`.

## Dependency Relationships

The module has two direct utility dependencies:

```mermaid
flowchart TD
    VendorMediaStub["Utils Vendor Media Stub"] --> MediaType["Media Type Utility"]
    VendorMediaStub --> UrlFix["URL Fix Utility"]
    MediaType --> ImagePredicate["isImageMedia"]
    MediaType --> VideoPredicate["isVideoMedia"]
    UrlFix --> StorageCleanup["Storage path cleanup"]
```

- `isImageMedia` and `isVideoMedia` are used when selecting, grouping, and counting image or video records.
- `fixSupabaseStorageUrl` is applied to URLs returned by read helpers. The observed implementation recognizes the `/storage/v1/object/public/` path segment, including when it is served from a custom host, and leaves unrelated URLs unchanged.
- Exact `media_type` matching is used for logos and for the `getVendorMediaByType` helper. This means classification through predicates and classification through the explicit type field are separate behaviors.

## Public API

### `getVendorLogo`

```typescript
getVendorLogo(vendor: VendorWithMedia): string | null
```

Returns one logo URL using this precedence order:

1. `vendor.logo_url`, when truthy.
2. `vendor.logo`, when truthy.
3. The first `vendor_media` record whose `media_type` is `'logo'` and whose URL is truthy.
4. `null` when no source contains a usable logo URL.

The selected URL is passed through `fixSupabaseStorageUrl` before it is returned. A direct `logo_url` therefore takes precedence over both the legacy `logo` field and detailed media.

### `getVendorImage`

```typescript
getVendorImage(vendor: VendorWithMedia): string | null
```

Finds the first detailed media record accepted by `isImageMedia`, normalizes its URL, and returns it. It returns `null` when detailed media is absent or no image is classified.

### `getVendorVideo`

```typescript
getVendorVideo(vendor: VendorWithMedia): string | null
```

Finds the first detailed media record accepted by `isVideoMedia`, normalizes its URL, and returns it. It returns `null` when detailed media is absent or no video is classified.

### `getVendorMediaByType`

```typescript
getVendorMediaByType(
  vendor: VendorWithMedia,
  type: 'logo' | 'image' | 'video'
): string[]
```

Returns every URL whose `media_type` exactly equals the requested type. The result preserves source-array order and normalizes each URL. A vendor without detailed media produces an empty array.

This helper uses exact field matching rather than the image and video predicates. Callers should use the image or video-specific helpers when predicate-based classification is required.

### `getVendorMediaGrouped`

```typescript
getVendorMediaGrouped(vendor: VendorWithMedia): {
  logos: string[];
  images: string[];
  videos: string[];
}
```

Returns all detailed media grouped into `logos`, `images`, and `videos`. Logos use exact `media_type === 'logo'`; images and videos use the media-type predicates. Every returned URL is normalized, and each group preserves source order.

### `addVendorMedia`

```typescript
addVendorMedia(
  vendor: VendorWithMedia,
  type: 'logo' | 'image' | 'video',
  url: string
): VendorMedia[]
```

Returns a new array containing the existing detailed media followed by one new record. It does not modify `vendor.vendor_media`, and it does not normalize or validate the supplied URL. If the vendor has no detailed media, the result contains only the new record.

### `removeVendorMedia`

```typescript
removeVendorMedia(vendor: VendorWithMedia, url: string): VendorMedia[]
```

Returns a new array excluding every detailed media record whose raw `media_url` equals `url`. It removes all matching occurrences, preserves the order of other records, does not mutate the vendor, and does not normalize either side before comparing.

### `hasVendorMedia`

```typescript
hasVendorMedia(
  vendor: VendorWithMedia,
  type: 'logo' | 'image' | 'video'
): boolean
```

Checks whether at least one detailed media record has an exact matching `media_type`. Missing detailed media returns `false`.

### `getVendorMediaCount`

```typescript
getVendorMediaCount(vendor: VendorWithMedia): {
  logos: number;
  images: number;
  videos: number;
  total: number;
}
```

Counts detailed media records by category and reports the total number of records. Logo counts use exact type matching, while image and video counts use the media-type predicates. The total includes every record in `vendor_media`, including any record not classified into one of the three returned category counts.

## Read Flow

The following flow describes a typical logo, image, or video lookup:

```mermaid
flowchart TD
    Start["Receive vendor"] --> Source["Inspect supported fields"]
    Source --> Match{{"Matching media found?"}}
    Match -->|"No"| Empty["Return null or empty result"]
    Match -->|"Yes"| Normalize["Normalize selected URL"]
    Normalize --> Result["Return URL or grouped result"]
```

For logos, source inspection is ordered across the direct field, legacy field, and detailed collection. For images and videos, source inspection is limited to the detailed collection and delegated classification.

## Collection Update Flow

Collection helpers are pure transformations. They return arrays that can be assigned by an admin or form workflow without changing the original vendor object.

```mermaid
sequenceDiagram
    participant Caller
    participant Utils as "Utils Vendor Media Stub"
    participant Vendor as "VendorWithMedia"
    Caller->>Utils: Request add or remove
    Utils->>Vendor: Read vendor_media
    alt add media
        Utils-->>Caller: New array with appended record
    else remove media
        Utils-->>Caller: New array without matching URLs
    end
    Note over Vendor: Original vendor object remains unchanged
```

## Behavioral Details And Edge Cases

- **Missing collections:** Read, query, and count helpers safely treat an absent `vendor_media` array as empty.
- **First-match semantics:** `getVendorLogo`, `getVendorImage`, and `getVendorVideo` return only the first matching record.
- **Order preservation:** Filtering, grouping, and appending preserve the source order except for the intentional append performed by `addVendorMedia`.
- **Non-mutating operations:** `addVendorMedia` and `removeVendorMedia` construct new arrays. No helper assigns to the vendor object or its existing array.
- **URL normalization boundary:** Selection and aggregation helpers normalize output URLs. `addVendorMedia` stores the input URL as given, and `removeVendorMedia` compares the input against raw stored URLs.
- **Falsy direct logo values:** An empty `logo_url` falls through to `logo`, then to detailed media. An empty `logo` similarly falls through.
- **Unclassified records:** `getVendorMediaGrouped` and `getVendorMediaCount` retain such records only in the overall source-derived behavior; they are not added to the logo, image, or video categories unless the relevant matching logic recognizes them.
- **No deduplication:** Repeated URLs or repeated records remain repeated in returned arrays and counts.

## Integration Guidance

Use this module when a component needs vendor media without coupling itself to a particular API response shape:

1. Use `getVendorLogo` for a single display logo with lightweight-to-detailed fallback behavior.
2. Use `getVendorImage` or `getVendorVideo` when the UI needs the first classified asset.
3. Use `getVendorMediaGrouped` for galleries, media selectors, or category-specific rendering.
4. Use `getVendorMediaByType`, `hasVendorMedia`, and `getVendorMediaCount` for exact-field filtering and UI state.
5. Use `addVendorMedia` and `removeVendorMedia` to prepare immutable form or administration updates.

Because URL cleanup occurs only on read paths, callers preparing persistence payloads should decide separately whether the original or normalized URL is authoritative.

## Example Usage

```typescript
const vendor: VendorWithMedia = {
  title: 'Example Vendor',
  logo_url: 'https://assets.example.test/logo.svg',
  vendor_media: [
    { media_type: 'image', media_url: 'https://assets.example.test/product.png' },
    { media_type: 'video', media_url: 'https://assets.example.test/demo.mp4' },
  ],
};

const logo = getVendorLogo(vendor);
const image = getVendorImage(vendor);
const video = getVendorVideo(vendor);
const grouped = getVendorMediaGrouped(vendor);
const counts = getVendorMediaCount(vendor);
```

The example demonstrates the read-only nature of the helpers: each result is derived from the vendor value, while the original object remains unchanged.

## Maintenance Considerations

When changing this module, keep the following contracts stable:

- Preserve the direct-logo precedence order unless all consumers are updated together.
- Keep read helpers consistent about applying `fixSupabaseStorageUrl`.
- Be explicit when changing from exact `media_type` matching to predicate-based classification, or vice versa.
- Preserve immutable array behavior for add and remove operations.
- Add tests for missing collections, duplicate records, empty direct logo fields, storage-path slash cleanup, and mixed or unclassified media types.
