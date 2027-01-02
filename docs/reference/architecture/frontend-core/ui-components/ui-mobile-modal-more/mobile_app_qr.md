# Mobile App Qr

The Mobile App Qr module is a small, presentational component in `openframe-frontend-core`. It renders a server-provided mobile application installation link as an inline SVG QR code. The module does not generate QR data, fetch an installation URL, or own the artwork. Instead, it consumes a `MobileAppInstallLink` value and places its encoded path directly on the caller's surface.

The module is located below the UI mobile-modal-more area of the Frontend Core module tree. Its single public contract is `MobileAppQrProps`, which configures the installation artwork and optional sizing classes.

## Purpose and Responsibilities

Mobile App Qr has four responsibilities:

- Accept the absolute installation URL and its server-generated QR artwork.
- Use the supplied viewBox size so the SVG coordinate system matches the artwork.
- Render the QR modules with crisp edges and the OpenFrame accent color.
- Expose an accessible image role and an aria label that identifies the encoded URL.

The component intentionally leaves QR generation, URL construction, download discovery, layout, and surface selection to its callers or to the service that creates the `MobileAppInstallLink` value.

## Architecture Overview

The module is a presentation boundary between installation-link data and inline SVG rendering. The server-side or upstream application flow produces the encoded URL and path. A caller passes that value to `MobileAppQr`, which renders the path and applies optional class-name customization.

```mermaid
flowchart LR
    InstallSource["Installation Link Source"] -->|"MobileAppInstallLink"| MobileAppQr["Mobile App Qr"]
    MobileAppQr -->|"Inline SVG"| Surface["Caller Surface"]
    MobileAppQr -->|"aria-label"| AssistiveTech["Assistive Technology"]
    ClassUtility["cn Utility"] -->|"Merged className"| MobileAppQr
```

The module depends on two local contracts:

| Dependency | Role | Behavior Used by Mobile App Qr |
| --- | --- | --- |
| `MobileAppInstallLink` | Installation artwork and address contract | Supplies `url`, `qrViewBoxSize`, and `qrPath`. |
| `cn` | Class-name composition utility | Merges the component defaults with the caller's optional `className` using `clsx` and `twMerge`. |

## Component Contract

### Mobile App Qr Props

`MobileAppQrProps` contains the following properties:

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `install` | `MobileAppInstallLink` | Yes | The absolute installation URL and the SVG QR artwork that encodes it. |
| `className` | `string` | No | Additional classes supplied by the caller to size or otherwise customize the SVG footprint. |

### Mobile App Install Link Data

The `install` object contains the rendering data consumed by the component:

| Property | Type | Description |
| --- | --- | --- |
| `url` | `string` | The absolute address encoded by the QR code and included in the accessible label. |
| `qrViewBoxSize` | `number` | The side length of the square SVG viewBox. The value includes the QR quiet zone. |
| `qrPath` | `string` | An SVG path containing the filled dark QR modules. |

The component does not validate, transform, or regenerate these values. The producer of `MobileAppInstallLink` is responsible for ensuring that the path, viewBox, and URL correspond to one another.

## Rendering Details

The returned SVG has the following characteristics:

- Its viewBox is `0 0 {qrViewBoxSize} {qrViewBoxSize}`, preserving the square coordinate space provided by the installation data.
- `shapeRendering="crispEdges"` keeps QR module boundaries sharp instead of applying smoothing intended for illustrations.
- `role="img"` exposes the QR code as an image-like object to assistive technology.
- `aria-label` is generated as `QR code for {url}`.
- The path uses `fill="currentColor"`, allowing the QR modules to inherit the SVG text color.
- The default color is `text-ods-accent`.
- The default footprint is 120 pixels by 120 pixels through `h-[120px] w-[120px]`.
- The quiet zone remains transparent because it is represented by the supplied viewBox and path geometry rather than by a background rectangle.

## Data Flow

The data flow is deliberately one-way. No state is created inside the component and no event handlers are registered.

```mermaid
flowchart TD
    LinkData["MobileAppInstallLink"] --> Url["url"]
    LinkData --> ViewBox["qrViewBoxSize"]
    LinkData --> PathData["qrPath"]
    Url --> Label["Accessible QR Label"]
    ViewBox --> Svg["SVG viewBox"]
    PathData --> Path["Filled SVG Path"]
    Label --> Svg
    Path --> Svg
    Svg --> Camera["Phone Camera or Visual Reader"]
```

The phone camera reads the contrast between the accent-colored modules and the surrounding surface. The component's documentation recommends placing the code on a plain surface, such as a card or page, rather than on an image or a surface with brightness close to the accent color.

