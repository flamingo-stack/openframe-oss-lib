# @flamingo-stack/openframe-frontend-core

Shared design system and component library for the Flamingo platforms: the hubs and sites, the OpenFrame web app and its shells, and the openframe-chat desktop client.

## Installation

```bash
npm install https://pkg.pr.new/flamingo-stack/openframe-oss-lib/@flamingo-stack/openframe-frontend-core@<x.y.z>
```

## Usage

### Components

```tsx
import { Button, Card, Input, ModalV2, Tag } from '@flamingo-stack/openframe-frontend-core/components/ui'
import { Video, FigmaPrototypeViewer } from '@flamingo-stack/openframe-frontend-core/components/features'
import { GithubIcon, OpenframeLogoIcon } from '@flamingo-stack/openframe-frontend-core/components/icons-v2'
```

### Hooks

```tsx
import { useDebounce, useMediaQuery, useToast } from '@flamingo-stack/openframe-frontend-core/hooks'
```

### Utilities

```tsx
import { cn, formatDate, formatPrice, getPlatformUrl } from '@flamingo-stack/openframe-frontend-core/utils'
```

### Styles

```tsx
// Import in your layout or _app.tsx
import '@flamingo-stack/openframe-frontend-core/styles'
```

### Tailwind Config

Extend the shared Tailwind config in your project:

```ts
import designSystemConfig from '@flamingo-stack/openframe-frontend-core/tailwind.config.ts'
import { appStyleSources } from '@flamingo-stack/openframe-frontend-core/style-sources'

export default {
  presets: [designSystemConfig],
  // The files your App Router routes import, yours and this library's: never this library's whole
  // `dist` or `src`, which puts every component's classes in the stylesheet every page blocks on.
  // A getter: every CSS worker of a build loads this file, and only the one that uses the list should walk the imports.
  get content() {
    return appStyleSources({ root: __dirname, appDir: 'src/app' })
  },
  // Tools that load this config assign their own list (Prettier's Tailwind plugin): a getter alone refuses it.
  set content(files) {
    Object.defineProperty(this, 'content', { value: files, writable: true, enumerable: true })
  },
}
```

`appStyleSources` (`scripts/style-sources.cjs`) walks the import graph from the route files, tree-shaken
as your bundler does. A host can leave the lazily loaded chat out of the page's stylesheet with
`firstPaint: true`, and give `EmbeddableChat` a `loadStyles` that loads a full stylesheet built
without it (see the file's header).

Then send the stylesheet inside each page's HTML, so a page never waits on a second request to paint,
and hold its size to a budget in your checks (`scripts/next-styles.cjs` says why and what it costs):

```js
// next.config.mjs
import { withInlineStyles } from '@flamingo-stack/openframe-frontend-core/next-styles'
export default withInlineStyles(nextConfig)
```

```bash
node node_modules/@flamingo-stack/openframe-frontend-core/dist/build/next-styles.cjs budget \
  --input src/app/globals.css --config tailwind.config.ts --budget 31500
```

Under `next-styles build` (per-route sheets, `RouteStyles`), Next still writes the root stylesheet's base (fonts,
tokens, preflight) into every page three times: a `<style>` and two copies in the page's data. Add the PostCSS plugin
and `RouteStyles` writes the base once instead (`scripts/next-styles-postcss.cjs` says how):

```js
// postcss.config.mjs
export default { plugins: { tailwindcss: {}, '@flamingo-stack/openframe-frontend-core/next-styles/postcss': {} } }
```

## Package Exports

The main ones; the full list is `exports` in `package.json`.

| Export Path | Description |
|---|---|
| `.` | Main entry (all components, hooks, utils) |
| `./components/ui` | Base UI components (Button, Card, Input, ModalV2, Tag, etc.) |
| `./components/features` | Complex components (Video, FigmaPrototypeViewer, AuthProvidersList) |
| `./components/icons-v2` | Generated icon set |
| `./components/navigation` | Navigation components (Header, StickySectionNav) |
| `./components/toast` | Toast notification system |
| `./hooks` | React hooks (useDebounce, useMediaQuery, useToast, etc.) |
| `./utils` | Utilities (cn, formatDate, formatPrice, getPlatformUrl, platform-config) |
| `./types` | TypeScript type definitions |
| `./styles` | CSS styles and ODS design tokens |
| `./style-sources` | Tailwind `content` for an app: the files its routes import (`appStyleSources`) |
| `./next-styles` | The stylesheet inside each page's HTML (`withInlineStyles`) and its size gate (`measureStylesheet`, `budget` command) |
| `./next-styles/postcss` | PostCSS plugin: under `next-styles build`, the root stylesheet's base reaches each page once, through `RouteStyles` |
| `./nats` | NATS WebSocket utilities |


