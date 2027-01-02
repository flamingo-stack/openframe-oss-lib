# Utils Color Analysis

The Utils Color Analysis module provides browser-side utilities for classifying image colors, selecting readable foreground shades, and mapping image-derived colors to the OpenFrame design palette. It is implemented in the Frontend Core library and is intended for dynamic badges, image-backed cards, email backgrounds, and other UI surfaces that need a safe color decision without hard-coding per-image values.

The module exposes one public palette contract, `ColorPalette`, and a set of focused functions for parsing colors, calculating WCAG contrast, analyzing canvas pixels, and loading images for analysis.

## Module Scope

Utils Color Analysis is a presentation-layer utility. It does not persist data, call an API, or modify application state. Its browser-dependent operations use `Image`, `HTMLCanvasElement`, `document`, and canvas pixel access. Pure color calculations can be used independently of the browser runtime.

```mermaid
flowchart LR
    Consumer["UI consumer"] --> Analyzer["Utils Color Analysis"]
    Analyzer --> Pure["Color parsing and WCAG calculations"]
    Analyzer --> Canvas["Canvas pixel sampling"]
    Analyzer --> Palette["Design palette"]
    Canvas --> Decision["Readable color decision"]
    Pure --> Decision
    Palette --> Decision
```

## Responsibilities

- Define the supported Star design colors through `DESIGN_PALETTE`.
- Normalize full and shorthand hexadecimal colors into RGB channels.
- Calculate relative luminance and WCAG contrast ratios.
- Select a dark or light foreground theme for an arbitrary background.
- Estimate a dominant color from an image canvas while ignoring transparent pixels.
- Select the highest-contrast design palette color for an image-derived color.
- Load and downscale an image before analyzing its dominant color.
- Extract a representative color from image edges for background fills.
- Provide deterministic fallbacks when canvas access, image loading, or usable pixels are unavailable.

## Public API

### `ColorPalette`

`ColorPalette` is the module's shared palette representation:

| Property | Type | Description |
| --- | --- | --- |
| `name` | `string` | Stable palette name, such as `yellow`, `black`, or `gray`. |
| `hex` | `string` | CSS hexadecimal representation of the palette color. |
| `rgb` | `[number, number, number]` | Red, green, and blue channels in the range 0 through 255. |

### `DESIGN_PALETTE`

The fixed design palette contains three Star colors:

| Name | Hex | RGB |
| --- | --- | --- |
| `yellow` | `#FFC008` | `[255, 192, 8]` |
| `black` | `#161616` | `[22, 22, 22]` |
| `gray` | `#888888` | `[136, 136, 136]` |

Consumers should use the palette result rather than introducing arbitrary color literals. This keeps dynamically selected badge and image treatments aligned with the design system.

## Color Parsing and Contrast

### `parseHexColor`

`parseHexColor(hex)` accepts a three- or six-digit hexadecimal color, with or without a leading `#`. Three-digit values are expanded before parsing, so `#fc0` becomes the equivalent of `#ffcc00`. Invalid input returns `null`.

This function is the validation-aware primitive. It is useful when callers need to distinguish malformed input from a valid black color.

### `hexToRgb`

`hexToRgb(hex)` is a convenience wrapper around `parseHexColor`. It returns the parsed RGB tuple, or `[0, 0, 0]` when the input is invalid. The fallback makes downstream contrast calculations total, but callers that need input validation should call `parseHexColor` first.

### `relativeLuminance`

`relativeLuminance(r, g, b)` converts sRGB channels to linear light and applies the WCAG 2 weighting coefficients:

- Red: `0.2126`
- Green: `0.7152`
- Blue: `0.0722`

The result is a relative luminance value used by the contrast functions. The function expects channel values from 0 through 255.

### `luminanceContrast`

`luminanceContrast(a, b)` computes the WCAG contrast ratio from two relative luminance values. It orders the values so that the result is always between 1 and 21:

`(higher luminance + 0.05) / (lower luminance + 0.05)`

### `getContrastRatio`

`getContrastRatio(color1, color2)` combines RGB-to-luminance conversion with `luminanceContrast`. It is the main color-to-color comparison primitive used by palette selection and readable text selection.

## Readable Text Selection

`pickReadableTextColor(bgHex)` compares two theme-neutral text candidates against the supplied background:

