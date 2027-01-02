# Screen Loading And Contracts

The Screen Loading And Contracts module defines the contract and runtime behavior for product-demo screens in the Frontend Core library. It combines a registry-driven screen loader, stable loading states, responsive frame layouts, and a shared component contract so a demo screen can be displayed before its implementation code has finished downloading.

The module is intentionally small but sits at an important boundary: the product-demo shell controls presentation and loading, while each screen owns its product-specific view and fixture data. The provided implementation covers the generic `ProductScreen` host, the shared `ProductScreenViewProps` contract, and the Devices screen implementation.

## Module Scope

The module is located under `openframe-frontend-core/src/components/product-demo` and consists of three core contracts and implementations:

| Component | Responsibility |
| --- | --- |
| `ProductScreenProps` | Public props for the generic screen host, including screen identity, compact mode, label, height, and frame options. |
| `ProductScreenViewProps` | Common props accepted by every lazily loaded product screen. |
| `DevicesScreenViewProps` | Devices-specific props for fixture rows, filtering, result counts, loading, and compact rendering. |
| `ProductScreen` | Loads a registered screen, selects its layouts, and keeps its loading view stable until the screen arrives. |
| `DevicesScreenView` | Renders the Devices product page in grid and card forms using a shared panel component. |

The module depends on surrounding Frontend Core product-demo and UI capabilities:

- The product-demo cast provider determines whether the host has enough context to render the product screen.
- The product-screen registry supplies the asynchronous loader for each `ProductScreenKey`.
- Screen labels and loading components come from the product-demo screen metadata modules.
- `ProductScreenFrame` measures and presents responsive layouts.
- `LoadingWhen`, `useLoadingScope`, and `UnifiedSkeleton` coordinate loading visuals.
- The Devices feature supplies `DevicesPanelView`, device row types, filters, and toolbar state.
- Shared demo fixtures supply the number of rows used by the Devices search result.

## Architectural Overview

`ProductScreen` is an orchestration boundary rather than a product screen itself. It receives a screen key, asks the registry for the corresponding module, and hands the resolved component to `ProductScreenFrame`. Until the module is ready, it renders either a screen-specific loading component or a generic skeleton using the same frame dimensions and layout rules.

```mermaid
flowchart LR
    Host["Product Demo Host"] --> ProductScreen["ProductScreen"]
    ProductScreen --> Cast["Product Demo Cast Provider"]
    ProductScreen --> Scope["Loading Scope"]
    ProductScreen --> Registry["Product Screen Registry"]
    ProductScreen --> Frame["Product Screen Frame"]
    Registry --> Loaded["Loaded Screen Component"]
    Frame --> Loading["Screen Loading View"]
    Frame --> Screen["Product Screen View"]
    Screen --> Fixture["Demo Fixture Data"]
    Screen --> Feature["Product Feature Components"]
```

The module does not fetch business data. Its loading behavior is concerned with screen code and presentation context. Product-specific data is passed into screen views through props or fixtures, as shown by `DevicesScreenView`.

## Screen Component Contract

Every registered product screen conforms to `ProductScreenComponent`, which is a React component type accepting `ProductScreenViewProps`.

```typescript
export interface ProductScreenViewProps {
  compact?: boolean;
}

type ProductScreenComponent = ComponentType<ProductScreenViewProps>;
```

The `compact` flag is the only universal screen input. It means that the screen should use its narrow rendering: fewer columns, hidden secondary panels, or other screen-specific reductions. The contract deliberately does not prescribe data, loading, or navigation props. Those concerns remain local to the screen implementation and its fixture integration.

### Product Screen Host Props

`ProductScreenProps` extends the frame props while removing frame-controlled `layouts`, `label`, and `height`. The host reconstructs those values from the selected screen and its own options.

| Prop | Meaning |
| --- | --- |
| `screen` | Required `ProductScreenKey` used to select the loader, label, loading view, and layout thresholds. |
| `compact` | Requests the short, narrow rendering rather than the normal full rendering. Defaults to `false`. |
| `label` | Optional label override. If omitted, the label comes from `PRODUCT_SCREEN_LABELS`. |
| `height` | Optional frame height override. Otherwise the host uses the normal or compact height constant. |
| Remaining frame props | Passed through to `ProductScreenFrame`, except for the values owned by the host. |

The two default frame heights are exported constants:

- `PRODUCT_SCREEN_HEIGHT` is `440` for the normal rendering.
- `PRODUCT_SCREEN_COMPACT_HEIGHT` is `300` for the compact rendering.

