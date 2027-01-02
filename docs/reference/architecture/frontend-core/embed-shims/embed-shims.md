# Embed Shims

The Embed Shims module provides a host-independent compatibility layer for frontend code that normally depends on Next.js runtime APIs. It allows reusable OpenFrame frontend components to run in Next.js applications and in non-Next hosts such as Vite, Create React App, embedded widgets, and other React-based shells.

The module contains two focused shims:

- **Dynamic loading** through the `next-dynamic` shim, which uses `React.lazy` by default and can delegate to the real `next/dynamic` implementation when a Next.js host registers it.
- **App-router behavior** through the `next-navigation` shim, which supplies browser-backed navigation and URL hooks by default and can delegate to real `next/navigation` exports when a host registers them.

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. The current repository publishes that package at version `0.0.108`.

## Purpose and Design Goals

Embed Shims separates reusable library code from assumptions about the application shell. Library components can import stable shim exports instead of importing Next.js directly, while each host chooses the runtime implementation during application initialization.

The design has four primary goals:

1. **Portable rendering**: components remain usable outside Next.js.
2. **Progressive enhancement**: Next.js hosts can restore native router and dynamic-loading behavior.
3. **Safe defaults**: browser fallbacks avoid unnecessary document reloads for same-origin URL changes.
4. **Stable public contracts**: the shim surfaces match the subset of Next.js APIs needed by library consumers.

## Architecture Overview

The module uses a registry-and-fallback architecture. Each public API checks whether the host registered a native implementation. If so, the registered implementation is used. Otherwise, the module executes a browser-safe fallback.

```mermaid
flowchart TD
    Consumer["OpenFrame Component"] --> Shim["Embed Shims Public API"]
    Shim --> Registry{{"Host implementation registered?"}}
    Registry -->|"Yes"| Native["Registered Next.js API"]
    Registry -->|"No"| Fallback["Browser or React fallback"]
    Native --> Result["Component behavior"]
    Fallback --> Result
    subgraph Dynamic["Dynamic Loading"]
        DynamicApi["dynamic()"] --> ReactLazy["React.lazy"]
        DynamicApi --> NextDynamic["next/dynamic"]
    end
    subgraph Navigation["Navigation"]
        NavigationApi["Router and URL hooks"] --> History["History API and window.location"]
        NavigationApi --> NextNavigation["next/navigation"]
    end
    Shim --> Dynamic
    Shim --> Navigation
```

## Module Components

### Dynamic Loading Shim

Source: `openframe-frontend-core/src/embed-shims/next-dynamic.tsx`

The dynamic-loading shim exposes a default `dynamic` function and the `registerDynamic` registration function. Its public contract is intentionally close to `next/dynamic`:

- `DynamicOptions` describes loading, server-rendering, and suspense options.
- `DynamicLoader<P>` accepts a promise that resolves to either a component module or a component directly.
- `DynamicFn` preserves the generic component-props signature expected by callers.
- `registerDynamic` installs the native host implementation.

Without registration, the shim creates a `React.lazy` component. It also normalizes legacy loaders that resolve directly to a component rather than to an object containing a `default` export. This makes both of the following loader shapes usable by the fallback:

```typescript
const LazyPanel = dynamic(() => import('./panel'))
const LazyLegacyPanel = dynamic(() => loadPanel())
```

The fallback does not reproduce every Next.js feature. In particular, `ssr` and `loading` options are accepted for compatibility but are not interpreted by `React.lazy`. Non-Next hosts must provide a `Suspense` boundary somewhere above the resulting component.

Next.js hosts can register the native implementation once during application startup:

```typescript
import nextDynamic from 'next/dynamic'
import dynamic, { registerDynamic } from '@flamingo-stack/openframe-frontend-core/embed-shims'

registerDynamic(nextDynamic)

const LazyFeature = dynamic(() => import('./feature'))
```

The registration is process-local to the loaded module instance. Applications should initialize it before rendering components that use dynamic loading.