- Dark candidate: `[26, 26, 26]`
- Light candidate: `[250, 250, 250]`

It returns `'dark'` when dark text has equal or better contrast; otherwise it returns `'light'`. The result is a semantic theme choice, not a literal CSS color. Callers map it to the active OpenFrame Design System theme, allowing the theme to provide the final tokens.

```mermaid
flowchart TD
    Input["Background hex"] --> Parse["Convert to RGB"]
    Parse --> Dark["Compare with dark candidate"]
    Parse --> Light["Compare with light candidate"]
    Dark --> Compare["Compare WCAG ratios"]
    Light --> Compare
    Compare --> Choice{{"Dark contrast at least light contrast?"}}
    Choice -->|"Yes"| DarkTheme["Return dark"]
    Choice -->|"No"| LightTheme["Return light"]
```

This separation is important: the utility decides readability, while the consumer applies the appropriate theme scope and design tokens.

## Dominant Color Analysis

### `extractDominantColor`

`extractDominantColor(canvas)` analyzes pixels from a canvas and returns an RGB tuple.

Processing steps:

1. Request a 2D rendering context.
2. Return fallback gray `[128, 128, 128]` if the context is unavailable.
3. Read the canvas pixel buffer.
4. Sample the buffer at an interval intended to produce approximately 1,000 samples.
5. Ignore pixels with alpha below `128`.
6. Bucket each channel to the nearest multiple of `32` to reduce noise.
7. Count bucket occurrences.
8. Return the most frequent bucket, or fallback gray when no usable pixels exist.

The result is an approximation rather than a precise average. Bucketing makes it resilient to small gradients and compression noise while limiting the amount of work for large images.

```mermaid
flowchart TD
    Canvas["Image canvas"] --> Context["Get 2D context"]
    Context --> Available{{"Context available?"}}
    Available -->|"No"| Gray["Return fallback gray"]
    Available -->|"Yes"| Pixels["Read image pixels"]
    Pixels --> Sample["Sample pixel grid"]
    Sample --> Alpha{{"Alpha at least 128?"}}
    Alpha -->|"No"| Skip["Skip pixel"]
    Alpha -->|"Yes"| Bucket["Round channels into 32-step buckets"]
    Bucket --> Count["Count bucket frequency"]
    Count --> Dominant["Return most frequent color"]
```

### `getBestContrastColor`

`getBestContrastColor(imageColor)` compares an RGB color with every entry in `DESIGN_PALETTE` and returns the palette entry with the highest WCAG contrast ratio. If the best ratio is below `3:1`, the function prefers the palette's `black` entry as a readability fallback.

The `3:1` threshold is an explicit minimum for this utility's dynamic color use case. It is not a replacement for checking the contrast requirements of a specific text size, UI component, or surrounding design treatment.

## Image Loading and Analysis

### `analyzeImageColor`

`analyzeImageColor(imageSrc)` returns a `Promise<ColorPalette>` and performs the complete image-to-palette workflow:

1. Create an `Image` instance.
2. Set `crossOrigin` to `anonymous` so compatible remote images can be read by canvas.
3. Load the image source.
4. Reject if the image fails to load.
5. Create a canvas and resize the image so its largest dimension is at most `100` pixels.
6. Draw the resized image to the canvas.
7. Extract its dominant RGB color.
8. Select the best-contrasting design palette color.
9. Resolve with the selected `ColorPalette`.

The operation can still fail when the source does not permit canvas access, when the image cannot be decoded, or when a browser cannot provide a 2D context. Consumers should handle the rejected promise.

```mermaid
sequenceDiagram
    participant Consumer as UI consumer
    participant Loader as Image loader
    participant Canvas as Canvas analyzer
    participant Palette as Palette selector
    Consumer->>Loader: analyzeImageColor(image source)
    Loader->>Loader: Load cross-origin image
    Loader->>Canvas: Draw image at max size 100
    Canvas->>Canvas: Sample pixels and find dominant color
    Canvas-->>Palette: Dominant RGB color
    Palette->>Palette: Compare against design palette
    Palette-->>Loader: ColorPalette result
    Loader-->>Consumer: Resolve promise
```

### `extractImageEdgeColorAsync`

`extractImageEdgeColorAsync(imageUrl)` returns a `Promise<string>` containing a hexadecimal color for image background fills. It is designed for email and card surfaces where the area behind an image should harmonize with the image's border or corners.

