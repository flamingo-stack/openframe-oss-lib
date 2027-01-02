# Utils Cover Image

The Utils Cover Image module provides the single URL-building boundary for generated record cover images in the OpenFrame frontend. It keeps cards and pages from constructing image addresses independently, selects the correct generated-image folder for the active host, and serializes the cover identity and presentation options into query parameters.

The module is intentionally small and pure. It does not fetch images, determine branding, render UI, or handle image failures. The image service supplies the site's logo, name, and colours; consuming cards and pages decide how to display a failed image.

Source: [cover-image.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/cover-image.ts)

## Purpose and Responsibilities

Utils Cover Image addresses records that do not have an image of their own. A generated cover is displayed beside the record title, rather than incorporating the title into the cover artwork.

The module is responsible for:

- Selecting the generated-image folder from host endpoint configuration.
- Falling back from an explicitly configured image folder to the folder adjacent to the configured image proxy.
- Falling back to the hub-local `/images` folder when no usable endpoint is supplied.
- Selecting a wide or square generated cover file.
- Encoding the required title and optional site and domain values with `URLSearchParams`.
- Producing the same URL for the same inputs in both server and browser execution.

The module is not responsible for:

- Generating image content.
- Looking up site metadata or a domain logo.
- Authenticating image requests.
- Loading an image or retrying a failed request.
- Rendering an image component or applying layout styles.

## Public API

### `CoverImageEndpoints`

`CoverImageEndpoints` is the endpoint subset required by the URL builder. Both properties are optional so the utility can operate with partial runtime configuration.

| Property | Type | Meaning |
| --- | --- | --- |
| `imagesUrl` | `string \| undefined` | Explicit folder containing generated images. It is expected not to end with a slash. |
| `imageProxyUrlPrefix` | `string \| undefined` | Configured image-proxy address. When it ends in the recognized image-proxy route, its route is replaced with `/images`. |

### `BuildCoverImageOptions`

`BuildCoverImageOptions` controls the identity represented by the generated cover and its aspect ratio.

| Property | Type | Behavior |
| --- | --- | --- |
| `site` | `string \| undefined` | Optional site name. Included only when non-empty. |
| `domain` | `string \| null \| undefined` | Optional website host, such as `news.example.com`. Included only when truthy. |
| `aspect` | `'wide' \| 'square'` | Selects the output file. The default is `wide`. |

### `buildCoverImageUrl`

```typescript
buildCoverImageUrl(
  endpoints: CoverImageEndpoints | null | undefined,
  title: string,
  options?: BuildCoverImageOptions,
): string
```

The function returns a generated cover URL. It accepts missing endpoint configuration and defaults the aspect to `wide`.

The query string always contains `title`. The `site` and `domain` parameters are added only when their values are truthy. All values are encoded by `URLSearchParams`, so spaces, ampersands, question marks, and other URL-sensitive characters are represented safely.

## URL Resolution

The generated-image folder is resolved in priority order:

1. Use `endpoints.imagesUrl` when it is present.
2. Otherwise, inspect `endpoints.imageProxyUrlPrefix`. If it ends in `/image-proxy` or the corresponding `/api/image-proxy` route, replace that route and any trailing query or path suffix with `/images`.
3. Otherwise, use `/images`.

The explicit image-folder value takes precedence even when a proxy prefix is also available. The helper does not normalize a configured `imagesUrl`; callers should provide it without a trailing slash as documented by the interface.

```mermaid
flowchart TD
    Start["Resolve generated-image folder"] --> Explicit{{"imagesUrl configured?"}}
    Explicit -->|"Yes"| UseImages["Use imagesUrl"]
    Explicit -->|"No"| Proxy{{"Recognized image-proxy route?"}}
    Proxy -->|"Yes"| Replace["Replace proxy route with /images"]
    Proxy -->|"No"| Local["Use /images"]
    UseImages --> File["Select cover file"]
    Replace --> File
    Local --> File
```

### Recognized Proxy Routes

The proxy route matcher recognizes an image-proxy route with an optional `/api` prefix. It also permits query strings or additional suffix content after the route. For example, a host may expose an image proxy beside the generated-image folder under a content API path.

The replacement preserves the host and preceding path while changing the terminal proxy route to `/images`. If the configured proxy prefix does not match the expected route, the module does not guess a folder and uses `/images` instead.

## Cover File Selection

The aspect option maps to a fixed generated-image filename:

| Aspect | File | Intended slot |
| --- | --- | --- |
| `wide` | `cover.png` | Wide cover, documented as 1200 × 630. |
| `square` | `cover-square.png` | Small square cover, documented as 1024 × 1024. |

The `wide` variant is selected when `aspect` is omitted. The square variant is intended for compact square slots and represents the site's logo without the wide-cover treatment.

```mermaid
flowchart LR
    Options["BuildCoverImageOptions"] --> Aspect{{"aspect"}}
    Aspect -->|"wide or omitted"| Wide["cover.png"]
    Aspect -->|"square"| Square["cover-square.png"]
```

## URL Construction Flow