Keeping these dimensions as constants gives the loading state and loaded screen the same outer box, avoiding a visible size change when code arrives.

## Loading Lifecycle

The loading lifecycle has two independent gates:

1. The screen's React module must be available.
2. The product-demo cast must be available and the page must not still be in a loading scope.

`ProductScreen` calls `useScreenCode` on every render. The hook only starts a loader when the host is outside a loading scope and the selected screen has not already been loaded. The loader result is stored in the module-level `LOADED_SCREENS` map. Once stored, the component is retained for the lifetime of the page so returning to a previously shown screen does not download it again.

```mermaid
flowchart TD
    Mount["ProductScreen Mounts"] --> ScopeCheck{"Inside Loading Scope?"}
    ScopeCheck -->|"Yes"| ScopeLoading["Keep Loading State, Do Not Fetch"]
    ScopeCheck -->|"No"| CacheCheck{"Screen In Loaded Cache?"}
    CacheCheck -->|"Yes"| RenderReady["Render Cached Screen"]
    CacheCheck -->|"No"| StartFetch["Invoke Registry Loader"]
    StartFetch --> Pending["Render Stable Loading View"]
    Pending --> ModuleArrives["Module Resolves"]
    ModuleArrives --> CacheModule["Store Default Component"]
    CacheModule --> Rerender["Trigger State Update"]
    Rerender --> RenderReady
    ScopeLoading --> ScopeEnds["Loading Scope Ends"]
    ScopeEnds --> ScopeCheck
```

### Why Loading Is Not Suspense-Based

The implementation intentionally avoids using Suspense for screen code. The frame keeps the same loading view mounted until the module arrives, rather than replacing a fallback tree and mounting the loading tree again. This prevents the double-loading effect described in the source comments and keeps the first paint visually consistent with the subsequent loading state.

`useScreenCode` also guards against stale updates. Its effect sets a `live` flag and only triggers the local state update while the component remains mounted for the same request. The module is still placed into `LOADED_SCREENS` when the promise resolves, but an unmounted host is not asked to re-render.

### Loading Scope Behavior

`useLoadingScope` identifies a page-level loading state. While that state is active:

- `useScreenCode` receives `false` for its fetch argument.
- No screen loader is invoked.
- The host renders `ScreenLoading` even if the screen is already absent from the cache.
- The frame can measure and display its loading representation without starting a page-specific code fetch.

The cast provider is a second gate. If `useProductDemoCasts()` returns `null`, the screen also remains in loading mode. This keeps product-demo screens from rendering before the identity and demo context required by the frame are available.

## Loading View Selection

`ScreenLoading` looks up a screen-specific component in `PRODUCT_SCREEN_LOADING`. If the registry has a loading component, it receives the same `compact` value that the eventual screen will receive. If no screen-specific component is registered, the module uses `UnifiedSkeleton` with a full-width, full-height class.

This produces a consistent fallback policy:

```mermaid
flowchart LR
    LoadingRequest["Screen Loading Requested"] --> LoadingRegistry["PRODUCT_SCREEN_LOADING"]
    LoadingRegistry --> HasCustom{"Custom Loading View Exists?"}
    HasCustom -->|"Yes"| Custom["Render Screen-Specific Loading View"]
    HasCustom -->|"No"| Generic["Render Unified Skeleton"]
    Custom --> Scope["Wrap In LoadingWhen"]
    Generic --> Scope
    Scope --> FrameBox["Use The Product Screen Frame Box"]
```

`LoadingWhen loading` marks the rendered content as loading regardless of whether the content is a custom screen skeleton or the generic fallback. The `compact` flag is preserved so loading layout and loaded layout can make the same responsive choices.

## Responsive Layout Contracts

The host supplies `ProductScreenFrame` with one or two `ProductScreenLayout` entries. Each layout contains rendered children and a width at which that rendering is appropriate.

### Normal Rendering

For a normal screen, `layoutsOf` returns:

1. A full rendering at the screen's minimum readable width.
2. A narrow rendering at `PRODUCT_SCREEN_READABLE_WIDTH`.

The full rendering uses a screen-specific minimum where necessary:

| Screen key | Minimum layout width |
| --- | ---: |
| `devices` | `1120` |
| `logs` | `1360` |
| `software-update` | `1400` |
| `scripts` | `1400` |
| Other screens | `PRODUCT_SCREEN_READABLE_WIDTH` |

