# Provider Theme

The Provider Theme module supplies the frontend theme state and persistence layer for OpenFrame applications. It exposes two complementary provider patterns:

- `ThemeProvider`, a preconfigured wrapper around `next-themes` for the product-wide light and dark theme contract.
- `DynamicThemeProvider`, a context-backed adapter for runtime theme configuration supplied by `useDynamicTheming`.

The module is intentionally headless at the UI boundary. It manages theme state, hydration, persistence, and document-level theme attributes, while consuming applications remain responsible for rendering buttons, icons, and other visual controls.

## Module Scope

Provider Theme contains two core public contracts from the frontend core package:

| Component | Responsibility |
| --- | --- |
| `DynamicThemeContextType` | Describes dynamic theme state and mutation operations exposed through `useDynamicTheme`. |
| `UseThemeToggleResult` | Describes the hydration-safe light/dark toggle API returned by `useThemeToggle`. |

The implementation is located in the provider layer of frontend core:

- `openframe-frontend-core/src/components/providers/dynamic-theme-provider.tsx`
- `openframe-frontend-core/src/components/providers/theme-provider.tsx`

## Architecture Overview

Provider Theme separates the stable product theme contract from the more extensible dynamic theme contract. The standard provider delegates theme selection and persistence to `next-themes`; the dynamic provider delegates configuration state to `useDynamicTheming` and publishes that state through React context.

```mermaid
flowchart TD
    App["Consumer Application"] --> Standard["ThemeProvider"]
    App --> Dynamic["DynamicThemeProvider"]
    Standard --> NextThemes["next-themes"]
    NextThemes --> Html["HTML data-theme attribute"]
    NextThemes --> Storage["localStorage: ods-theme"]
    Dynamic --> DynamicHook["useDynamicTheming"]
    DynamicHook --> DynamicContext["DynamicThemeContext"]
    DynamicContext --> DynamicConsumer["useDynamicTheme consumer"]
    Html --> Css["ODS color primitives"]
```

## Standard Theme Provider

`ThemeProvider` is the default integration point for applications that need the OpenFrame Design System light and dark modes. It wraps `next-themes` with product-specific defaults:

- The document attribute is `data-theme`.
- The default theme is `dark`.
- Only `light` and `dark` are available.
- Operating-system theme detection is disabled.
- The persisted preference uses the `ods-theme` storage key.
- CSS transitions remain enabled during theme changes unless an override changes that behavior.
- Consumers may override any `next-themes` provider property through `ThemeProviderProps`.

The provider should be mounted once near the application root. In a Next.js application, it belongs in the root layout or equivalent top-level client boundary. The document element should retain the application's hydration-warning configuration because the theme attribute is resolved across server and client rendering.

### Theme Constants

The provider exports a small set of stable constants and types:

| Export | Value or shape | Purpose |
| --- | --- | --- |
| `Theme` | `light` or `dark` | Restricts the supported product themes. |
| `THEME_STORAGE_KEY` | `ods-theme` | Identifies the persisted preference. |
| `THEME_ATTRIBUTE` | `data-theme` | Identifies the document attribute controlled by `next-themes`. |
| `DEFAULT_THEME` | `dark` | Defines the server-rendered and initial fallback theme. |
| `ThemeProviderProps` | Partial `next-themes` provider props | Allows controlled customization without rebuilding the provider. |

### Theme State Flow

```mermaid
sequenceDiagram
    participant App as "Application Root"
    participant Provider as "ThemeProvider"
    participant Themes as "next-themes"
    participant Document as "HTML Document"
    participant Store as "localStorage"

    App->>Provider: Render application children
    Provider->>Themes: Apply ODS defaults and overrides
    Themes->>Document: Set data-theme
    Themes->>Store: Read or persist ods-theme
    App->>Themes: Call useTheme or useThemeToggle
    Themes->>Document: Update data-theme after selection
    Themes->>Store: Persist light or dark preference
```

## Headless Theme Toggle

`useThemeToggle` builds a stable consumer-facing API on top of the raw `next-themes` hook. It is intended for applications that want to supply their own button, menu item, or command-palette action.

The returned `UseThemeToggleResult` contains:

- `mounted`: whether client hydration has completed and the stored preference can be trusted.
- `theme`: the active `light` or `dark` theme.
- `isDark` and `isLight`: boolean views of the active theme.
- `toggle()`: switches between dark and light and persists the result.
- `setTheme(theme)`: explicitly selects and persists either supported theme.

Before hydration, the hook reports `DEFAULT_THEME`, which is dark. This prevents server and client markup from disagreeing when the browser has a different persisted preference. Consumers can use `mounted` to avoid rendering preference-dependent icons or labels until the client has resolved the stored value.

