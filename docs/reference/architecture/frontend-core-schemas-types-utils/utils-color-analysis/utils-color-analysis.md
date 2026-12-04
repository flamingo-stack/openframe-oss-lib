# Utils Color Analysis

The Utils Color Analysis module provides browser-side color analysis primitives for image-backed UI elements. It converts hexadecimal colors to RGB values, calculates WCAG-style contrast ratios, selects readable foreground themes, extracts representative colors from image canvases, and maps image colors to the OpenFrame design palette.

The module is intentionally small and functional. It has no network client, persistence layer, or application state. Callers supply a color, canvas, or image URL and receive a synchronous result or a promise for image-loading operations.

## Purpose And Scope

Utils Color Analysis supports two related presentation workflows:

- **Contrast-aware styling:** Select a dark or light foreground theme for an arbitrary background color.
- **Image-aware styling:** Determine a dominant image color, choose the most contrasting design-system color, or derive a representative edge color for a surrounding fill.

The module does not return CSS declarations. In particular, `pickReadableTextColor` returns the semantic values `dark` or `light`; callers map those values to their own OpenFrame Design System theme tokens.

## Architecture Overview

The module is a stateless utility layer between browser image APIs and UI presentation code.

```mermaid
flowchart LR
    Caller["UI Caller"] --> ColorUtils["Utils Color Analysis"]
    ColorUtils --> ColorMath["Color Conversion And Contrast Math"]
    ColorUtils --> CanvasApi["Browser Image And Canvas APIs"]
    ColorUtils --> Palette["Design Palette"]
    ColorMath --> Theme["Semantic Theme Choice"]
    CanvasApi --> ImageResult["Dominant Or Edge Color"]
    Palette --> PaletteResult["Readable Palette Color"]
```

### Module Boundaries

| Boundary | Responsibility |
| --- | --- |
| Public utility functions | Expose color conversion, contrast, image analysis, and theme-selection operations. |
| `ColorPalette` | Describes a palette entry using a name, hexadecimal value, and RGB tuple. |
| `DESIGN_PALETTE` | Restricts automatic image-color selection to the yellow, black, and gray Star colors. |
| Browser APIs | Load images and rasterize them through `Image`, `HTMLCanvasElement`, and `CanvasRenderingContext2D`. |
| Caller presentation layer | Applies returned semantic themes or colors to badges, cards, email fills, and other UI surfaces. |

## Core Data Model

### ColorPalette

`ColorPalette` is the module's primary value object:

```typescript
interface ColorPalette {
  name: string;
  hex: string;
  rgb: [number, number, number];
}
```

The RGB tuple uses integer channel values from 0 through 255. The `hex` field is the six-digit CSS-style hexadecimal representation used by the design palette.

### Design Palette

`DESIGN_PALETTE` contains the approved automatic-selection candidates:

| Name | Hexadecimal | RGB |
| --- | --- | --- |
| `yellow` | `#FFC008` | `[255, 192, 8]` |
| `black` | `#161616` | `[22, 22, 22]` |
| `gray` | `#888888` | `[136, 136, 136]` |

The palette is deliberately limited. Image analysis may identify any dominant RGB color, but `getBestContrastColor` only returns one of these palette entries.

## Color Conversion And Contrast

### Hexadecimal Conversion

`hexToRgb(hex)` accepts a six-digit hexadecimal color with or without a leading `#`. It also expands three-digit shorthand values before parsing them. For example, `#fc0` is treated as `#ffcc00`.

Invalid or unrecognized input returns `[0, 0, 0]`. This fallback means malformed input is classified as black rather than throwing an exception.

### Relative Luminance

The private `getLuminance` helper converts each RGB channel to a normalized value and applies the standard sRGB linearization curve. The resulting luminance is weighted by the red, green, and blue coefficients used by WCAG contrast calculations:

```text
luminance = 0.2126 * red + 0.7152 * green + 0.0722 * blue
```

### Contrast Ratio

`getContrastRatio(color1, color2)` calculates the ratio between the brighter and darker relative luminance values:

```text
contrast ratio = (brighter luminance + 0.05) / (darker luminance + 0.05)
```

The function is symmetric: reversing the two arguments produces the same result. A ratio of `1` indicates no contrast, while larger values indicate greater separation.

### Readable Text Theme

`pickReadableTextColor(bgHex)` compares the supplied background against two fixed text candidates:

- Dark text: `[26, 26, 26]`
- Light text: `[250, 250, 250]`

It returns `dark` when dark text has at least as much contrast as light text; otherwise it returns `light`. The result is a semantic choice, not a literal color. This allows the caller to resolve the choice through the active theme's tokens.

```mermaid
flowchart TD
    Start["Background Hex"] --> Convert["Convert To RGB"]
    Convert --> Dark["Compare Against Dark Text"]
    Convert --> Light["Compare Against Light Text"]
    Dark --> Choose{{"Which Contrast Is Greater?"}}
    Light --> Choose
    Choose -->|"Dark Or Equal"| DarkTheme["Return dark"]
    Choose -->|"Light Is Greater"| LightTheme["Return light"]
```