These thresholds protect layouts that become unreadable when scaled below their intended width. For example, the Devices screen needs enough room for its customer column, while the Logs, Software Update, and Scripts screens have multi-column or scheduling layouts that require wider presentation boxes.

### Compact Rendering

For `compact={true}`, `layoutsOf` returns a narrow card layout beginning at `PRODUCT_SCREEN_NARROW_UNDER`. The `remote-session` screen has an additional phone layout at width `380`, beginning at `0`. This allows a phone-sized card to scale a complete remote-session rendering rather than exposing only the top of a wider unscaled layout.

```mermaid
flowchart TD
    LayoutRequest["Select Screen Layouts"] --> CompactCheck{"Compact Requested?"}
    CompactCheck -->|"No"| FullLayout["Full View At Screen Minimum Width"]
    FullLayout --> NarrowLayout["Narrow View At Readable Width"]
    CompactCheck -->|"Yes"| CardLayout["Narrow Card From Narrow Threshold"]
    CardLayout --> RemoteCheck{"Remote Session?"}
    RemoteCheck -->|"Yes"| PhoneLayout["Additional Phone Layout At 380px"]
    RemoteCheck -->|"No"| Frame["Product Screen Frame"]
    PhoneLayout --> Frame
    NarrowLayout --> Frame
    Frame --> Render["Scale Or Select The Best Layout"]
```

Both layout entries are built with the same render callback. That callback receives the target compactness and chooses either the loading view or the loaded screen. As a result, loading and loaded states share the same responsive layout contract.

## Devices Screen Contract

`DevicesScreenView` is a concrete implementation of the shared product screen contract. It renders a Devices search result with a fixed query and fixture-backed rows.

Its public props are:

| Prop | Meaning |
| --- | --- |
| `compact` | Selects the narrow presentation and hides the organization column. Defaults to `false`. |
| `devices` | Device rows to display. Defaults to an empty list. |
| `deviceFilters` | Optional device filter state passed to `DevicesPanelView`. |
| `totalCount` | Optional total result count. |
| `loading` | Requests the Devices panel's own loading state. Defaults to `false`. |

The screen defines `DEVICES_SEARCH_QUERY` as `Windows` and builds a toolbar from `IDLE_DEVICES_TOOLBAR` with that search value. It intentionally omits the page header and row menu because the surrounding product-demo composition supplies the context and the demo image does not need closed-menu affordances.

### Devices Responsive Forms

The component renders both forms in the DOM:

- A grid form uses `tableLayout="grid"` and becomes visible at the content `md` breakpoint.
- A cards form uses `tableLayout="cards"` and is visible below that breakpoint.

This approach means the server-rendered markup already contains the appropriate forms, while CSS visibility selects the form matching the frame content width. The frame is non-scrolling, so the table form must fit within the layout width rather than relying on horizontal scrolling.

```mermaid
flowchart LR
    DevicesScreen["DevicesScreenView"] --> Toolbar["Windows Search Toolbar"]
    DevicesScreen --> Rows["Fixture Device Rows"]
    DevicesScreen --> Grid["Grid Table Form"]
    DevicesScreen --> Cards["Phone Card Form"]
    Grid --> Breakpoint["Content Medium Breakpoint"]
    Cards --> Breakpoint
    Breakpoint --> Visible["One Visible Form"]
    DevicesScreen --> Panel["DevicesPanelView"]
    Panel --> Loading["Panel Loading State"]
    Panel --> Results["Search Result Rows"]
```

`pageSize` is set to `DEMO_FLEET_SEARCH_ROWS`. This is a deliberate demo contract: the component presents the search answer supplied by the fixture rather than simulating the product page's normal pagination behavior.

## Component Interaction During Rendering

The following sequence describes a normal first render followed by code arrival.

```mermaid
sequenceDiagram
    participant Host as Product Demo Host
    participant Screen as ProductScreen
    participant Scope as Loading Scope
    participant Registry as Screen Registry
    participant Frame as Product Screen Frame
    participant View as Loaded Screen View

    Host->>Screen: Provide screen key and frame props
    Screen->>Scope: Read loading scope
    Screen->>Screen: Read product-demo cast context
    Screen->>Registry: Start screen loader when outside loading scope
    Screen->>Frame: Provide label, height, and layout callback
    Frame->>Screen: Render loading layout while module is pending
    Screen-->>Frame: Render custom loading view or unified skeleton
    Registry-->>Screen: Resolve screen module
    Screen->>Screen: Cache module default component
    Screen->>Frame: Re-render with loaded component
    Frame->>View: Create screen with compact flag
    View-->>Frame: Render fixture-backed product view
```

