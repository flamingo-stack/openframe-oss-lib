# Utils Vendor Media

The Utils Vendor Media module provides small, pure TypeScript helpers for reading, grouping, counting, and editing vendor media metadata. It gives frontend code one consistent way to work with logos, images, and videos while supporting multiple vendor API shapes and normalizing Supabase Storage URLs for display.

The module is part of the `frontend-core` library and is designed for UI components that render vendor cards, profiles, galleries, administrative media controls, and similar surfaces. It does not fetch media, upload files, persist vendor changes, or render media itself.

## Module Scope

The Utils Vendor Media module covers five related concerns:

- Defining the `VendorMedia` and `VendorWithMedia` data contracts.
- Selecting a vendor logo from current and legacy API fields.
- Selecting one representative image or video from a media collection.
- Returning media collections, grouped values, presence flags, and counts.
- Producing updated media arrays for add and remove operations without mutating the vendor object.

URL normalization is delegated to the imported URL-fix utility, while image and video classification is delegated to the media-type utility. The module therefore remains focused on vendor-specific selection rules rather than duplicating general media or storage logic.

## Architecture Overview

```mermaid
flowchart LR
    VendorApi["Vendor API Data"] --> VendorShape["VendorWithMedia"]
    VendorShape --> LogoSelector["Logo Selectors"]
    VendorShape --> MediaSelectors["Image And Video Selectors"]
    VendorShape --> CollectionHelpers["Collection Helpers"]
    LogoSelector --> UrlFix["Supabase URL Normalization"]
    MediaSelectors --> MediaType["Media Type Classification"]
    MediaSelectors --> UrlFix
    CollectionHelpers --> MediaType
    CollectionHelpers --> UrlFix
    LogoSelector --> UiSurface["Vendor UI Surfaces"]
    MediaSelectors --> UiSurface
    CollectionHelpers --> UiSurface
```

### Responsibilities And Boundaries

| Concern | Implemented By | Responsibility |
| --- | --- | --- |
| Vendor media shape | `VendorMedia` | Represents one media item with a `logo`, `image`, or `video` type and a URL. |
| Vendor compatibility shape | `VendorWithMedia` | Represents vendor identity plus direct logo fields and an optional media array. |
| Logo precedence | `getVendorLogo` | Chooses direct, legacy, then collection-based logo data. |
| Image and video classification | Media-type utility | Determines whether a media item is an image or video. |
| Storage URL normalization | URL-fix utility | Converts supported Supabase Storage URLs into the URL form expected by the UI. |
| Collection transformation | Utils Vendor Media | Filters, maps, groups, counts, and creates new media arrays. |
| Persistence and rendering | Calling application | Uploads, saves, deletes, and displays the resulting URLs. |

## Data Contracts

### Vendor Media

`VendorMedia` is the normalized item shape used by the helper functions:

- `media_type`: one of `logo`, `image`, or `video`.
- `media_url`: the source URL for the media item.

The type intentionally uses a closed union for `media_type`. This keeps filtering and counting predictable and makes unsupported categories visible at compile time.

### Vendor With Media

`VendorWithMedia` supports both lightweight and detailed vendor responses:

- `id` is optional.
- `title` is required.
- `slug` is optional.
- `logo` is an optional legacy logo field and may be `null`.
- `logo_url` is an optional direct logo field used by the lightweight API.
- `vendor_media` is an optional array used by the detailed API.

The optional fields allow the same helpers to operate safely when an API omits media data entirely. The functions return empty collections, `false`, or `null` rather than throwing for absent media.

## Logo Resolution

`getVendorLogo` applies an explicit precedence order:

1. Use `logo_url` when it is truthy.
2. Otherwise use the legacy `logo` field when it is truthy.
3. Otherwise search `vendor_media` for the first item whose `media_type` is `logo`.
4. Return `null` when no usable logo is available.

Every successful result passes through the URL-fix utility. This means callers receive a normalized URL regardless of which API field supplied the original value.

