# Store Badges

The Store Badges module provides the canonical App Store and Google Play artwork used to link users to mobile application listings. It contains two standalone SVG badge components and a composed link-row component that conditionally renders the listings that are available.

The module is part of the `frontend-core` package and is located at `src/components/ui/store-badges.tsx`.

Source: [Store Badges implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/store-badges.tsx)

## Purpose

Store Badges solves three related presentation and integration concerns:

- It preserves the official proportions and artwork for Apple and Google store badges.
- It exposes a small styling surface so consumers can control layout and size without recoloring or rebuilding the artwork.
- It provides a safe, conditional link composition for displaying one or both mobile-app destinations.

The module intentionally distinguishes full store artwork from compact monochrome icons. A store badge is used when the artwork itself links to a store listing; an icon-only component is a different UI primitive and is not substituted here.

## Module Structure

```mermaid
flowchart TD
    Consumer["Frontend Consumer"] --> StoreBadgeLinks["StoreBadgeLinks"]
    StoreBadgeLinks --> AppStoreLink["App Store Link"]
    StoreBadgeLinks --> GooglePlayLink["Google Play Link"]
    AppStoreLink --> AppStoreBadge["AppStoreBadge"]
    GooglePlayLink --> GooglePlayBadge["GooglePlayBadge"]
    AppStoreBadge --> AppArtwork["Official Apple Artwork"]
    GooglePlayBadge --> GoogleArtwork["Official Google Artwork"]
```

The public surface consists of:

| Export | Role |
| --- | --- |
| `StoreBadgeProps` | Shared props for the standalone badge artwork components. |
| `AppStoreBadge` | Renders the official Apple App Store badge as inline SVG artwork. |
| `GooglePlayBadge` | Renders the official Google Play badge as inline SVG artwork. |
| `StoreBadgeLinksProps` | Props for the composed store-link row. |
| `StoreBadgeLinks` | Conditionally renders linked App Store and Google Play badges. |

## Component Responsibilities

### `StoreBadgeProps`

`StoreBadgeProps` currently contains one optional property:

| Property | Type | Description |
| --- | --- | --- |
| `className` | `string` | Adds sizing and layout classes to the SVG. The component does not use this prop to recolor, restretch, or reconstruct the official artwork. |

Both badge SVGs use a 48-pixel view-box height. Width is derived from each artwork's intrinsic aspect ratio.

### `AppStoreBadge`

`AppStoreBadge` renders the Apple badge with:

- A `143.597` by `48` view box.
- Official Apple badge geometry embedded directly in the SVG.
- `role="img"` and the accessible label `Download on the App Store`.
- A caller-provided `className`, normally used for height and responsive layout.

The component is artwork only. It does not create a destination link and does not accept a URL. Consumers that need navigation should wrap it with the module's link composition or another verified link component.

The artwork follows Apple's App Store Marketing Guidelines: [App Store Marketing Guidelines](https://developer.apple.com/app-store/marketing/guidelines/#section-badges).

### `GooglePlayBadge`

`GooglePlayBadge` renders the Google Play badge with:

- A `162` by `48` view box.
- Official Google Play badge geometry and gradients embedded directly in the SVG.
- `role="img"` and the accessible label `Get it on Google Play`.
- A caller-provided `className`, normally used for height and responsive layout.

The component calls React's `useId` once per mounted instance. The generated identifier is appended to each internal gradient and clipping-path identifier. This prevents collisions when multiple Google Play badges are rendered on the same page. The SVG references those identifiers through `url(#...)` values for its gradients and clip path.

The artwork follows Google's badge guidance: [Google Play Badge Guidelines](https://play.google.com/intl/en_us/badges/).

### `StoreBadgeLinks`

`StoreBadgeLinks` is the canonical composition for a mobile-app download row. Its props are:

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `appStoreUrl` | `string \| null` | `undefined` | App Store listing URL. If absent or null, the App Store badge is omitted. |
| `googlePlayUrl` | `string \| null` | `undefined` | Google Play listing URL. If absent or null, the Google Play badge is omitted. |
| `openInNewTab` | `boolean` | `true` | Controls whether each listing receives `target="_blank"`. |
| `className` | `string` | `undefined` | Adds classes to the containing flex row. |

The component follows this rendering contract:

1. If both listing URLs are absent or null, it returns `null` and renders no row.
2. If only `appStoreUrl` is present, it renders only the App Store link.
3. If only `googlePlayUrl` is present, it renders only the Google Play link.
4. If both URLs are present, it renders both links in App Store then Google Play order.
5. Each rendered badge uses `h-12 w-auto`, which gives both badges the same 48-pixel height while preserving their individual widths.
6. The row uses flex wrapping, vertical alignment, and the design-system spacing token `--spacing-system-lf`.

## Link and Security Behavior

Each rendered destination uses the imported `Link` component from `../../embed-shims/next-link`. This keeps navigation compatible with the frontend's link abstraction rather than coupling the module directly to a concrete routing implementation.

Both links always receive `rel="noopener noreferrer"`:

- `noopener` prevents a newly opened page from receiving the opener reference when a new tab is used.
- `noreferrer` prevents the tenant hostname from being sent as the HTTP referrer to Apple or Google. The attribute is retained even when `openInNewTab` is false.
- `target="_blank"` is added only when `openInNewTab` is true.

