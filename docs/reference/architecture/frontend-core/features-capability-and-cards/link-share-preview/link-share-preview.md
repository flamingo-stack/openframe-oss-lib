# Link Share Preview

The Link Share Preview module is a presentational React feature in `frontend-core`. It renders a shared URL as it would appear on Slack, LinkedIn, or X, using the URL's Open Graph metadata. The module provides both a single-network preview and a stacked preview for all supported networks.

Source: [Link Share Preview implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/link-share-preview.tsx)

## Purpose And Scope

Link Share Preview gives every sharing-related surface one consistent implementation for “how this link looks when shared.” It is intentionally metadata-driven: callers provide the title, description, image, site identity, favicon, and URL. The module does not fetch metadata, call a social network, or apply product-specific rules.

The implementation contains three visual forms:

- **Slack** renders a compact unfurl with a title, optional description, site icon, site name, and a narrow image on the right.
- **LinkedIn** renders a full-width image followed by a title and bare domain. It omits the description.
- **X** renders a rounded image with the title over a dark gradient and a `From` domain label below it.

## Architecture Overview

```mermaid
flowchart TD
    Caller["SEO editor or sharing surface"] --> CardData["LinkShareCard metadata"]
    CardData --> Single["LinkSharePreview"]
    CardData --> All["LinkSharePreviews"]
    Single --> Domain["linkShareDomain"]
    Single --> Selector["NETWORK_FORMS selector"]
    Selector --> Slack["SlackForm"]
    Selector --> LinkedIn["LinkedInForm"]
    Selector --> XFormNode["XForm"]
    All --> Networks["LINK_SHARE_NETWORKS"]
    Networks --> Single
    Slack --> Picture["Picture and LoadingWhen"]
    LinkedIn --> Picture
    XFormNode --> Picture
```

`LinkSharePreview` is the single-network entry point. `LinkSharePreviews` is a composition wrapper that uses `LINK_SHARE_NETWORKS` to render the supported networks in a stable order. `NETWORK_FORMS` maps the discriminated `network` value to the corresponding private renderer.

## Public API

### `LinkShareNetwork`

`LinkShareNetwork` is the supported network union:

- `slack`
- `linkedin`
- `x`

The union constrains `network` values and makes the form selector exhaustive at the type level.

### `LINK_SHARE_NETWORKS`

`LINK_SHARE_NETWORKS` is a read-only ordered list containing the display label for each supported network:

| Network | Label | Render Order |
| --- | --- | ---: |
| `slack` | Slack | 1 |
| `linkedin` | LinkedIn | 2 |
| `x` | X | 3 |

The list is the single source of truth for the multi-network wrapper's labels and ordering.

### `LinkShareCard`

`LinkShareCard` describes the Open Graph-derived content supplied by a caller.

| Property | Type | Purpose |
| --- | --- | --- |
| `title` | `string` | The page's `og:title`. Used as the main title and image alternative text. |
| `description` | `string \| null \| undefined` | The page's `og:description`. Shown by Slack only. |
| `imageUrl` | `string \| null \| undefined` | The page's `og:image`. Rendered without optimization. |
| `siteName` | `string` | The page's `og:site_name`. Shown in Slack's site attribution row. |
| `siteIcon` | `string \| null \| undefined` | Favicon or site icon shown next to the Slack site name. |
| `url` | `string` | The page address used to derive the displayed domain. |

Optional metadata is intentionally nullable. A card can still render when no description, image, or site icon is available.

### `LinkSharePreviewProps`

`LinkSharePreviewProps` extends `LinkShareCard` with:

| Property | Type | Purpose |
| --- | --- | --- |
| `network` | `LinkShareNetwork` | Selects the network-specific form. |
| `loading` | `boolean \| undefined` | Requests a same-size loading representation. Defaults to `false`. |
| `className` | `string \| undefined` | Adds caller-provided classes to the selected form. |

### `LinkSharePreviewsProps`

`LinkSharePreviewsProps` extends `LinkShareCard` with `loading` and `className`. It renders all networks, each with its label and network-specific card.

## Component Responsibilities

### `LinkSharePreview`

`LinkSharePreview` performs three small orchestration steps:

1. Selects a renderer from `NETWORK_FORMS` using `network`.
2. Derives the display domain from `url` with `linkShareDomain`.
3. Wraps the selected renderer in `LoadingWhen` when the whole card is loading.

The selected form also reads the loading scope. This allows a form to draw its own skeleton layout, including image proportions and text placement, rather than replacing the card with a generic spinner.

### `LinkSharePreviews`

`LinkSharePreviews` renders the complete comparison view. For each entry in `LINK_SHARE_NETWORKS`, it creates a network heading and delegates card rendering to `LinkSharePreview`. The wrapper owns vertical spacing; the network forms own their individual dimensions and visual details.

### `linkShareDomain`

`linkShareDomain` safely extracts a host name with the browser `URL` parser and removes a leading `www.`. If parsing fails, it returns the original input unchanged. This fallback keeps the preview renderable for incomplete or non-standard URLs.

```mermaid
flowchart LR
    Url["Card url"] --> Parse["new URL(url)"]
    Parse -->|"valid"| Host["hostname"]
    Host --> Strip["remove leading www."]
    Strip --> Domain["display domain"]
    Parse -->|"invalid"| Fallback["original url"]
    Fallback --> Domain
```

### `Picture`

`Picture` is the shared private image renderer used by all network forms. It has two key behaviors:

- When not loading and no image URL exists, it returns no image area.
- When loading, or when an image URL exists, it renders the image through the local Next image shim inside `LoadingWhen`.

Images use `fill`, `object-cover`, and `unoptimized`. The unoptimized setting is important because the preview represents the page image as crawlers fetch it, including images hosted outside the application.