The URL builder performs no network or runtime side effects. It resolves a folder, chooses a filename, creates a `URLSearchParams` object with the title, conditionally adds site and domain values, and concatenates the result.

```mermaid
sequenceDiagram
    participant Caller
    participant Builder as Utils Cover Image
    participant Runtime as Endpoint Configuration
    Caller->>Builder: Provide endpoints, title, and options
    Builder->>Runtime: Resolve imagesUrl or image-proxy prefix
    Runtime-->>Builder: Generated-image folder
    Builder->>Builder: Select wide or square filename
    Builder->>Builder: Encode title and optional identity fields
    Builder-->>Caller: Generated cover URL
    Caller->>Caller: Render image and handle onError
```

A representative output has this shape:

```text
<images-folder>/cover.png?title=EncodedTitle&site=EncodedSite&domain=EncodedDomain
```

The exact query order follows the insertion order used by the function: `title`, then `site` when present, then `domain` when present. Consumers should treat the result as an opaque URL rather than depending on query-string ordering.

## Architecture and Boundaries

Utils Cover Image sits between runtime endpoint configuration and frontend image consumers. It is a shared formatting boundary: every card or page can request a cover URL without duplicating route replacement, filename selection, or query encoding logic.

```mermaid
flowchart TD
    EndpointConfig["Chat runtime endpoint configuration"] --> CoverUtility["Utils Cover Image"]
    RecordData["Record title and site identity"] --> CoverUtility
    CoverUtility --> GeneratedUrl["Generated cover URL"]
    GeneratedUrl --> Card["Record card"]
    GeneratedUrl --> Page["Record page"]
    Card --> ImageService["Hub generated-image service"]
    Page --> ImageService
    ImageService --> Branding["Site logo, name, and colours"]
    Card --> Failure["onError fallback"]
    Page --> Failure
```

### Server and Browser Consistency

`buildCoverImageUrl` is pure and uses standard URL query serialization. This makes it suitable for server-rendered and browser-rendered paths: identical inputs produce the same URL without reading browser state or issuing a request.

### Branding Ownership

The caller supplies optional `site` and `domain` identity values, but the utility does not interpret them. The server that serves the generated image decides which logo, name, and colours belong on the cover. This keeps branding policy outside the frontend URL-building layer.

### Image Failure Handling

The utility returns an address only. If the generated image cannot be loaded, the consuming card or page is expected to handle the image element's `onError` behavior and provide an appropriate fallback. URL construction and image recovery remain separate concerns.

## Integration Guidance

A consumer should:

1. Obtain the endpoint subset from the host's runtime configuration.
2. Pass the record title as the required second argument.
3. Provide `site` when the cover should identify a named site rather than only the current site.
4. Provide `domain` when the image service should use a particular website host for logo and colour selection.
5. Use `aspect: 'square'` only for a square presentation slot.
6. Render the returned URL through the consumer's image component.
7. Keep image-load fallback behavior in the consumer.

```typescript
const coverUrl = buildCoverImageUrl(
  runtime.endpoints,
  record.title,
  {
    site: record.siteName,
    domain: record.websiteHost,
    aspect: 'wide',
  },
);
```

When no endpoint configuration is available, passing `null` or `undefined` is valid and produces a URL rooted at `/images`. This is useful for the hub itself or for tests that exercise the local fallback.

## Behavioral Reference

| Input condition | Result |
| --- | --- |
| `imagesUrl` is present | Uses that folder. |
| `imagesUrl` is absent and proxy matches the image-proxy route | Replaces the proxy route with `/images`. |
| No usable folder configuration | Uses `/images`. |
| `aspect` omitted | Uses `cover.png`. |
| `aspect: 'square'` | Uses `cover-square.png`. |
| `site` is empty or absent | Omits `site`. |
| `domain` is empty, `null`, or absent | Omits `domain`. |
| Title contains URL-sensitive characters | Encodes them through `URLSearchParams`. |

## Testing Considerations

Tests for Utils Cover Image should focus on observable URL output and should avoid coupling to image rendering. Useful cases include:

- Explicit `imagesUrl` taking precedence over `imageProxyUrlPrefix`.
- Conversion of a recognized `/image-proxy` route to `/images`.
- Conversion of a recognized `/api/image-proxy` route to `/images`.
- Fallback to `/images` for absent or unrecognized endpoint values.
- Default wide output and explicit square output.
- Omission of empty optional identity fields.
- Correct encoding of titles, site names, and domains containing spaces or reserved URL characters.
- Acceptance of `null` and `undefined` endpoint values.
- Stable output for equal inputs across server and browser execution.

## Design Constraints

The module deliberately favors explicit, deterministic behavior over discovery:

- It recognizes only the image-proxy route defined by the module.
- It does not infer branding from the title.
- It does not make a network request to validate the generated URL.
- It does not append a slash to configured folders.
- It does not expose image dimensions as runtime options; dimensions are properties of the generated file variants.

These constraints make the utility safe to reuse across cards and pages while leaving deployment-specific routing and visual fallback decisions to their respective owners.
