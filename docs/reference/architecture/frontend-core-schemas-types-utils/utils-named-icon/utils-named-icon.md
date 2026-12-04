# Utils Named Icon

The Utils Named Icon module provides the non-React rendering boundary for named and uploaded icons in the OpenFrame frontend core library. It converts an icon value into either a lazily loaded component and drawing properties or one or more MCP-compatible image descriptors.

The module is intentionally small but serves two related surfaces:

- **Server-side icon rendering:** `loadNamedIcon` resolves a library name through the shared icon reference registry, loads the generated icon or Lucide implementation, and returns a plain component plus concrete drawing properties.
- **MCP icon metadata:** `entityIconImages` converts an uploaded image or library icon into standard `Icon` records, including MIME type, dimensions, theme, and an absolute endpoint URL supplied by the caller.

The implementation is in [`openframe-frontend-core/src/utils/named-icon.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/named-icon.ts). It is published as part of the `@flamingo-stack/openframe-frontend-core` package.

## Purpose And Scope

`Utils Named Icon` centralizes icon behavior for surfaces that cannot rely on the normal React rendering path. Its comments establish a single source of truth beside the React `EntityIcon` renderer: uploaded icon values remain their original image, while named icons are resolved through the host icon endpoint or the same icon reference rules used by chat.

The module does not own icon registration, icon artwork, HTTP routing, or React page rendering. Instead, it consumes:

- `EntityIconValue` for the input value that may contain an uploaded `url` or a library `name`.
- `IconRef` and `iconRefFor` for the canonical mapping from a name to a generated icon set, a Lucide icon, or no icon.
- Generated `ICON_LOADERS` for dynamically importing generated icon components.
- Lucide's dynamic import registry for dynamically importing Lucide implementations.

## Architecture Overview

```mermaid
flowchart LR
    Caller["Server Image Renderer or MCP Producer"] --> NamedIcon["Utils Named Icon"]
    NamedIcon --> RefResolver["iconRefFor"]
    NamedIcon --> EntityValue["EntityIconValue"]
    RefResolver --> Generated["Generated Icon Loaders"]
    RefResolver --> Lucide["Lucide Dynamic Icon Imports"]
    NamedIcon --> ImageMetadata["StandardIcon Records"]
    Generated --> Loaded["LoadedNamedIcon"]
    Lucide --> Loaded
    ImageMetadata --> Mcp["MCP Icon Consumers"]
    Loaded --> Renderer["Server-Side Image Renderer"]
```

### Module Boundary

The module exposes data contracts and pure URL/theme helpers together with one asynchronous loading operation:

| Export | Role |
| --- | --- |
| `NamedIconProps` | Drawing properties for a loaded icon, including optional secondary and tertiary colors. |
| `LoadedNamedIcon` | A component and the properties required to draw it. |
| `loadNamedIcon` | Resolves and lazily loads a named icon. |
| `NAMED_ICON_PIXELS` | Standard library-icon endpoint edge length, set to `96`. |
| `NamedIconTheme` | Theme union containing `light` and `dark`. |
| `namedIconTheme` | Normalizes an external theme value to the supported union. |
| `StandardIcon` | MCP-compatible image metadata shape. |
| `namedIconImageUrl` | Builds a theme-specific library-icon endpoint URL. |
| `entityIconImages` | Converts an entity icon value into standard image metadata. |

## Core Components

### Named Icon Props

`NamedIconProps` extends the generated icon loader properties and adds two optional colors:

- `secondaryColor` supports multi-part icon artwork.
- `tertiaryColor` supports a third independently colored part.

The primary `color` and `size` values come from the caller. A generated icon may therefore be drawn at the requested size without requiring the caller to know the implementation's internal artwork structure.

### Loaded Named Icon

`LoadedNamedIcon` packages the result of successful name resolution:

- `Icon` is a component suitable for the server image-rendering path.
- `props` is a `NamedIconProps` object prepared for that component.

Returning these values together prevents callers from having to repeat color policy or distinguish generated icons from Lucide icons.

### Standard Icon

`StandardIcon` describes an image for MCP tools, prompts, resources, or results:

- `src` is the image URL.
- `mimeType` is optional and is inferred for recognized upload extensions or fixed for generated endpoint images.
- `sizes` contains image dimensions when known.
- `theme` identifies whether an image is intended for a light or dark host surface.

## Named Icon Loading

`loadNamedIcon` accepts an optional icon name and a required `{ size, color }` drawing request. It returns a promise because both generated and Lucide implementations are loaded dynamically.

```mermaid
flowchart TD
    Start["Receive icon name, size, and color"] --> Resolve["Resolve name with iconRefFor"]
    Resolve --> HasSet{{"Generated set present?"}}
    HasSet -->|"Yes"| LoadSet["Import generated ICON_LOADERS"]
    LoadSet --> FindSet["Find loader for ref.set"]
    FindSet --> SetLoader{{"Loader exists?"}}
    SetLoader -->|"No"| NoIcon["Return null"]
    SetLoader -->|"Yes"| LoadGenerated["Load generated component"]
    LoadGenerated --> BuildProps["Build props from icon reference"]
    HasSet -->|"No"| HasLucide{{"Lucide name present?"}}
    HasLucide -->|"Yes"| LoadLucide["Import Lucide dynamicIconImports"]
    LoadLucide --> FindLucide["Find Lucide loader"]
    FindLucide --> LucideLoader{{"Loader exists?"}}
    LucideLoader -->|"No"| NoIcon
    LucideLoader -->|"Yes"| WrapLucide["Wrap plain SVG tree"]
    WrapLucide --> ReturnLucide["Return component and size/color props"]
    HasLucide -->|"No"| NoIcon
    BuildProps --> ReturnGenerated["Return component and prepared props"]
```

The resolution order is significant:

1. `iconRefFor` supplies the canonical reference.
2. A reference with `set` uses the generated icon loader map.
3. A reference with `lucide` uses `lucide-react/dynamicIconImports`.
4. A missing reference, missing loader, or unsupported name returns `null` rather than throwing from the utility.

### Generated Icon Path

For a generated icon, the function imports `ICON_LOADERS`, selects the loader keyed by `ref.set`, awaits the component, and casts it to `ComponentType<NamedIconProps>`. The `propsOf` helper then applies the reference's color policy.

- `oneColor` assigns the requested caller color to both `color` and `secondaryColor`.
- `ownColor` preserves concrete hexadecimal or RGB colors declared by the reference and replaces non-concrete values such as CSS variables or `currentColor` with the caller's color.
- A reference without either flag receives only the requested `size` and `color`.

This policy makes generated icons safe to render outside a browser page, where CSS variables and inherited `currentColor` may not exist.

### Lucide Path

Lucide icons are also loaded dynamically, but Lucide components use `forwardRef`. The server image renderer used by this boundary does not call `forwardRef` components directly. The module therefore creates a small plain component that invokes the Lucide implementation with `size` and `color`, then passes the resulting tree to `hostTree`.

`hostTree` and `resolveNode` recursively reduce an icon tree until it contains host elements such as `svg` and `path`:

1. Primitive values are returned unchanged.
2. Arrays are traversed item by item.
3. Function components are invoked with their props.
4. Wrapper objects exposing `render` are rendered with a null ref.
5. Wrapper objects exposing `type` are unwrapped.
6. Children are recursively resolved.

This traversal is deliberately limited to icon trees, which are expected not to use hooks. It is not a general React renderer.

## Entity Icon Image Conversion

`entityIconImages` converts an `EntityIconValue` into MCP `StandardIcon` records. The uploaded-image branch takes precedence over the named-icon branch.

```mermaid
flowchart TD
    Input["EntityIconValue and iconsUrl"] --> Uploaded{{"Uploaded URL present?"}}
    Uploaded -->|"Yes"| Extension["Read URL extension without query or hash"]
    Extension --> Mime["Infer known MIME type"]
    Mime --> UploadRecord["Return one record for original URL"]
    Uploaded -->|"No"| Named{{"Library name present?"}}
    Named -->|"No"| Empty["Return empty list"]
    Named -->|"Yes"| Themes["Create light and dark records"]
    Themes --> Url["Build encoded endpoint URL"]
    Url --> NamedRecords["Return two themed PNG records"]
```

### Uploaded Icons

If `icon.url` exists, the function returns exactly one record whose `src` is the original URL. It inspects only the URL path, excluding query parameters and fragments, and recognizes these extensions:

| Extension | MIME type |
| --- | --- |
| `png` | `image/png` |
| `jpg` or `jpeg` | `image/jpeg` |
| `svg` | `image/svg+xml` |
| `webp` | `image/webp` |
| `gif` | `image/gif` |

Unknown extensions remain valid: the record is returned without a `mimeType`. The utility does not fetch, validate, transform, or rewrite uploaded URLs.

### Library Icons

If there is no upload but `icon.name` exists, the function returns two records, one for each supported theme. Each record has:

- A URL from `namedIconImageUrl`.
- `image/png` as its MIME type.
- A `96x96` size declaration from `NAMED_ICON_PIXELS`.
- Its corresponding `light` or `dark` theme.

If neither a URL nor a name exists, the result is an empty array.

`namedIconImageUrl` removes trailing slashes from `iconsUrl`, URL-encodes the icon name, and appends the theme query parameter:

```text
<iconsUrl>/<encoded-name>?theme=light
<iconsUrl>/<encoded-name>?theme=dark
```

The caller must provide an absolute `iconsUrl` whenever the resulting records leave the page, such as in an MCP result. The utility does not enforce that requirement because it has no knowledge of the deployment environment.

## Theme Normalization

`namedIconTheme` accepts a nullable string and returns the supported `NamedIconTheme` union:

- Exactly `light` returns `light`.
- Every other value, including `null`, `undefined`, empty strings, and unknown strings, returns `dark`.

The dark fallback matches the chat's default surface behavior and prevents unrecognized external input from producing an invalid theme.

## End-To-End Data Flow

```mermaid
sequenceDiagram
    participant Consumer as Image or MCP Consumer
    participant Utility as Utils Named Icon
    participant Resolver as Icon Reference Registry
    participant Loader as Dynamic Icon Loader
    participant Renderer as Image Renderer

    Consumer->>Utility: Resolve name or convert EntityIconValue
    Utility->>Resolver: iconRefFor(name)
    Resolver-->>Utility: Generated, Lucide, or empty reference
    alt Generated icon
        Utility->>Loader: Load generated component
        Loader-->>Utility: Component
        Utility-->>Consumer: LoadedNamedIcon with prepared colors
    else Lucide icon
        Utility->>Loader: Load Lucide component
        Loader-->>Utility: Forward-ref component
        Utility-->>Consumer: Plain SVG-tree wrapper
    else MCP image metadata
        Utility-->>Consumer: Themed StandardIcon records
    end
    Consumer->>Renderer: Render loaded icon when needed
    Renderer-->>Consumer: Host SVG or image output
```

## Dependency And Integration Model

```mermaid
flowchart TD
    Entity["EntityIconValue"] --> Images["entityIconImages"]
    Runtime["iconsUrl Runtime Configuration"] --> Images
    Images --> Endpoint["Host Icon Endpoint URLs"]
    Names["Icon Name"] --> Refs["iconRefFor"]
    Refs --> GeneratedMap["ICON_LOADERS"]
    Refs --> LucideMap["dynamicIconImports"]
    GeneratedMap --> Load["loadNamedIcon"]
    LucideMap --> Load
    Load --> ServerRender["Server Image Rendering"]
    Endpoint --> McpResult["MCP Result Icons"]
```

The module's most important integration contract is consistency: `iconRefFor` determines what a name means for both the loaded server-rendering path and the host endpoint path. Callers should not independently map names to generated or Lucide icons.

## Operational Characteristics

### Lazy Loading

Icon implementations are imported only after a matching reference is found. This keeps the initial bundle smaller and avoids loading every generated or Lucide icon for callers that use only a few names.

### Failure Behavior

The utility uses a null or empty-result contract rather than throwing for ordinary resolution failures:

- `loadNamedIcon` returns `null` for an absent name, an absent loader map entry, or an unknown reference.
- `entityIconImages` returns `[]` for a missing URL and name.
- Unknown upload extensions produce an image record without an inferred MIME type.
- Invalid theme strings normalize to `dark`.

Dynamic import failures outside these handled cases are not caught by the module and may reject the `loadNamedIcon` promise.

### Security And URL Handling

Library names are passed through `encodeURIComponent` before being placed in endpoint paths. The base endpoint is normalized only by removing trailing slashes; it is not validated or restricted to a particular host. Applications must therefore provide a trusted, appropriate `iconsUrl`.

Uploaded URLs are preserved as supplied. Any trust, access-control, or content-security policy for those URLs belongs to the consuming application or MCP transport.

## Usage Guidance

Use `loadNamedIcon` when a caller needs to render a named icon as a component outside the ordinary client React path:

```typescript
const loaded = await loadNamedIcon(iconName, { size: 24, color: '#64748b' });

if (loaded) {
  const { Icon, props } = loaded;
  // Pass Icon and props to the server-side image renderer.
}
```

Use `entityIconImages` when producing MCP-compatible icon metadata:

```typescript
const icons = entityIconImages(entityIcon, 'https://example.test/api/icons');
```

For library names, callers should retain both returned themed records so clients can select the image appropriate for their surface. For uploaded images, callers should treat the single returned record as the authoritative source.

## Testing Considerations

Tests for this module should cover behavior rather than implementation details:

- Name resolution returning `null` for absent or unknown names.
- Generated icons using the correct loader key and color policy.
- One-color references assigning both primary and secondary colors.
- Own-color references preserving hexadecimal and RGB values while replacing CSS-dependent values.
- Lucide icons being converted into a host SVG tree.
- URL encoding and trailing-slash normalization in `namedIconImageUrl`.
- Theme normalization for `light`, `dark`, and unknown values.
- MIME inference with query strings, fragments, uppercase extensions, and unknown extensions.
- Two themed `96x96` PNG records for named entity icons.
- Empty output for an entity icon without a URL or name.

## Maintenance Notes

Changes to icon-name resolution should be made through the shared icon reference registry rather than by adding a second mapping in this module. Changes to generated icon props should preserve the distinction between concrete colors and CSS-dependent values, because server-rendered images do not have page-level CSS context.

If the MCP icon contract changes, update `StandardIcon`, the themed named-image branch, and the endpoint URL contract together. If the server image renderer gains support for `forwardRef` or other React wrappers, the `hostTree` compatibility layer can be reconsidered, but it should remain limited to icon rendering unless a general renderer is intentionally introduced.

## Related Module Context

`Utils Named Icon` is part of the frontend core utility and schema surface. Its direct conceptual neighbors in the supplied module tree include the icon image/layout utilities, tool icon UI utilities, and the broader frontend core components. No additional module documentation links are included here because those files were not verified as present in this documentation run.
