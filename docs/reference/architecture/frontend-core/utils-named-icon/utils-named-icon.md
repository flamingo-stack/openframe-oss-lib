# Utils Named Icon

The Utils Named Icon module provides the single icon-conversion boundary used when OpenFrame must represent an icon outside the normal React rendering path. It resolves a named icon to a dynamically loaded component that can be rendered by a server-side image renderer, and converts uploaded or library-backed entity icons into MCP-compatible `StandardIcon` records.

The module is implemented in `openframe-frontend-core/src/utils/named-icon.ts`. Its design keeps icon selection, theme-aware endpoint URLs, image metadata, and server-safe component rendering in one place so that non-React surfaces do not reproduce the icon rules independently.

[View the source file](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/named-icon.ts)

## Responsibilities

Utils Named Icon has four primary responsibilities:

- Resolve a logical icon name through the shared `iconRefFor` mapping.
- Dynamically load either a generated OpenFrame icon or a Lucide icon.
- Normalize icon props so CSS-dependent colors become concrete caller-provided colors when required by image rendering.
- Convert an `EntityIconValue` into one or more MCP `StandardIcon` image descriptors.

The module does not import React at runtime and does not expose a client-only module. It returns plain component functions and plain data structures, which allows a server image renderer or an MCP result builder to consume the same icon semantics used by the chat UI.

## Architecture Overview

```mermaid
flowchart TD
    Caller["Server renderer or MCP result"] --> NamedIcon["Utils Named Icon"]
    NamedIcon --> IconRef["iconRefFor mapping"]
    IconRef --> Generated["Generated icon loaders"]
    IconRef --> Lucide["Lucide dynamic icon imports"]
    Generated --> Loaded["LoadedNamedIcon"]
    Lucide --> HostTree["hostTree SVG expansion"]
    HostTree --> Loaded
    NamedIcon --> EntityValue["EntityIconValue"]
    EntityValue --> Upload["Uploaded image URL"]
    EntityValue --> Library["Library icon name"]
    Upload --> Standard["StandardIcon records"]
    Library --> Url["Theme-aware icon endpoint URLs"]
    Url --> Standard
```

The module has two related paths:

1. `loadNamedIcon` resolves and loads a component for rendering an icon image.
2. `entityIconImages` describes an icon as image URLs for consumers such as MCP tools, prompts, resources, or results.

Both paths use the same logical icon value, but they serve different output formats. The loader path produces a component and props; the image path produces serializable metadata.

## Core Components

### NamedIconProps

`NamedIconProps` extends the generated icon loader props with optional `secondaryColor` and `tertiaryColor` values. The additional colors support marks composed of multiple visual parts.

The effective inputs are:

| Property | Purpose |
| --- | --- |
| `size` | Icon edge length used by the renderer. |
| `color` | Primary caller-selected color. |
| `secondaryColor` | Optional color for a second icon part. |
| `tertiaryColor` | Optional color for a third icon part. |

### LoadedNamedIcon

`LoadedNamedIcon` is the result of a successful named-icon load:

- `Icon` is a `ComponentType<NamedIconProps>` from the generated icon set or a wrapper around a Lucide icon.
- `props` contains the size and resolved colors that should be passed to `Icon`.

A missing mapping, missing dynamic loader, or unsupported icon name produces `null` rather than throwing from the public loader function.

### StandardIcon

`StandardIcon` models the MCP icon shape used by tools, prompts, resources, and results:

- `src` is the image URL.
- `mimeType` identifies the image format when it can be determined.
- `sizes` describes advertised dimensions such as `96x96`.
- `theme` identifies whether the image is intended for a light or dark host surface.

## Named Icon Loading

The `loadNamedIcon` function accepts an icon name and a `{ size, color }` request. It first calls `iconRefFor`, which is the shared rule for translating a logical name into either a generated icon-set reference or a Lucide reference.

```typescript
const loaded = await loadNamedIcon('device', {
  size: 24,
  color: '#2563eb',
});

if (loaded) {
  const { Icon, props } = loaded;
  // Pass Icon and props to the server-side image renderer.
}
```

The resolution process is:

1. Return `null` immediately when `iconRefFor` returns no reference.
2. For a generated icon reference, load `ICON_LOADERS` and select the loader by `ref.set`.
3. Dynamically import and invoke the selected loader.
4. Build the component props with `propsOf`.
5. For a Lucide reference, load `lucide-react/dynamicIconImports` and select the loader by `ref.lucide`.
6. Wrap the loaded Lucide component in a plain component that passes its size and stroke color to `hostTree`.
7. Return the loaded component with its rendering props.