### Navigation Shim

Source: `openframe-frontend-core/src/embed-shims/next-navigation.tsx`

The navigation shim exposes browser-compatible equivalents for the App Router APIs used by library components. Its core public contracts are:

- `RouterStub`, containing `push`, `replace`, `back`, `forward`, `refresh`, and `prefetch`.
- `NavigateOptions`, currently supporting the `scroll` option.
- `PrefetchOptions`, retaining a compatible `kind` field.
- `NavigationImpl`, the partial registration surface for host-provided router functions.
- `registerNavigation`, which merges registered functions into the existing implementation registry.
- `useRouter`, `usePathname`, `useSearchParams`, and `useParams`.
- `redirect`, `permanentRedirect`, and `notFound`.
- `RedirectType` and `ServerInsertedHTMLContext` compatibility exports.

The fallback implementation uses `window.location`, `URLSearchParams`, and the History API. It is designed for embedded and browser-hosted components that need URL state without requiring a full Next.js router shell.

## Navigation Behavior

### Same-Origin Navigation

Fallback `push` and `replace` calls parse the target with the current location as the base URL. Same-origin destinations use `history.pushState` or `history.replaceState`, followed by a synthetic `popstate` event. This keeps query-param changes, filters, and pagination within the current document.

```mermaid
sequenceDiagram
    participant Component
    participant Shim as "Navigation Shim"
    participant History as "Browser History"
    participant Hooks as "URL Hooks"

    Component->>Shim: router.push(href)
    Shim->>History: pushState(href)
    Shim->>Hooks: Dispatch synthetic popstate
    Hooks->>Hooks: Re-read pathname and search
    Hooks-->>Component: Re-render with updated URL state
```

### Cross-Origin and Malformed Destinations

Cross-origin URLs use `window.location.assign` for `push` and `window.location.replace` for `replace`. Malformed URLs follow the same distinction. This preserves the caller's history semantics while avoiding silently swallowing an invalid navigation request.

### Back, Forward, and Refresh

The fallback router delegates `back` and `forward` to the browser history, and `refresh` to `window.location.reload`. Fallback `prefetch` is intentionally a no-op because the generic embed environment has no Next.js route prefetcher.

### URL Hooks

`usePathname` and `useSearchParams` subscribe to `popstate` and update when browser history changes. The subscription is cleaned up when the component unmounts. `useSearchParams` returns a fresh `URLSearchParams` view of the current query string.

`useParams` returns an empty object in the fallback because a generic embed host does not have Next.js route-segment metadata. Embedders that need route parameters should derive them from `usePathname`, provide a real navigation registration, or supply a host-specific integration.

The fallback observes `popstate` only. Direct calls to native `pushState` or `replaceState` do not emit that event, so external code that mutates the URL without using the shim will not automatically trigger these hooks.

## Redirect and Not-Found Compatibility

The fallback redirect functions provide best-effort browser equivalents:

- `redirect(url)` assigns the URL and throws a shim error if execution continues.
- `permanentRedirect(url)` replaces the current history entry and throws a shim error if execution continues.
- `notFound()` throws a shim error because a generic embed host has no standard not-found route.

The thrown errors make unsupported server-style control flow visible in non-Next environments. Next.js hosts should register the native functions to obtain the framework's normal redirect and not-found behavior.

## Host Registration

Registration is an application-boundary concern. Library components should use the shims and should not register host implementations themselves.

```mermaid
flowchart LR
    Startup["Host startup"] --> DynamicRegister["registerDynamic(nextDynamic)"]
    Startup --> NavigationRegister["registerNavigation(nextNavigationExports)"]
    DynamicRegister --> DynamicCalls["Library dynamic calls"]
    NavigationRegister --> NavigationCalls["Library navigation calls"]
    DynamicCalls --> NativeDynamic["Native Next.js dynamic loading"]
    NavigationCalls --> NativeNavigation["Native Next.js navigation"]
```