The important invariant is that `ProductScreenFrame` is present in both states and receives the same label, height, and layout structure. Only the content inside each layout changes from loading representation to product screen.

## State And Data Flow

There are three kinds of state in this module:

1. **Persistent module cache**: `LOADED_SCREENS` maps a `ProductScreenKey` to its loaded `ProductScreenComponent` for the page lifetime.
2. **Local arrival state**: `useScreenCode` keeps a numeric state value solely to force a re-render after a module is cached.
3. **Input and context state**: props, loading scope, and product-demo casts determine whether a screen can be fetched and rendered.

```mermaid
flowchart TD
    Props["ProductScreen Props"] --> Key["Product Screen Key"]
    Key --> Loader["Registry Loader"]
    Loader --> Cache["Loaded Screens Cache"]
    Cache --> Component["Screen Component"]
    Scope["Loading Scope"] --> Gate["Fetch And Render Gate"]
    Cast["Product Demo Cast"] --> Gate
    Gate --> LoadingView["Loading View"]
    Gate --> Component
    Component --> Layouts["Responsive Layouts"]
    LoadingView --> Layouts
    Layouts --> ProductFrame["Product Screen Frame"]
```

No business-data mutation is performed here. A screen such as `DevicesScreenView` receives data through its props and delegates display behavior to feature components.

## Design Invariants

Maintainers should preserve the following invariants when adding or changing screens:

- Every registered screen must accept `ProductScreenViewProps` and honor `compact` consistently.
- Loading and loaded renderings must fit the same frame dimensions.
- A loading scope must not trigger screen-code fetching.
- Screen loaders must be accessed through `PRODUCT_SCREEN_LOADERS`, not through ad hoc imports in `ProductScreen`.
- Loaded modules must be cached by `ProductScreenKey` so revisiting a screen is immediate.
- Asynchronous completion must not update an unmounted host.
- Screen-specific loading components should use the same compactness semantics as their loaded screen.
- Minimum layout widths should protect readability, not merely mirror arbitrary viewport widths.
- Compact views should remove or simplify secondary content that cannot fit the card or phone composition.
- Product-specific data and feature behavior belong in the screen implementation, not in the generic host.

## Extension Workflow

To add a new product-demo screen, a maintainer generally needs to:

1. Define the screen component using `ProductScreenViewProps` or a compatible extension.
2. Register its asynchronous loader in the product-screen registry.
3. Add a user-facing label in the screen-label registry.
4. Decide whether a custom loading component is needed in the screen-loading registry.
5. Add minimum-width or phone-width overrides only when the screen has a documented readability requirement.
6. Implement both normal and compact rendering behavior.
7. Verify that the loading view and loaded screen preserve the same major geometry.
8. Supply fixture data through the product-demo fixture layer rather than coupling the generic host to feature data.

The Devices screen demonstrates the final steps: it consumes fixture rows, provides a fixed search toolbar, switches between grid and card forms, and hides the organization column for compact rendering.

## Operational Considerations

### Performance

The module defers screen code until the host is mounted outside a page loading scope. The module-level cache avoids repeated downloads and makes previously visited screens render without another registry request. The render path does not create a dynamically loaded component until it has been stored in `LOADED_SCREENS`.

### Visual Stability

The frame height constants, shared layout callback, and stable loading view prevent layout shifts during code loading. A screen-specific skeleton is preferred when the loaded screen has distinctive geometry; otherwise, the full-frame `UnifiedSkeleton` provides a safe fallback.

### Responsive Correctness

Because the frame cannot rely on scrolling inside the product-demo picture, minimum widths are part of the screen contract. A new screen should be tested at its full layout width, the readable narrow width, the compact card threshold, and any phone-specific width before adding it to the registry.

### Failure Surface

The provided code does not define an explicit rejected-loader state. If a registry loader rejects, the promise is not converted into a screen-specific error view by `useScreenCode`. Error handling therefore remains outside this module or must be added as a deliberate extension to the loader lifecycle. A change that introduces error rendering should preserve the same frame and layout invariants used by loading and success states.

## Summary

Screen Loading And Contracts provides the stable shell around lazily loaded product-demo screens. `ProductScreen` owns loading gates, module caching, frame dimensions, labels, and responsive layout selection. `ProductScreenViewProps` keeps every screen compatible with that shell through a shared compactness contract. `DevicesScreenView` shows how a concrete screen supplies fixture-backed content, a search-specific toolbar, and responsive grid/card forms while retaining a matching loading shape.