```mermaid
sequenceDiagram
    participant Caller as "Caller"
    participant Loader as "loadNamedIcon"
    participant Refs as "iconRefFor"
    participant Set as "Generated or Lucide loader"
    participant Tree as "hostTree"

    Caller->>Loader: "Request name, size, and color"
    Loader->>Refs: "Resolve logical name"
    alt "Generated icon reference"
        Loader->>Set: "Load icon set and selected icon"
        Set-->>Loader: "Generated component"
        Loader-->>Caller: "LoadedNamedIcon with normalized props"
    else "Lucide reference"
        Loader->>Set: "Load dynamic Lucide icon"
        Set-->>Loader: "Forward-ref component"
        Loader->>Tree: "Expand component to host SVG nodes"
        Tree-->>Loader: "Plain SVG tree component"
        Loader-->>Caller: "LoadedNamedIcon with size and color"
    else "No usable reference"
        Loader-->>Caller: "null"
    end
```

## Color Normalization

Generated icons can declare their own colors, but values such as `var(...)` and `currentColor` cannot be resolved reliably when the icon is rendered outside a browser page. The module therefore applies `concrete` during generated-icon prop construction:

- Values beginning with `#` are retained.
- Values beginning with `rgb` are retained.
- Other defined values are replaced with the caller's `color`.
- Undefined optional colors remain undefined.

`propsOf` applies the icon reference flags as follows:

| Reference state | Result |
| --- | --- |
| `oneColor` | Uses the caller color for both `color` and `secondaryColor`. |
| `ownColor` | Preserves concrete declared colors and replaces non-concrete colors with the caller color. |
| Neither flag | Uses the requested `size` and `color` directly. |

This behavior ensures that an icon keeps intentional literal colors while remaining visible and deterministic in a server-generated image.

## Lucide Server Rendering

Lucide icons are loaded dynamically and may be implemented as `forwardRef` components. The server image renderer used by this module does not call `forwardRef` or `memo` components in the same way as a browser React renderer. To bridge that difference, Utils Named Icon creates a wrapper component and calls `hostTree`.

`hostTree` recursively resolves the icon into host elements. `resolveNode` handles:

- Primitive values and empty nodes.
- Arrays of child nodes.
- Function components.
- Objects exposing a `render` method, such as forward-ref wrappers.
- Objects exposing an underlying `type` wrapper.
- Nested `children` until the tree consists of host tags such as `svg` and `path`.

The helper is intentionally limited to icon trees, which the source documents as hook-free. It is not a general React renderer or a replacement for browser reconciliation.

## Theme-Aware Icon URLs

`namedIconImageUrl` creates the endpoint URL for a library-backed icon:

```typescript
const src = namedIconImageUrl(
  'https://hub.example.test/api/icons',
  'device/server',
  'dark',
);
// https://hub.example.test/api/icons/device%2Fserver?theme=dark
```

The function removes trailing slashes from `iconsUrl`, URL-encodes the icon name, and appends the requested theme. It does not validate that `iconsUrl` is absolute; callers must provide an absolute URL when the resulting image leaves the page, such as in an MCP result.

`namedIconTheme` normalizes external theme input. Only the exact string `light` produces the light theme. Every other value, including `null`, `undefined`, and unknown strings, becomes `dark`. This default matches the chat's dark surfaces.

## Entity Icon Conversion

`entityIconImages` converts an `EntityIconValue` into `StandardIcon[]` using this precedence:

```mermaid
flowchart TD
    Start["Entity icon value"] --> Uploaded{{"Has uploaded URL?"}}
    Uploaded -->|"Yes"| Detect["Extract file extension"]
    Detect --> Mime["Add known MIME type when available"]
    Mime --> One["Return one uploaded StandardIcon"]
    Uploaded -->|"No"| Named{{"Has library name?"}}
    Named -->|"No"| Empty["Return empty array"]
    Named -->|"Yes"| Themes["Create light and dark URLs"]
    Themes --> Two["Return two themed StandardIcon records"]
```

### Uploaded Icons

When `icon.url` exists, the URL is returned as-is. The module examines the portion before query parameters or fragments, extracts the final extension, and recognizes these formats:

| Extension | MIME type |
| --- | --- |
| `png` | `image/png` |
| `jpg` or `jpeg` | `image/jpeg` |
| `svg` | `image/svg+xml` |
| `webp` | `image/webp` |
| `gif` | `image/gif` |