## Render Process

The render process is synchronous and has no lifecycle phase beyond React rendering:

```mermaid
sequenceDiagram
    participant Caller
    participant MobileAppQr
    participant ClassUtility
    participant Browser
    Caller->>MobileAppQr: Pass install and optional className
    MobileAppQr->>ClassUtility: Merge default classes and className
    ClassUtility-->>MobileAppQr: Resolved class string
    MobileAppQr-->>Browser: Return SVG with viewBox and accessibility metadata
    Browser->>Browser: Paint path using currentColor
    Browser-->>Caller: Display inline QR code
```

## Visual and Accessibility Behavior

### Color and Contrast

The QR path uses the SVG's current color and defaults to the OpenFrame accent color. The SVG background is transparent, so the surrounding surface supplies the contrast boundary. A caller should select a plain, sufficiently contrasting surface and should not place the code over artwork.

The implementation supports light-on-dark presentation when the accent color is light relative to the surface. Phone cameras can read either polarity when there is adequate contrast and the quiet zone is preserved.

### Quiet Zone

The `qrViewBoxSize` value represents the complete square viewBox, including the transparent margin around the modules. Because the component uses the supplied viewBox without cropping it, callers should not apply a transformation or container treatment that removes the margin.

### Accessible Name

The SVG is exposed with `role="img"` and an accessible name derived from the installation URL. This identifies what the visual object represents, while the QR itself remains a visual mechanism for devices that can scan it. If a product surface needs additional instructions for a person, the surrounding caller should provide that explanatory text.

## Styling and Customization

The component starts with these classes:

```text
h-[120px] w-[120px] text-ods-accent
```

The optional `className` is merged through `cn`, which combines `clsx` conditional-class behavior with `twMerge` conflict resolution. This lets a caller override conflicting utility classes rather than merely appending duplicate Tailwind utilities.

For example, a caller can provide a larger footprint while retaining the component's rendering behavior:

```tsx
<MobileAppQr
  install={installLink}
  className="h-40 w-40"
/>
```

The caller owns the footprint. Changing the CSS dimensions does not change the QR data or the SVG coordinate system; the square viewBox continues to scale the artwork proportionally.

## Integration Flow

A typical integration has three stages:

1. An upstream installation flow obtains a `MobileAppInstallLink` with a URL, viewBox size, and QR path.
2. A UI caller passes that object to `MobileAppQr` and chooses the surrounding layout and surface.
3. The component renders the inline SVG, allowing the user to scan the code with a phone camera.

```mermaid
flowchart TD
    Source["Installation Data Producer"] --> Validate["Provide Matching URL and QR Artwork"]
    Validate --> Caller["UI Caller"]
    Caller --> MobileAppQr["Mobile App Qr"]
    MobileAppQr --> PlainSurface["Plain Contrasting Surface"]
    PlainSurface --> Scan["Phone Scans Installation Address"]
```

## Error and Boundary Considerations

Mobile App Qr contains no explicit error handling. Its behavior for invalid or incomplete data is therefore determined by the SVG and browser:

- An incorrect `qrPath` can render an unreadable code.
- A mismatched `url` and `qrPath` can direct a scanner to a different address than the accessible label communicates.
- An invalid or unsuitable viewBox size can distort or prevent useful rendering.
- Low contrast, an obstructed quiet zone, or an image background can make scanning unreliable.

These conditions should be prevented where the `MobileAppInstallLink` value is produced or selected. The component itself should remain focused on rendering the supplied contract.

## Testing and Verification Guidance

Tests or manual verification for this module should cover:

- The SVG viewBox uses the supplied `qrViewBoxSize` on both axes.
- The path receives the supplied `qrPath` as its `d` attribute.
- The path uses `currentColor` and the SVG receives the accent-color default.
- The default dimensions are 120 pixels square.
- A caller-provided class name is merged into the SVG classes.
- The SVG has image semantics and an accessible label containing the supplied URL.
- The component does not add a background rectangle that would hide the transparent quiet zone.
- A supplied installation object remains the source of both the encoded artwork and the displayed address.

## Design Constraints

Mobile App Qr should remain a stateless rendering component. Changes to QR generation, installation URL policy, artwork serialization, or download discovery belong in the producer of `MobileAppInstallLink` or in the surrounding application flow. Changes to the visual footprint or surface belong to the caller through `className` and layout composition.

This separation keeps the component reusable in modal, card, and page contexts while preserving the server-generated relationship between the installation address and its QR artwork.