```mermaid
flowchart TD
    Start["Request Vendor Logo"] --> Direct["Is logo_url Available?"]
    Direct -->|"Yes"| NormalizeDirect["Normalize logo_url"]
    Direct -->|"No"| Legacy["Is Legacy logo Available?"]
    Legacy -->|"Yes"| NormalizeLegacy["Normalize logo"]
    Legacy -->|"No"| Collection["Find First logo Item"]
    Collection -->|"Found"| NormalizeCollection["Normalize Media URL"]
    Collection -->|"Not Found"| Missing["Return null"]
    NormalizeDirect --> Result["Return Logo URL"]
    NormalizeLegacy --> Result
    NormalizeCollection --> Result
```

This ordering makes the helper compatible with API evolution. A vendor response can move from a direct logo field to a detailed media collection without requiring each UI consumer to understand the migration history.

## Media Selection

### Main Image

`getVendorImage` scans `vendor_media` and returns the first item recognized as image media by the media-type utility. The selected URL is normalized before it is returned. If the vendor has no media array or no recognized image, the result is `null`.

### Video

`getVendorVideo` follows the same pattern for video media. It returns the first recognized video URL after normalization, or `null` when no matching item exists.

The helpers intentionally return only the first matching item. Use `getVendorMediaByType` or `getVendorMediaGrouped` when a UI needs a gallery or a complete list.

## Collection Helpers

### Get Media By Type

`getVendorMediaByType` returns every item whose declared `media_type` equals the requested type. Each URL is normalized. The result is always an array, including when `vendor_media` is absent.

This helper is appropriate for a type-specific gallery or for an administration screen that edits one media category at a time.

### Group Media By Type

`getVendorMediaGrouped` returns an object with three arrays:

- `logos`
- `images`
- `videos`

Logo entries are selected by their declared `media_type`. Image and video entries are selected through the media-type utility, keeping classification behavior consistent with `getVendorImage`, `getVendorVideo`, and `getVendorMediaCount`.

```mermaid
flowchart LR
    MediaArray["vendor_media Array"] --> LogoGroup["Filter Logo Items"]
    MediaArray --> ImageGroup["Classify Image Items"]
    MediaArray --> VideoGroup["Classify Video Items"]
    LogoGroup --> Grouped["Grouped Media Result"]
    ImageGroup --> Grouped
    VideoGroup --> Grouped
```

### Presence And Counts

`hasVendorMedia` checks whether at least one item has the requested declared type. It returns `false` for a missing media array.

`getVendorMediaCount` returns:

- `logos`: the number of items declared as `logo`.
- `images`: the number of items recognized as images.
- `videos`: the number of items recognized as videos.
- `total`: the total number of entries in `vendor_media`.

The total counts all entries, including any value that might not be classified as an image or video. With the current `VendorMedia` type, valid entries are expected to belong to one of the three supported categories.

## Non-Mutating Media Updates

### Add Media

`addVendorMedia` creates a new `VendorMedia` object and returns a new array containing the existing entries followed by the new item. It uses an empty array when the vendor has no existing media.

The function does not modify `vendor.vendor_media` and does not normalize the supplied URL. This is deliberate: it is an array-building helper, not an upload or persistence operation. Callers should validate or normalize a URL before invoking it when that is required by their workflow.

### Remove Media

`removeVendorMedia` returns all entries whose raw `media_url` does not exactly equal the supplied URL. It does not mutate the original array and returns an empty array when no media exists.

Because removal compares raw strings, callers should use the same URL representation that was stored in the media array. A normalized URL and its pre-normalized equivalent may not compare equal if they are different strings.

```mermaid
sequenceDiagram
    participant Ui as "UI Editor"
    participant Utils as "Utils Vendor Media"
    participant State as "Local Vendor State"
    participant Api as "Vendor API"
    Ui->>Utils: "addVendorMedia or removeVendorMedia"
    Utils-->>Ui: "New media array"
    Ui->>State: "Store updated array"
    Ui->>Api: "Persist vendor media"
    Api-->>Ui: "Saved vendor response"
```

## Typical Processing Flows