## Design System (ODS)

The package includes the OpenFrame Design System (ODS) with:

- **CSS Variables** — Design tokens as custom properties
- **Responsive Typography** — `text-h1` through `text-h6` utilities via Tailwind plugin
- **Platform Theming** — Automatic color adaptation based on `NEXT_PUBLIC_APP_TYPE`
- **Breakpoints** — `md: 800px`, `lg: 1280px`, `xl: 1440px` (mobile-first)

### Tailwind Merge Configuration

The `cn()` utility extends `tailwind-merge` to recognize ODS typography classes (`text-h1`–`text-h6`) as a separate group, so they don't conflict with `text-color` classes:

```tsx
import { cn } from '@flamingo-stack/openframe-frontend-core/utils'

// text-h5 and text-ods-error coexist correctly
cn('text-h5', 'text-ods-error') // => "text-h5 text-ods-error"
```

## Platform Support

The platforms are `PlatformName` in `src/types/platform.ts`. Their names, accents and links are in
`src/utils/platform-identity.ts` (`PLATFORM_BRAND`), and in CSS the `[data-app-type='…']` blocks of
`src/styles/ods-colors.css`.

`NEXT_PUBLIC_APP_TYPE` names the platform an app is.

## Development

```bash
# Build the package
npm run build

# Build without type declarations (faster)
npm run build:fast

# Watch mode, the CommonJS bundle only (for a linked consumer: npm run yalc:watch)
npm run dev

# Type checking
npm run type-check

# Run tests
npm run test

# Storybook
npm run storybook

# Publish via yalc (local development)
npm run yalc:push
npm run yalc:watch
```

## Architecture

```
src/
  components/
    ui/           # Base components (Button, Card, Input, ModalV2, Tag, etc.)
    features/     # Complex components (Video, FigmaPrototypeViewer)
    icons-v2/     # Raw SVGs of the icon set
    icons-v2-generated/  # The icon components made from them
    navigation/   # Header, StickySectionNav
    toast/        # Toast notification system
  hooks/
    ui/           # UI hooks (useDebounce, useMediaQuery)
    state/        # URL state (useApiParams, useQueryParams)
    platform/     # Platform configuration hooks
  styles/
    index.css     # Main stylesheet
    ods-*.css     # Design token modules
  utils/
    cn.ts         # clsx + tailwind-merge
    platform-config.tsx  # Unified platform configuration
  types/          # TypeScript type definitions
  nats/           # NATS WebSocket integration
```

## Tutorials

End-to-end guides under [`docs/`](./docs):

- [`MIGRATING_COMPONENTS.md`](./docs/MIGRATING_COMPONENTS.md) — how to move a component from the hub into this lib (3-layer model, barrel rules, runtime-context injection).
- [`EMBEDDING.md`](./docs/EMBEDDING.md) — runtime providers (`EndpointsRuntimeContext`, `ChatRuntimeContext`) for non-hub React apps.
- [`EMBEDDING_DOCS_HUB.md`](./docs/EMBEDDING_DOCS_HUB.md) — embed `<DocsHubPage>` (sidebar tree + content + RAG search bar) in a third-party app. The hub uses this same component at `/knowledge-base` and `/data-room`.
- [`CHAT_EMBEDDING_TUTORIAL.md`](./docs/CHAT_EMBEDDING_TUTORIAL.md) — embed the full `<EmbeddableChat>` panel.
- [`EMBEDDING_HUBSPOT_MEETINGS.md`](./docs/EMBEDDING_HUBSPOT_MEETINGS.md) — embed `<HubSpotMeetingScheduler>` (natively-branded HubSpot booking flow) behind a host proxy; includes the link naming convention and the proxy endpoint contract.

## Key Dependencies

- **React 18+/19** — Peer dependency
- **Radix UI** — Accessible component primitives
- **Tailwind CSS 3** — Styling with custom design tokens
- **Class Variance Authority** — Component variant management
- **Framer Motion** — Animations
- **Lucide React** — Icons of older components; new code uses `icons-v2`

## License

Private package for Flamingo CX projects.