Processing behavior:

- On the server, where `window` is unavailable, return `#000000` immediately.
- Load the image with anonymous cross-origin mode.
- Downscale to a maximum dimension of `50` pixels.
- Inspect only a `15%` edge band around all four sides.
- Ignore pixels with alpha below `128`.
- Bucket channels into `32`-value ranges.
- Average the original channel values in the most frequent bucket.
- Format the average as a six-digit hexadecimal string.
- Return `#000000` for missing contexts, load errors, unusable pixels, or processing exceptions.

Unlike `extractDominantColor`, this function deliberately excludes the center of the image. That makes it appropriate for finding a fill color that visually continues the image boundary rather than describing the image's subject.

## End-to-End Processing Model

The module has two related but distinct image workflows:

```mermaid
flowchart LR
    Source["Image URL"] --> DominantPath["Dominant-color workflow"]
    Source --> EdgePath["Edge-color workflow"]
    DominantPath --> DownsampleA["Downscale to max 100 px"]
    DownsampleA --> Dominant["Find dominant sampled color"]
    Dominant --> Contrast["Choose design palette color"]
    Contrast --> Badge["Badge or theme treatment"]
    EdgePath --> DownsampleB["Downscale to max 50 px"]
    DownsampleB --> Edges["Analyze 15 percent edge band"]
    Edges --> Hex["Average winning bucket"]
    Hex --> Fill["Image background fill"]
```

## Runtime and Integration Considerations

### Browser Requirements

`analyzeImageColor`, `extractDominantColor`, and `extractImageEdgeColorAsync` rely on browser APIs. They should run in a client-side execution path. The edge-color function explicitly guards server execution, while `analyzeImageColor` assumes that `Image` and `document` are available.

### Cross-Origin Images

Setting `crossOrigin` does not by itself make an image canvas-readable. The image host must return compatible CORS headers. If the canvas becomes tainted, pixel access can throw; the edge-color workflow converts that failure into its black fallback, while the dominant-color workflow rejects its promise.

### Performance

Both image workflows reduce image dimensions before reading pixels. Dominant-color extraction also samples at an interval and buckets colors. Edge-color extraction uses a small canvas but visits each pixel in the edge band. These choices keep analysis suitable for UI decoration while avoiding full-resolution image processing.

### Theme Integration

`pickReadableTextColor` returns `'dark'` or `'light'`, and `getBestContrastColor` returns a named palette entry. Consumers should translate those semantic results into existing design-system classes or tokens. They should not bypass the design system by treating the results as a reason to introduce new one-off colors.

## Fallback and Error Behavior

| Function | Failure or empty-input behavior |
| --- | --- |
| `parseHexColor` | Returns `null` for malformed hexadecimal input. |
| `hexToRgb` | Returns `[0, 0, 0]` for malformed input. |
| `extractDominantColor` | Returns `[128, 128, 128]` when no 2D context or usable pixels are available. |
| `getBestContrastColor` | Returns black when no palette color reaches `3:1`, while preserving the best result when black is unavailable. |
| `analyzeImageColor` | Rejects when the image cannot load, the canvas context is unavailable, or processing throws. |
| `extractImageEdgeColorAsync` | Resolves `#000000` for server execution, load failures, unavailable canvas, empty samples, or processing errors. |

## Usage Guidance

- Use `parseHexColor` when invalid user or content input must be detected explicitly.
- Use `hexToRgb` when a safe RGB fallback is acceptable.
- Use `pickReadableTextColor` for theme selection over an arbitrary background.
- Use `analyzeImageColor` when a palette-defined badge or accent color is required.
- Use `extractImageEdgeColorAsync` when the output is a background fill around an image.
- Keep image analysis out of server-only modules unless the operation is guarded or deferred to the browser.
- Handle promise rejection from `analyzeImageColor` and do not assume remote images are canvas-readable.
- Preserve the semantic distinction between a palette color and a theme mode: palette selection chooses a design color, while text selection chooses a readable theme direction.

## Architectural Summary

Utils Color Analysis is a small, dependency-free boundary between raw image or color input and design-system-safe presentation decisions. Its pure functions provide reusable WCAG calculations, while its browser adapters perform bounded image inspection. The module's explicit fallbacks make decorative features degrade predictably, and its semantic return values let consuming components apply their own theme and rendering policies.