### Rendering A Vendor Card

1. The card receives a `VendorWithMedia` value.
2. It calls `getVendorLogo` for the preferred logo.
3. If no logo exists, the card can show its own placeholder because the helper returns `null`.
4. It may call `getVendorImage` or `getVendorVideo` for additional visual content.
5. The returned URL is already passed through storage URL normalization.

### Rendering A Media Gallery

1. The gallery receives the vendor value.
2. It calls `getVendorMediaGrouped` or `getVendorMediaByType`.
3. It renders the returned normalized URLs according to the selected category.
4. It uses `getVendorMediaCount` or `hasVendorMedia` to decide whether category controls or empty states should be shown.

### Editing Vendor Media

1. An administrator chooses a media type and supplies a URL.
2. The UI calls `addVendorMedia` to produce a new array.
3. The UI stores the returned array in local state or submits it to the owning API service.
4. To delete an item, the UI calls `removeVendorMedia` with the stored URL.
5. The application, not this module, performs the actual persistence and handles upload or authorization errors.

## Design Characteristics

### Safe Defaults

All read helpers tolerate missing `vendor_media`. This makes them safe for partial responses, loading placeholders, and vendors without media.

### Pure Transformations

The helpers do not mutate the vendor object or its existing media array. Read operations derive values, and update operations return new arrays. This fits immutable state management patterns used by frontend applications.

### Consistent URL Handling

URLs returned by selection and collection helpers are normalized through the shared URL-fix utility. Consumers should therefore use these helpers instead of reading media URLs directly when the URL will be rendered or sent to a browser-facing component.

### First-Match Semantics

Single-value selectors return the first matching entry. Ordering in `vendor_media` therefore matters when multiple logos, images, or videos exist. Callers that need a particular ordering or all candidates should use the collection helpers and apply their own selection policy.

## Dependency Relationships

The module depends on two neighboring utility concerns:

- **Media Type Utility**: supplies `isImageMedia` and `isVideoMedia`, which centralize classification for image and video entries.
- **URL Fix Utility**: supplies `fixSupabaseStorageUrl`, which normalizes storage URLs before helpers expose them to UI code.

The module also aligns conceptually with the `types-vendor` and `types-vendor-links` areas of `frontend-core`, where vendor-facing data contracts are defined. The local `VendorWithMedia` shape is intentionally lightweight and supports the API variants needed by these helpers; it is not a persistence model.

## Operational Considerations

- An absent media array is not an error and produces safe empty results.
- A missing logo is represented by `null`, allowing callers to distinguish it from an empty string.
- Single-item getters choose the first match, not the newest or highest-priority item beyond the logo precedence rules.
- `getVendorMediaByType` and `getVendorMediaGrouped` normalize returned URLs, but `addVendorMedia` stores the URL exactly as supplied.
- `removeVendorMedia` compares exact raw URL strings and does not remove by normalized equivalence.
- The module does not verify that a URL is reachable, that its content matches its media type, or that an upload succeeded.
- The module does not enforce uniqueness, so adding the same media URL repeatedly creates duplicate entries.

## Testing Guidance

Tests for this module should cover:

- Direct `logo_url` taking precedence over `logo` and `vendor_media`.
- Legacy `logo` being used when `logo_url` is absent.
- A collection logo being used when both direct fields are absent.
- `null` returned when no logo is available.
- First-match behavior for image and video selection.
- Empty arrays and `false` for vendors without media.
- URL normalization on all read paths that return URLs.
- Group and count results for mixed media collections.
- Immutable behavior of add and remove operations.
- Exact-string behavior when removing media.
- Duplicate entries remaining possible when the same URL is added more than once.

## Summary

Utils Vendor Media is a compatibility and transformation layer for vendor media data in the frontend library. It hides API-shape differences, applies shared URL normalization, centralizes image and video classification, and supplies immutable collection helpers. Rendering, uploading, authorization, and persistence remain outside the module so that these utilities can be reused across vendor-facing UI surfaces without coupling them to a specific application workflow.