The component does not validate, normalize, or generate store URLs. Callers are responsible for supplying the intended listing URLs.

## Rendering Flow

```mermaid
flowchart TD
    Start["Render StoreBadgeLinks"] --> HasListing{{"At least one listing URL?"}}
    HasListing -->|"No"| Empty["Return null"]
    HasListing -->|"Yes"| CreateRow["Create flex-wrapping row"]
    CreateRow --> HasApple{{"App Store URL present?"}}
    HasApple -->|"Yes"| AppleLink["Create App Store link"]
    HasApple -->|"No"| HasGoogle{{"Google Play URL present?"}}
    AppleLink --> AppleBadge["Render AppStoreBadge at 48px height"]
    AppleBadge --> HasGoogle
    HasGoogle -->|"Yes"| GoogleLink["Create Google Play link"]
    HasGoogle -->|"No"| Complete["Return row"]
    GoogleLink --> GoogleBadge["Render GooglePlayBadge at 48px height"]
    GoogleBadge --> Complete
```

## Styling and Layout

The module treats badge artwork as a fixed-proportion asset:

- Standalone consumers may pass `className` to set the height and allow the width to follow the SVG view box.
- `StoreBadgeLinks` standardizes both badges to `h-12 w-auto`.
- The two artwork files have different intrinsic widths, so equal height is the correct way to align them without distortion.
- The container's `flex-wrap` allows the row to adapt when the available width is too small for both badges.
- The container accepts an additional `className`, which is merged with its base classes by `cn` from `../../utils/cn`.

Consumers should not use CSS transforms or arbitrary width and height combinations that alter the artwork's aspect ratio. The implementation's documented design intent is to use `className` for size and layout only.

## Accessibility

The badges are SVG images rather than text buttons. Each standalone component supplies:

- `role="img"`, identifying the SVG as an image-like element.
- A store-specific `aria-label` describing the action represented by the badge.

The link destination comes from the surrounding `Link`, while the accessible name comes from the badge label. When adding surrounding copy, consumers should avoid repeating the same store-action wording unnecessarily.

## Usage Examples

### Both Listings

```tsx
import { StoreBadgeLinks } from './store-badges';

export function MobileAppDownload() {
  return (
    <StoreBadgeLinks
      appStoreUrl="https://apps.apple.com/example"
      googlePlayUrl="https://play.google.com/store/apps/details?id=example"
    />
  );
}
```

With the default configuration, both links open in a new tab and retain `noopener noreferrer`.

### One Listing

```tsx
import { StoreBadgeLinks } from './store-badges';

export function AndroidDownload({ listingUrl }: { listingUrl: string }) {
  return <StoreBadgeLinks googlePlayUrl={listingUrl} openInNewTab={false} />;
}
```

The App Store badge is not rendered because its URL is absent. The Google Play link opens in the current tab because `openInNewTab` is false.

### Standalone Artwork

```tsx
import { AppStoreBadge, GooglePlayBadge } from './store-badges';

export function StoreArtworkPreview() {
  return (
    <div className="flex items-center gap-4">
      <AppStoreBadge className="h-10 w-auto" />
      <GooglePlayBadge className="h-10 w-auto" />
    </div>
  );
}
```

Standalone badges do not navigate by themselves. Use them inside an appropriate link when the badge represents a store destination.

## Dependency Relationships

```mermaid
flowchart LR
    StoreBadgeModule["Store Badges"] --> React["React useId"]
    StoreBadgeModule --> LinkShim["Next Link Embed Shim"]
    StoreBadgeModule --> ClassMerge["cn Class Merger"]
    StoreBadgeModule --> ApplePolicy["Apple Badge Guidelines"]
    StoreBadgeModule --> GooglePolicy["Google Play Badge Guidelines"]
```

The runtime dependencies visible in the implementation are intentionally small:

- React supplies `useId` for collision-safe Google Play SVG identifiers.
- The frontend link shim supplies navigation behavior.
- The `cn` utility combines the row's base classes with a caller's classes.
- No network request, store API, configuration lookup, or application state is performed by the module.

## Testing and Maintenance Considerations

When changing this module, preserve the following invariants:

- Keep the official artwork proportions and do not replace the artwork with a recreated text button.
- Keep the accessible labels aligned with the destination represented by each badge.
- Keep Google Play gradient and clip-path identifiers instance-unique. Avoid replacing `useId` with a fixed identifier.
- Preserve the `null` result when neither URL is supplied so empty download rows do not consume layout space.
- Test all four URL combinations: neither listing, App Store only, Google Play only, and both listings.
- Test both `openInNewTab` values and verify that `rel="noopener noreferrer"` remains present in both cases.
- Verify that custom row classes do not remove the required layout behavior unless that change is deliberate.

## Summary

Store Badges is a focused presentation module for mobile-app store destinations. `AppStoreBadge` and `GooglePlayBadge` provide official, accessible SVG artwork, while `StoreBadgeLinks` supplies conditional rendering, consistent sizing, responsive wrapping, and safe external-link behavior. The module has no data or business-logic responsibilities; callers provide the listing URLs and control the surrounding placement.