```typescript
const { mounted, isDark, toggle } = useThemeToggle();

return (
  <Button
    size="icon"
    variant="transparent"
    onClick={toggle}
    aria-label={isDark ? 'Use light theme' : 'Use dark theme'}
  >
    {mounted ? (isDark ? <SunIcon /> : <MoonIcon />) : null}
  </Button>
);
```

The example is deliberately UI-agnostic: Provider Theme owns state and persistence, while the application chooses the visual component and accessibility copy.

## Dynamic Theme Provider

`DynamicThemeProvider` supports runtime theme configuration beyond the fixed light and dark selection. It calls `useDynamicTheming()` and places the resulting state into a private React context. `useDynamicTheme()` retrieves the context for descendants.

`DynamicThemeContextType` exposes:

| Property | Type | Responsibility |
| --- | --- | --- |
| `theme` | `ThemeConfig` | Current runtime theme configuration. |
| `isDark` | Boolean | Indicates whether the current dynamic theme is dark. |
| `updateTheme` | Function accepting partial `ThemeConfig` | Applies selected theme configuration changes. |
| `toggleDark` | Function | Toggles the dynamic dark-mode state. |

The hook fails fast when called outside a `DynamicThemeProvider`, raising an error that identifies the missing provider boundary. This makes provider placement errors visible during development instead of returning an unusable nullable context.

```mermaid
flowchart LR
    Root["DynamicThemeProvider"] --> Hook["useDynamicTheming"]
    Hook --> State["ThemeConfig and dark-mode state"]
    State --> Context["DynamicThemeContext"]
    Context --> Consumer["useDynamicTheme"]
    Consumer --> Update["updateTheme"]
    Consumer --> Toggle["toggleDark"]
    Update --> Hook
    Toggle --> Hook
```

## Choosing a Provider

Use `ThemeProvider` when the application needs the standardized OpenFrame light and dark behavior, browser persistence, cross-tab synchronization, and `next-themes` integration. Use `DynamicThemeProvider` when the application needs a runtime `ThemeConfig` and the mutation operations supplied by `useDynamicTheming`.

These providers solve related but distinct problems. They should not be treated as interchangeable APIs: `useThemeToggle` returns a hydration-safe product theme selection, while `useDynamicTheme` returns dynamic configuration state. If an application adopts both, establish an explicit ownership boundary so that two providers do not compete to control the same document theme attribute.

## Rendering and Hydration Considerations

Theme selection is client-sensitive because the persisted preference exists in browser storage. Provider Theme addresses this in several ways:

1. `next-themes` supplies its own pre-paint anti-flash behavior.
2. `DEFAULT_THEME` provides a deterministic dark fallback during server rendering.
3. `useThemeToggle` delays preference-dependent UI decisions until `mounted` is true.
4. The document-level `data-theme` attribute allows the ODS stylesheet to switch CSS primitives without requiring every component to manage theme state independently.

Consumers should avoid deriving server-rendered markup from an unknown persisted theme. For controls whose icon, text, or layout changes with the preference, use the `mounted` flag or render a stable placeholder until hydration completes.

## Styling Integration

The provider changes the document theme attribute; it does not directly define colors or component styles. The ODS stylesheet is expected to map the `data-theme="light"` and `data-theme="dark"` states to the relevant `--ods-*` color primitives. Components should consume those design-system primitives rather than coupling themselves to provider implementation details.

This separation keeps the provider reusable across Next.js, plain React, Vite, and Tauri-style consumers while leaving visual decisions to the design-system styles and application UI components.

## Public API Summary

| API | Category | Notes |
| --- | --- | --- |
| `ThemeProvider` | React provider | Standard light/dark provider with ODS defaults. |
| `useTheme` | Hook | Raw `next-themes` hook for advanced cases. |
| `useThemeToggle` | Hook | Headless, hydration-safe toggle helper. |
| `DynamicThemeProvider` | React provider | Publishes runtime dynamic theme state. |
| `useDynamicTheme` | Hook | Reads dynamic theme state and mutation operations. |
| `Theme` | Type | Supported standard theme values. |
| `ThemeProviderProps` | Type | Partial provider configuration override. |
| `UseThemeToggleResult` | Type | Contract for the standard toggle helper. |
| `DynamicThemeContextType` | Type | Contract for dynamic theme context consumers. |

## Operational Guidance

- Mount the standard provider once at the top of the application tree.
- Keep `enableSystem={false}` unless the product theme model intentionally changes.
- Preserve the `ods-theme` storage key when compatibility with existing user preferences matters.
- Use `useThemeToggle` for application-owned controls instead of duplicating toggle logic.
- Gate theme-dependent client UI with `mounted` to avoid hydration mismatches.
- Use `useDynamicTheme` only beneath `DynamicThemeProvider`.
- Do not create competing theme authorities without defining which provider owns `data-theme`.
- Prefer design-system CSS primitives over hard-coded theme colors in consumer components.