### Network Forms

The private forms contain only presentation logic and use `useLoadingScope` for local skeleton state.

| Form | Maximum Width | Image Treatment | Text Treatment |
| --- | ---: | --- | --- |
| `SlackForm` | 640 px | Narrow right-side image, cropped to its box | Title, optional description, site icon, and site name |
| `LinkedInForm` | 552 px | Full-width image with a 1.91:1 aspect ratio | Two-line-clamped title and domain |
| `XForm` | 516 px | Rounded 1.91:1 image with a dark bottom gradient | One-line-clamped title over image and `From domain` below |

## Rendering Flow

```mermaid
sequenceDiagram
    participant Host as "Host surface"
    participant Preview as "LinkSharePreview"
    participant Domain as "linkShareDomain"
    participant Form as "Network form"
    participant Loading as "LoadingWhen and loading scope"
    participant Image as "Image shim"

    Host->>Preview: "Pass metadata, network, and loading"
    Preview->>Domain: "Normalize url host"
    Domain-->>Preview: "Return display domain"
    Preview->>Form: "Pass card data and domain"
    Form->>Loading: "Read loading scope"
    alt loading
        Loading-->>Form: "Render same-size skeletons"
        Form->>Image: "Render image skeleton area"
    else ready
        Form-->>Host: "Render network-specific metadata"
        Form->>Image: "Render image when imageUrl exists"
    end
```

For `LinkSharePreviews`, the flow repeats once for each entry in `LINK_SHARE_NETWORKS`, preserving Slack, LinkedIn, then X ordering.

## Loading Behavior

Loading is a visual state, not a separate component contract. The `loading` prop is passed through `LoadingWhen`, while each form uses `useLoadingScope` to choose skeleton content.

The loading layouts preserve the eventual card structure:

- Slack reserves title, description, site attribution, and right-side image space.
- LinkedIn reserves the image aspect ratio, title, and domain rows.
- X reserves the image, overlaid title position, and domain row.

This prevents layout shifts when metadata becomes available. A loading card can therefore be used in an editor or asynchronous metadata flow without introducing a generic placeholder whose dimensions differ from the final preview.

## Image And Metadata Semantics

The component treats supplied metadata as already-resolved page data:

- It does not fetch `og:title`, `og:description`, `og:image`, or `og:site_name`.
- It does not transform or proxy `imageUrl`.
- It uses `title` as the image alternative text for preview images.
- It renders an empty alternative attribute for the decorative Slack site icon.
- It omits optional visual regions when their corresponding metadata is absent, except for X, whose image frame remains part of the card structure.

Because images are explicitly unoptimized, consumers should provide URLs that are safe and appropriate for the browser to request directly. Metadata validation and access policy belong to the caller or the owning application.

## Styling And Layout

The forms use the shared ODS design tokens and utility composition helper:

- `cn` combines base and caller-provided classes.
- ODS border, card, text, and dark-text tokens provide theme-aware colors.
- Spacing uses system CSS variables rather than feature-specific numeric spacing.
- `object-cover` preserves the visual role of a crawler-fetched image while fitting each network's crop.
- `line-clamp` approximates the text truncation used by the target networks.

The forms are deliberately bounded by maximum widths. A parent layout can control available space through normal CSS while the card retains the proportions and visual hierarchy of its target network.

## Usage Pattern

A host should map its resolved metadata into `LinkShareCard` and choose either a single network or the complete comparison view.

```tsx
import { LinkSharePreview, LinkSharePreviews } from './link-share-preview';

const card = {
  title: 'Service overview',
  description: 'Learn how the service works.',
  imageUrl: 'https://example.com/preview.png',
  siteName: 'Example',
  siteIcon: 'https://example.com/favicon.ico',
  url: 'https://www.example.com/docs/service-overview',
};

<LinkSharePreview network="slack" {...card} />;
<LinkSharePreviews {...card} loading={false} />;
```

The example demonstrates the component contract only. The module does not prescribe how a host obtains the metadata or which application surface embeds the preview.

## Extension Guidance

To add another network safely:

1. Extend `LinkShareNetwork` with the new identifier.
2. Add its label to `LINK_SHARE_NETWORKS` at the intended display position.
3. Implement a private form with the shared `FormProps` contract.
4. Register the form in `NETWORK_FORMS`.
5. Preserve the loading layout, image semantics, and caller `className` behavior.
6. Add coverage for ready, loading, missing-image, invalid-URL, and long-text states.

The network-specific visual form should remain responsible for only that network's rendering. Metadata acquisition, validation, analytics, and host-specific decisions should stay outside this library component.

## Testing Considerations

Tests for Link Share Preview should verify observable behavior rather than private implementation details:

- Each `network` selects the correct visual structure.
- `LinkSharePreviews` renders Slack, LinkedIn, and X in the declared order.
- Slack shows descriptions and site attribution, while LinkedIn and X omit descriptions.
- LinkedIn and X display the normalized domain without `www.`.
- Invalid URLs fall back to the original string.
- Missing `imageUrl` removes optional image areas where supported and does not crash rendering.
- Loading mode displays skeletons while preserving the final card geometry.
- Long titles are clamped according to each network form.
- Caller classes are retained on the selected card or wrapper.

## Integration Boundaries

Link Share Preview belongs to the frontend component library and is consumed by higher-level sharing, SEO, campaign, or review surfaces. No backend module is required at render time. The direct implementation dependencies are the local image shim, shared class-name utility, unified skeleton, and loading-scope components imported by the source file.

The component publishes no network request and no persistence side effect. Its output is entirely determined by props plus the loading context supplied by its rendering environment.