Unknown extensions are still returned, but without a `mimeType`. Uploaded icons do not receive generated dimensions or a theme because the source image is treated as the authoritative asset.

### Library Icons

When there is no uploaded URL but `icon.name` exists, the function creates two records: one for `light` and one for `dark`. Each record contains:

- A URL generated by `namedIconImageUrl`.
- `image/png` as its MIME type.
- A `96x96` size declaration.
- The corresponding `light` or `dark` theme.

`NAMED_ICON_PIXELS` is the shared endpoint edge size and currently equals `96` pixels.

### Empty Values

A missing icon, an icon without a URL, or an icon without a name produces an empty array. The function does not attempt to synthesize a fallback image.

## Data Flow

```mermaid
flowchart LR
    Value["EntityIconValue"] -->|"url"| UploadData["Source upload"]
    Value -->|"name"| NameData["Logical library name"]
    UploadData --> Metadata["Extension and MIME lookup"]
    NameData --> ThemeData["Light and dark URL generation"]
    Metadata --> Icons["StandardIcon[]"]
    ThemeData --> Icons
    Icons --> Mcp["MCP icons field"]

    Logical["Logical icon name"] --> Ref["IconRef"]
    Ref --> GeneratedRef["Generated icon set"]
    Ref --> LucideRef["Lucide dynamic import"]
    GeneratedRef --> Props["Normalized NamedIconProps"]
    LucideRef --> Svg["Plain host SVG tree"]
    Props --> Render["Server image renderer"]
    Svg --> Render
```

## Failure Handling and Edge Cases

- Unknown names return `null` from `loadNamedIcon` and do not cause a dynamic import attempt when no reference exists.
- A reference whose generated set or Lucide name has no loader also returns `null`.
- A nullish icon value returns no `StandardIcon` records.
- An uploaded URL with an unrecognized extension remains usable without MIME metadata.
- Trailing slashes in `iconsUrl` are normalized before URL construction.
- Icon names are encoded with `encodeURIComponent`, so reserved URL characters do not become path syntax.
- Any theme other than `light` is intentionally treated as `dark`.
- Generated icons use the requested caller color when their declared color cannot be represented outside a page.

## Integration Boundaries

Utils Named Icon depends on the frontend core icon contracts rather than on backend services directly:

- `iconRefFor` supplies the canonical logical-name resolution rule.
- The generated icon loader package supplies OpenFrame icon components.
- `lucide-react/dynamicIconImports` supplies optional Lucide components.
- `EntityIconValue` supplies the uploaded-URL or library-name input shape.
- MCP consumers receive the serializable `StandardIcon` output.

The module therefore acts as an adapter between frontend icon definitions and two non-browser consumers: a server-side image renderer and MCP-compatible metadata producers.

## Usage Guidance

Use `loadNamedIcon` when the caller needs to draw the icon itself, especially when rendering a named icon into an image. Use `entityIconImages` when the caller needs URLs and metadata rather than a component.

Keep the logical icon name flowing through `iconRefFor` instead of selecting generated or Lucide icons directly. This preserves the one-resolution rule and keeps chat rendering, server-generated images, and MCP icon metadata aligned.

When supplying an `iconsUrl`, use the host's absolute icon endpoint for any response that may be consumed outside the current page. Relative URLs can work for in-page rendering but are not portable in an MCP result.

## Public API Summary

| Export | Kind | Description |
| --- | --- | --- |
| `NamedIconProps` | Interface | Size and primary, secondary, or tertiary colors for a loaded icon. |
| `LoadedNamedIcon` | Interface | Component and normalized props returned by the loader. |
| `loadNamedIcon` | Async function | Loads a generated or Lucide icon by logical name. |
| `NAMED_ICON_PIXELS` | Constant | Endpoint icon size, currently `96`. |
| `NamedIconTheme` | Type | Allowed endpoint themes: `light` or `dark`. |
| `namedIconTheme` | Function | Normalizes an arbitrary theme value. |
| `StandardIcon` | Interface | MCP-compatible icon metadata. |
| `namedIconImageUrl` | Function | Builds a theme-specific library icon URL. |
| `entityIconImages` | Function | Converts an entity icon into standard image descriptors. |

## Design Summary

Utils Named Icon centralizes the boundary between logical icon identities and rendered or referenced images. It avoids duplicate icon rules, preserves explicit asset URLs, generates both host themes for library icons, makes generated colors safe for server rendering, and expands Lucide wrappers into plain SVG-compatible trees. Its small public surface provides a consistent icon contract across browser-independent rendering and MCP responses.
