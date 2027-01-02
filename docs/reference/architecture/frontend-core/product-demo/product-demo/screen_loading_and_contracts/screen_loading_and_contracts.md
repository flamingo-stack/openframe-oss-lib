# Screen Loading And Contracts

The Screen Loading And Contracts area defines the generic Product Demo screen host and the shared contract for lazily loaded screen views. It also documents the Devices screen implementation.

## Contracts

`ProductScreenViewProps` gives every registered screen an optional `compact` flag. `ProductScreenProps` adds the screen key, compact mode, optional label, optional height, and frame properties. `DevicesScreenViewProps` adds fixture rows, filters, total count, and loading state for the Devices view.

```mermaid
flowchart LR
    Host["Demo Host"] --> ProductScreen["ProductScreen"]
    ProductScreen --> Registry["Screen Registry"]
    ProductScreen --> Frame["Product Screen Frame"]
    Registry --> View["Loaded Screen View"]
    View --> Fixture["Feature-Shaped Fixture"]
    Frame --> Loading["Screen Loading View"]
```

## Loading Lifecycle

`ProductScreen` has two gates: the page must be outside its loading scope, and a valid cast must be available. Only then does `useScreenCode` invoke the registry loader. The resolved default component is stored in `LOADED_SCREENS`, so revisiting a screen during the page lifetime does not download it again.

While code is pending, the frame remains mounted and displays a screen-specific loading component when registered, otherwise a unified skeleton. The same `compact` value and frame dimensions are used for loading and loaded states. A live-effect guard prevents an unmounted component from receiving an arrival re-render.

```mermaid
flowchart TD
    Mount["Screen Mounts"] --> Scope{{"Inside Loading Scope?"}}
    Scope -->|"Yes"| Hold["Keep Loading And Do Not Fetch"]
    Scope -->|"No"| Cache{{"Cached Screen?"}}
    Cache -->|"Yes"| Ready["Render Cached View"]
    Cache -->|"No"| Fetch["Invoke Registry Loader"]
    Fetch --> Pending["Render Stable Loading View"]
    Pending --> Arrive["Module Arrives"]
    Arrive --> Store["Cache Component And Rerender"]
    Store --> Ready
    Hold --> ScopeEnd["Loading Scope Ends"]
    ScopeEnd --> Scope
```

## Responsive Layouts

Normal screens provide a full layout at a screen-specific minimum width and a narrow layout at the readable width. Devices, Logs, Software Update, and Scripts receive wider minimums to keep dense columns readable. Compact screens use a short frame and a narrow card layout; Remote Session additionally defines a 380-pixel phone layout.

The default frame heights are 440 pixels for normal screens and 300 pixels for compact screens. Hosts may override the label and height.

## Devices Screen

`DevicesScreenView` renders the Devices feature with a fixed `Windows` search value, fixture-backed rows, and `DEMO_FLEET_SEARCH_ROWS` as its page size. It renders both grid and card forms, using the content medium breakpoint to show the appropriate form. Compact mode hides the organization column. Loading is delegated to the Devices panel so the toolbar and skeleton retain the same structure as the loaded result.

```mermaid
flowchart LR
    Devices["Devices Screen View"] --> Toolbar["Windows Search Toolbar"]
    Devices --> Panel["Devices Panel View"]
    Panel --> Grid["Grid Form"]
    Panel --> Cards["Card Form"]
    Panel --> Loading["Panel Loading State"]
    Panel --> Results["Fixture Search Results"]
```

## Invariants

- The frame remains present across loading and loaded states.
- Screen code is not fetched while the page is in its loading scope.
- A screen view receives only the universal `compact` prop from the loader boundary.
- Feature-specific data remains in fixtures and feature components.
- Responsive forms must fit the frame because the demo image does not rely on horizontal scrolling.

## Source Components

The generic host is in `openframe-frontend-core/src/components/product-demo/product-screen.tsx`; the shared contract is in `types.ts`; the Devices implementation is in `screens/devices-view.tsx`.