## Image Color Analysis

### Dominant Canvas Color

`extractDominantColor(canvas)` reads pixels from a canvas and returns an RGB tuple.

Its processing steps are:

1. Request a 2D rendering context.
2. Return fallback gray `[128, 128, 128]` when the context is unavailable.
3. Read the canvas image data.
4. Sample pixels in a grid-like stride targeting approximately 1,000 samples.
5. Ignore pixels with alpha below `128`.
6. Bucket each channel to the nearest multiple of `32` to reduce noise.
7. Count bucket occurrences.
8. Return the most frequent bucket, or fallback gray if no opaque pixels remain.

Because the function samples and buckets rather than analyzing every unique color, the result is an approximation optimized for UI responsiveness.

### Best Palette Contrast

`getBestContrastColor(imageColor)` compares an RGB value against every entry in `DESIGN_PALETTE` and returns the palette entry with the highest contrast ratio.

The function applies a minimum readability threshold of `3:1`. If the best candidate does not meet that threshold, it returns the palette's black entry when available. This fallback keeps the output inside the approved palette while providing a predictable result for difficult image backgrounds.

### Complete Image Analysis

`analyzeImageColor(imageSrc)` combines image loading, canvas rendering, dominant-color extraction, and palette selection:

```mermaid
sequenceDiagram
    participant Caller as UI Caller
    participant Utility as Color Utility
    participant Image as Browser Image
    participant Canvas as Canvas Context
    Caller->>Utility: analyzeImageColor(imageSrc)
    Utility->>Image: Load with anonymous CORS mode
    Image-->>Utility: Image loaded
    Utility->>Canvas: Resize and draw image
    Canvas-->>Utility: Rasterized pixels
    Utility->>Utility: Extract dominant color
    Utility->>Utility: Select best palette contrast
    Utility-->>Caller: Promise<ColorPalette>
```

The image is rendered into a maximum dimension of `100` pixels before analysis. This reduces memory and processing cost while preserving enough information for a representative color.

The promise rejects when the image cannot be loaded, when a canvas context cannot be created, or when an exception occurs during processing. Cross-origin images must be served with headers that permit anonymous canvas use; otherwise browser security restrictions can prevent pixel access.

## Edge Color Extraction

`extractImageEdgeColorAsync(imageUrl)` extracts a representative color from the outer portion of an image. It is intended for background fills behind images in cards and email layouts.

The operation follows this flow:

```mermaid
flowchart TD
    Url["Image URL"] --> Environment{{"Browser Environment?"}}
    Environment -->|"No"| ServerFallback["Return #000000"]
    Environment -->|"Yes"| Load["Load Image"]
    Load --> Resize["Resize To At Most 50 Pixels"]
    Resize --> Edges["Inspect 15 Percent Edge Bands"]
    Edges --> Opaque["Ignore Transparent Pixels"]
    Opaque --> Bucket["Bucket Channels In Steps Of 32"]
    Bucket --> Average["Average Most Frequent Bucket"]
    Average --> Hex["Return Hex Color"]
    Load -->|"Error"| ErrorFallback["Return #000000"]
```

Important behavior includes:

- Server-side or non-browser execution resolves to `#000000` immediately.
- Images are loaded with anonymous CORS mode.
- The image is reduced to a maximum dimension of `50` pixels.
- Only a `15%` band around all four edges is considered.
- Transparent pixels are ignored.
- Colors are bucketed using a channel size of `32`.
- The most frequent bucket is averaged using its original pixel values.
- Missing canvas context, image-load failures, empty samples, and processing errors resolve to `#000000` rather than rejecting.

Unlike `analyzeImageColor`, this function is deliberately failure-tolerant and always resolves a string. Callers can therefore use it as a best-effort background-color enhancement without adding rejection handling.

## End-To-End Processing Model

The two image workflows share browser and canvas infrastructure but serve different presentation goals.

```mermaid
flowchart LR
    Source["Image Source"] --> DominantPath["Dominant Color Path"]
    Source --> EdgePath["Edge Color Path"]
    DominantPath --> SmallCanvas["100 Pixel Canvas"]
    SmallCanvas --> Dominant["Dominant RGB"]
    Dominant --> PaletteMatch["Contrast Match"]
    PaletteMatch --> PaletteOutput["ColorPalette"]
    EdgePath --> EdgeCanvas["50 Pixel Canvas"]
    EdgeCanvas --> EdgeBands["15 Percent Edge Bands"]
    EdgeBands --> EdgeOutput["Hex Background Color"]
```

## Public API Reference