A Next.js host can register only the navigation exports it needs. `registerNavigation` performs a merge, so partial registrations preserve previously installed functions. This is useful for applications whose component surface uses only a subset of redirects, route hooks, or router operations.

A non-Next host normally performs no registration. It must, however, provide a `Suspense` boundary for components returned by the dynamic-loading fallback.

## Server and Browser Boundaries

Both source files are client-oriented. The navigation shim guards browser globals so location reads and navigation operations do not fail during server-side evaluation. When `window` is unavailable:

- `useRouter` returns a no-op router.
- `usePathname` returns `/`.
- `useSearchParams` returns an empty parameter set.
- `useParams` returns an empty object.
- Redirect behavior falls through to its error path.

These values make module evaluation safe, but they are not a substitute for a server-aware router integration. A host that needs SSR semantics should register the real Next.js implementations.

## State and Registration Lifecycle

The registries are module-level mutable state:

- The dynamic registry starts with the `React.lazy` fallback.
- The navigation registry starts empty, causing each export to select its fallback.
- Dynamic registration replaces the current dynamic implementation.
- Navigation registration merges fields into the current navigation implementation.

The intended lifecycle is one registration during host initialization, before dependent components render. Re-registering is technically possible, but applications should avoid changing router behavior after components have mounted because different component instances may otherwise observe different host capabilities.

## Error and Compatibility Considerations

The shims intentionally provide compatibility rather than a complete reimplementation of Next.js:

- Dynamic-loading options that have no `React.lazy` equivalent are accepted but ignored by the fallback.
- Browser URL subscriptions react to `popstate`, not every possible URL mutation mechanism.
- Dynamic route parameters cannot be inferred generically and therefore default to `{}`.
- `prefetch` does nothing outside a registered Next.js router.
- `ServerInsertedHTMLContext` is `null` outside an SSR shell.
- Redirect and not-found fallbacks cannot reproduce framework-level server responses.

Consumers should treat the registered implementations as the source of full framework behavior and the fallbacks as the portability path for embedded usage.

## Dependency Relationships

Embed Shims sits inside the frontend library rather than depending on backend OpenFrame modules. Its direct runtime dependency is React for `lazy`, hooks, context typing, and React node types. It forms a boundary used by other frontend components that need lazy loading or App Router-compatible URL behavior.

At the repository ecosystem level, the containing frontend library is consumed by OpenFrame OSS Frontend through the published `@flamingo-stack/openframe-frontend-core` package. The library also publishes Rust and Maven artifacts, but those artifacts are separate from the TypeScript Embed Shims runtime.

```mermaid
flowchart TD
    FrontendApp["OpenFrame OSS Frontend"] --> FrontendPackage["openframe-frontend-core"]
    FrontendPackage --> EmbedShims["Embed Shims"]
    EmbedShims --> React["React runtime"]
    EmbedShims --> NextHost{{"Next.js host?"}}
    NextHost -->|"Yes"| NextApis["next/dynamic and next/navigation"]
    NextHost -->|"No"| BrowserApis["History API and window.location"]
```

## Operational Guidance

When integrating the module:

1. Import dynamic loading and navigation APIs from the Embed Shims public surface rather than importing Next.js APIs in reusable library code.
2. Register native implementations once during Next.js application startup.
3. Provide a `Suspense` boundary when running dynamic components in a non-Next host.
4. Use the fallback router for same-origin query and path changes, but use a registered router when full route transitions, server redirects, prefetching, or dynamic route parameters are required.
5. Avoid direct URL mutations when components need automatic updates; use the shim router or register a router that owns URL state.
6. Test both registered and unregistered modes when a component is intended for multiple host environments.

## Summary

Embed Shims gives the OpenFrame frontend library a small, explicit portability boundary around two Next.js concerns: dynamic component loading and App Router navigation. The default behavior is lightweight and browser-safe, while one-time host registration restores native Next.js behavior without forcing every reusable component to know which application shell is hosting it.