| Function | Input | Output | Failure behavior |
| --- | --- | --- | --- |
| `hexToRgb` | Hexadecimal string | RGB tuple | Returns `[0, 0, 0]` for invalid input. |
| `getContrastRatio` | Two RGB tuples | Number | Pure calculation; does not throw for normal tuples. |
| `pickReadableTextColor` | Background hexadecimal string | `dark` or `light` | Invalid hexadecimal input is treated as black through `hexToRgb`. |
| `extractDominantColor` | `HTMLCanvasElement` | RGB tuple | Returns gray when no 2D context or usable opaque pixels are available. |
| `getBestContrastColor` | RGB tuple | `ColorPalette` | Falls back to the black palette entry when no candidate reaches `3:1`. |
| `analyzeImageColor` | Image URL string | `Promise<ColorPalette>` | Rejects on image, canvas, or processing failures. |
| `extractImageEdgeColorAsync` | Image URL string | `Promise<string>` | Resolves `#000000` for non-browser, loading, canvas, sampling, or processing failures. |

## Usage Patterns

### Selecting A Theme For A Known Background

```typescript
const theme = pickReadableTextColor(backgroundHex);

// Map the semantic result to the application's theme tokens.
const themeClass = theme === 'dark' ? 'theme-light' : 'theme-dark';
```

The exact class or token mapping belongs to the consuming UI component. The utility only determines which foreground family provides better contrast.

### Selecting A Palette Color From An Image

```typescript
const paletteColor = await analyzeImageColor(imageUrl);

badgeName = paletteColor.name;
badgeBackground = paletteColor.hex;
```

Use this path when the caller needs a constrained design-system color rather than the image's actual dominant color.

### Filling An Image Surround

```typescript
const edgeColor = await extractImageEdgeColorAsync(imageUrl);

cardStyle = { backgroundColor: edgeColor };
```

This path is appropriate when the surrounding fill should visually continue the image edge. It is not a substitute for contrast-aware foreground selection.

## Runtime And Performance Considerations

- `hexToRgb`, `getContrastRatio`, `pickReadableTextColor`, and `getBestContrastColor` are synchronous and do not access browser globals.
- `extractDominantColor`, `analyzeImageColor`, and `extractImageEdgeColorAsync` depend on browser canvas APIs.
- Image analysis intentionally downsizes images before reading pixels.
- Dominant-color extraction samples approximately 1,000 positions instead of processing each pixel at full resolution.
- Edge-color extraction uses a small canvas but scans the selected edge pixels directly.
- Image loading and canvas reads may be affected by CORS policy. Anonymous cross-origin loading does not bypass server restrictions.
- `extractImageEdgeColorAsync` is safe to call from rendering environments where `window` is unavailable because it returns its fallback color without touching browser APIs.

## Accessibility And Design-System Guidance

The module helps callers make contrast-aware choices, but accessibility remains a responsibility of the consuming component:

- Use `pickReadableTextColor` when choosing a semantic foreground theme for arbitrary backgrounds.
- Use `getBestContrastColor` when selecting among the approved Star palette colors.
- Do not treat a dominant image color as automatically readable text background.
- Keep the returned `dark` and `light` values mapped to theme tokens rather than hard-coded color literals.
- Validate the final composition when overlays, gradients, opacity, icons, or text sizes change the effective contrast.

## Error Handling And Fallbacks

The module uses two different error strategies based on caller intent:

- **Analytical promise:** `analyzeImageColor` rejects because callers may need to distinguish an unavailable image from a valid palette result.
- **Decorative enhancement:** `extractImageEdgeColorAsync` resolves a black fallback for all failure cases so card and email rendering can continue.
- **Synchronous parsing:** `hexToRgb` converts malformed input to black rather than raising an exception.
- **Canvas sampling:** `extractDominantColor` uses neutral gray when the canvas cannot provide a usable sample.

Callers should choose the API whose failure semantics match the importance of the color result in their UI.

## Testing Considerations

A focused test suite should cover:

1. Six-digit hexadecimal values with and without `#`.
2. Three-digit shorthand expansion, including mixed-case input.
3. Invalid hexadecimal input and its black fallback.
4. Symmetry and expected ordering of contrast ratios.
5. Dark-versus-light theme selection at both light and dark backgrounds.
6. Canvas context absence, transparent pixels, sampling, and color bucketing.
7. Palette selection and the `3:1` minimum contrast fallback.
8. Successful image loading and rendering.
9. Image-load, CORS, canvas-context, and server-environment fallbacks.
10. Edge-only sampling, including images with transparent borders.

Tests for image functions should mock `Image`, `document.createElement`, canvas contexts, image data, and browser globals so the behavior remains deterministic in non-browser test runners.

## Design Summary

Utils Color Analysis separates color mathematics from browser image processing while keeping both workflows aligned with the OpenFrame design system. Its main guarantees are predictable tuple and palette outputs, bounded image-processing work, semantic theme selection, and explicit fallback behavior for malformed input or unavailable browser capabilities.
