# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Overview

`@flamingo-stack/openframe-frontend-core` is the shared TypeScript design system package used by all Flamingo products (the multi-platform-hub sites, the OpenFrame web app and its shells, the openframe-chat desktop client). It provides components, hooks, styles, NATS client, chat engine, and utilities. The old name `@flamingo/ui-kit` is dead — never use it in imports or docs.

It is a **built package**: `src/` compiles into `dist/` (tsup the CommonJS bundle, `scripts/build-esm-modules.mjs` one ESM module per source module, `tsc` the d.ts); consumers pin a pkg.pr.new build of a release (`https://pkg.pr.new/flamingo-stack/openframe-oss-lib/@flamingo-stack/openframe-frontend-core@<version>`) or link via yalc during development. Consumers see `dist/`, NOT `src/` — except styles and the Tailwind preset, which ship as source. The repo's `package.json` version lags the released one (CI bumps at publish).

- **Core components**: reusable, platform-agnostic (Button, Card, Modal, etc.)
- **Application components**: platform-specific business components that *consume* the core primitives

## Commands

- `npm run build` — full build (`tsup`, the ESM modules, the export map, the source stamp, then `tsc -p tsconfig.declarations.json`); the script sets its own 8 GB heap
- `npm run build:fast` — build without d.ts
- `npm run dev` — `tsup --watch`, the CommonJS bundle only: a consumer imports the ESM build, so for one run `yalc:watch`
- `npm run yalc:watch` — rebuild + `npm run yalc:push` on every change (the dev loop against consumers)
- `npm run yalc:push` — `scripts/push-snapshot.mjs`: puts the build into the apps developed against THIS checkout, whole files swapped in place. Never run `yalc push` itself: it deletes files before it copies them (each time a dev server sees that, it keeps 14 more worker processes) and writes into apps that use another checkout of this library
- `npm run type-check` — TypeScript type checking (strict, zero-errors policy)
- `npm run test` / `test:run` / `test:coverage` — vitest (jsdom)
- `npm run generate:icons <category> <icon>` — generate one icon into `icons-v2-generated/` from its raw SVG in `src/components/icons-v2/` (never hand-edit generated files). Without arguments it rewrites every icon, which buries the diff
- `npm run storybook` — Storybook on port 6006
- `npm run lint` — ESLint, fast pass (no type information), cached. This is the one to run on your own changes.
- `npm run lint:fix` — the same with autofix
- `npm run lint:types` — the type-aware pass (floating promises, the `no-unsafe-*` family). Needs an 8 GB heap and a full TypeScript program, so it is a separate stage — run it before pushing, not while iterating. It is deliberately NOT cached: results depend on other files, so a per-file cache entry goes stale when a different module changes
- `npm run lint:cycles` — circular-import check over the whole package, in seconds (`scripts/check-import-cycles.mjs`). It fails on a loop of up to four files; `-- --all` also lists the longer ones that run through the barrels. The Flamingo review runs it with the change's own checks
- `npm run lint:config-smoke` — not ESLint: a node script that imports every `eslint-config/` entry point, asserts it is a non-empty config array and prints how many objects it holds. Run it after an edit to `eslint-config/**`. It does not load `eslint.config.mjs` or `eslint.types.mjs`: after an edit there, run the lint itself
- `npm run format` / `format:fix` — Prettier (Biome was removed on 2026-08-24)
- `npm run verify` — every gate, cheapest-first so it fails fast: config-smoke → lint → type-check → types → the full test suite (`lint:cycles` is not in it). This is the "am I done?" command; run it before handing off a diff.

### Which of these to run when

**After you finish a change, run `npm run lint`** — the fast, cached pass. That is the linter
meant for the inner loop, and the only ESLint script worth running by hand while you work.

**Run it after a batch of edits, not after every one.** It is a whole-repo pass, so firing it on
each keystroke or each file just interrupts you without telling you anything new; finish the
change you are making, then lint it.

**Don't run the slow pass while iterating.** `lint:types` builds a full TypeScript program with an
8 GB heap: it belongs in `verify` before you hand off a diff.

| When | Command |
|---|---|
| after a batch of changes | `npm run lint` |
| after a batch of changes | `npm run type-check` |
| the file you touched | `npx vitest run <path>` |
| after an edit to `eslint-config/**` | `npm run lint:config-smoke` |
| before handing off a diff | `npm run verify` |
| after adding a dependency between folders or changing a barrel | `npm run lint:cycles` |

**`lint` + `tsc` passing does NOT mean the code is sound.** The type-aware pass is where the
real defects live, because `any` flowing through code *compiles perfectly* — that is the entire
reason the `no-unsafe-*` family exists. The 2026-08-25 burndown found, behind exactly that:
NaN'd token sums, `"[object Object]"` rendered in three user-facing error surfaces, a release page
that blanked on any API error, and a module-level cache poisoned for the whole session. None of
them were visible to `npm run lint` or to `tsc`.

That is an argument for reaching the type-aware pass early, not for running it repo-wide while you
iterate. Point it at the paths you touched instead — `npx eslint <paths> --config eslint.types.mjs`
— and a finding is much cheaper to fix while you still have that file's context.

**Two cache facts worth knowing:** the ESLint cache is keyed on a hash of the config, so editing
`eslint-config/**` or `eslint.*.mjs` invalidates it wholesale and the next `lint` re-checks
everything. And only `lint` caches — `lint:types` passes `--no-cache` on purpose, because its results
depend on *other* files (types cross module boundaries), so a per-file cache entry is stale the
moment a different file changes.

### Suppressing a lint finding is not allowed

`eslint-disable` comments do nothing: `noInlineConfig` is on, and every inert directive is reported,
so a run with one in it fails. `@ts-ignore` and `@ts-nocheck` are errors; `@ts-expect-error` needs a
real explanation of at least 20 characters. Do not add any of them, and do not widen a type to `any`
to get a green run.

If a rule is genuinely wrong for this codebase, change the rule in `eslint-config/` and say why in
the PR — that is a reviewable decision. Silencing it in a source file is not.

**There is no suppressions baseline.** It was drained to zero on 2026-08-25 and the mechanism was
removed: no `eslint-suppressions*.json` files, no `--suppressions-location` in any script. Do not
reintroduce it — not with `--suppress-all`, not with `--suppress-rule`, not by recreating the files.
A baseline entry carries no reason and never expires, so it reads as debt forever and hides real
regressions in the noise.

Every finding must therefore be either fixed or covered by a named `files:`-scoped block that spells
out WHY. `eslint.config.mjs` holds those for the fast pass; type-aware rules (the `no-unsafe-*`
family, `require-await`, `no-floating-promises`) must be exempted in `eslint.types.mjs` **after**
`...typeChecked` — a block for them placed in `eslint.config.mjs` is silently overridden and does
nothing.

### Do not bypass the git hooks

`pre-commit` runs lint-staged (`eslint --fix` + Prettier on staged files). `pre-push`
runs `type-check` + `lint` over the whole package, because a type error your change
caused in a *different* module is invisible to a staged-files check.

Do not get around them — not with `--no-verify` or `-n`, not with `HUSKY=0`, not by
unsetting `core.hooksPath`. **Reaching for the flag because a check went red is
exactly the thing being ruled out.** A failing hook is a real finding; fix it.

**One legitimate exception: when the HOOK is the hazard, not the code.** lint-staged
stashes the working tree to isolate staged content, and on a very large commit that
stash is a genuine risk — it is how this tree was once reduced to 29 files with a
truncated source file mid-session. If you bypass for that reason you must first run
the equivalent checks by hand over the whole package (`npm run lint`,
`npm run type-check`, `npx prettier --check .`) and say so, with the reason, in the
commit message or to the user. Never bypass silently, and never to save time.

**Little stands behind the hooks.** A merge requires the Flamingo review
(`Flamingo Code Review / reviewed` and `/ security-reviewed`), not a green build. On a pull
request the build workflow (Prettier, the test suite, the build, Storybook) runs only with the
`build` label; in the merge queue it always runs. Config-smoke, tsc and both lint passes run only in
`Flamingo Code Review / tests and checks`, which starts on request. So a finding you bypass here can
reach `main`: run `npm run verify` before you hand off a diff.

## Core Rules (read before editing)

### 1. Check if a component already exists before creating a new one

Before writing any new component, **search the codebase first** to avoid duplicates:

- Grep for similar names (`ProviderButton`, `*-button`, `*-card`, etc.)
- Check `src/components/ui/`, `src/components/features/`, `src/components/navigation/`, `src/components/icons-v2-generated/`, `src/components/layout/`
- Check the main consuming apps too — a component may already exist there and be ready to migrate into the core library
- If something close exists: extend it (new variant, new prop) instead of cloning

Only create a new file when no suitable component exists. Duplicating a component is almost always wrong — the core library exists to prevent exactly that.

### 2. No hardcoded styles — always use ODS tokens

This applies to hand-written styles and to code generated from Figma MCP output. Figma MCP returns React+Tailwind with raw hex colors, pixel sizes, and font shorthands — that output is a **reference, not final code**. Translate it to the ODS token system before committing.

The full canonical ODS token rules (colors, spacing, typography, Figma workflow) live in a single
source-of-truth file in this package. It is the same file consumer apps `@import` from the published
package, so **edit the rules only here**:

@src/ODS_TOKEN_RULES.md

### 3. Links, pictures and forms are the library's primitives, never raw tags

A link is `Link` from `src/embed-shims/next-link`, a picture is `Image` from `src/embed-shims/next-image`.
Never write a raw `<a>` or `<img>` in a component: the boxed ones are the host's router link and image
optimizer where a host registered them, and a plain anchor or image everywhere else, so one component is
right in every host.

- A form is `Form` from `src/components/ui/form`: it opts out of HubSpot's collected-forms script, which otherwise
  reads every form on a page. Give it `noValidate` when the form words its own errors.
- Lint enforces all three: `flamingo/no-raw-anchor`, `@next/next/no-img-element` and `flamingo/no-raw-form`. The only exemptions are the
  named blocks in `eslint.config.mjs` (the primitives' own fallbacks, a `blob:` preview).
- The boxed `Image` is also where a picture gets its address and its credential (`useAuthedImage`,
  `src/hooks/use-authed-image-src.ts`, over `useAuthedAsset`). The host's `EmbedAuthAdapter.resolveAssetUrl` moves a
  backend path to its gateway, and `assetLoadMode` decides how it loads (`AssetLoadMode` in
  `src/utils/embed-authed-fetch.ts` lists the hosts): natively, or waiting for the credential, fetched with it and
  drawn from a blob. A picture drawn any other way 401s where auth rides in a header, or never reaches the gateway.
- A picture with a fallback (initials, a placeholder) takes it from `useImageFallback` (`src/hooks/use-image-fallback.ts`).
  A picture that can need the host's bearer (an avatar or a logo from the host's data) keys it on the store's answer,
  `useImageFallback(useAuthedImageSrc(src))`, as `SquareAvatar` does: the component then keeps holding the store
  entry, so a fetch that got no answer, or a 401 the session can refresh past, is retried and the picture comes back.
  Keyed on the raw URL, the failed picture lets go of the entry and nothing retries it. Public pictures (the entity
  cards' covers) may key on the URL. Never hide a picture or show the fallback by writing to the DOM in `onError`
  (`hideOnError` and a few older components still do; do not copy them): React does not undo the write, so when a src
  that loads arrives, the fallback is still showing.
- A component that needs to know whether its picture is waiting, ready or failed reads `useAuthedAsset`, not a
  module cache of its own.
- A picture whose slot the caller measured asks for that width with `optimizedWidth` (the host's resizer
  answers the URL). Do not build a resized URL by hand next to an `<Image>`.
- An AI agent's picture is its identity's (`AgentMark`, `EntityIcon`, fed by `AgentIdentityProvider`). The
  library packages no picture of an agent.
- A random id is `randomId()` (`src/utils/random-id.ts`); no caller carries its own `crypto.randomUUID` fallback.

### 4. React Hooks — always at the top, unconditionally

```typescript
// BAD — hook after early return
export function X() {
  if (cond) return null
  const data = useSomeHook()  // error
}

// BAD — hook in try/catch
try { const x = useSearchParams() } catch {}

// GOOD — all hooks first, then conditions
export function X() {
  const data = useSomeHook()
  const router = useRouter()
  if (cond) return null
  return <div>{data}</div>
}

// GOOD — conditional logic inside the hook
useEffect(() => {
  if (!enabled) return
  // work
}, [enabled])
```

## Package Architecture

### Modular exports (optimized for tree-shaking)

```typescript
import { Button, Card, ModalV2 } from '@flamingo-stack/openframe-frontend-core/components/ui'
import { AuthProvidersList, ProviderButton } from '@flamingo-stack/openframe-frontend-core/components/features'
import { useDebounce, useToast } from '@flamingo-stack/openframe-frontend-core/hooks'
import { cn, getPlatformAccentColor } from '@flamingo-stack/openframe-frontend-core/utils'
import '@flamingo-stack/openframe-frontend-core/styles'
```

**Server/client split**: the ESM build gives every client module its own `"use client"`, so a name is a client reference exactly when the module that defines it is a client module (a barrel has none). The CommonJS bundle has it once per entry. The server-safe entries are the first block of `tsup.config.ts` (`types/*`, `utils` and its subpaths, `platform-domains`, `schemas/*`, `components/faq/json-ld`, `components/features/mux-origins`, …); a module they reach must not touch React context. `utils` must never transitively import `src/contexts/*` (rule in `src/contexts/index.ts`).

**A host's data hooks live in the host** — `src/hooks/api/index.ts` is intentionally empty: share types + pure fetch functions instead. The React Query hooks that do live here (chat, tickets, onboarding guides, agent identities, meeting booking) feed this lib's own components and run on the host's `QueryClientProvider`; `@tanstack/react-query` is a peer dependency, so never bundle a second copy.

### Platform-aware theming

- The platforms are `PlatformName` in `src/types/platform.ts`
- `NEXT_PUBLIC_APP_TYPE` names the platform an app is; `data-app-type` on `<body>` switches its CSS variables, the brand accent and links only
- Light and dark are the other axis, `data-theme` on `<html>`: surfaces, text, borders, status colors (`src/styles/README.md`)

### ODS (OpenFrame Design System)

- All tokens are CSS custom properties
- Typography and spacing step per breakpoint (`src/styles/ods-responsive-tokens.css`)
- Full semantic color palette with state variations, in a light and a dark theme

### Directories

- `src/components/ui/` — base primitives (Button, Card, Input, ModalV2, Skeleton, data-table/, file-manager/, …)
  - `data-table/` has two layouts: card rows (the default) and the opt-in grid (`layout="grid"`). What a table needs before it moves to the grid: `docs/DATA_TABLE_GRID.md`
- `src/components/layout/` — **PageLayout + TitleBlock (⛔ FROZEN — never modify)**, ListPageLayout, PageHeading
- `src/components/features/` — composed business components (auth, notifications/, time-tracker/, board/, ai-enrich/, FigmaPrototypeViewer, video pipeline, admin managers)
- `src/components/navigation/` — Header, AppLayout, NavigationSidebar, SlidingSidebar, StickySectionNav
- `src/components/chat/` — embeddable Mingo/Fae chat. `engine/` is the one chat engine every host runs on (`useChatEngine`), `src/chat-protocol/` the wire decoding and the message reducers under it
- `src/components/tickets/`, `docs/`, `embeds/`, `help-center-pages/`, `onboarding-guides/`, `faq/`, `contact/`, `case-studies/`, `related-content/` — content/page verticals
- There is ONE icon set, `icons-v2`: every icon, logo and platform mark is a generated component with `size`, `className` and one `color`. A mark drawn in more than one colour has `secondaryColor` / `tertiaryColor` props. An icon's own default colours are ODS tokens in `src/components/icons-v2/icon-colors.json`; `npm run generate:icons <category> <icon>` adds one icon without touching the rest. A new icon is an SVG in `src/components/icons-v2/<category>/`; never a hand-written icon component.
- `src/components/icons-v2/` (raw SVGs) → `src/components/icons-v2-generated/` (SVGR output, the `components/icons-v2` export) — one icon at a time, `npm run generate:icons <category> <icon>`
- `src/hooks/ui/` `hooks/state/` (URL-state: useApiParams, useQueryParams, introspector) `hooks/platform/` `hooks/nats/`; `hooks/api/` is intentionally empty
- `src/nats/` — nats.ws client, NatsProvider, `buildNatsWsUrl`
- `src/embed-shims/` — next/router|link|image|dynamic registration shims for non-Next consumers
- `src/contexts/` — client-only runtime contexts (EndpointsRuntime, ChatRuntime, AssistantRuntime, PageRecord, PageTopics)
- `src/styles/` — `index.css` + `ods-*.css` token modules
- `src/utils/` — `cn.ts`, `format.ts`, `platform-identity.ts`, `platform-config.tsx`, `ods-color-utils.ts`, `access-code-client.ts`, …
- `src/platform-domains.ts` — edge-safe platform→domain SSOT (own subpath export)

### TypeScript

- Strict mode, zero-errors policy
- Path alias `@/*` → `./src/*`
- ES2020 target

### Tailwind

Consumers use the shared preset, and take their content list from `appStyleSources`, which walks what their routes import. A glob over this lib's whole `src/` or `dist/` puts every component's classes into the stylesheet every page waits for (`README.md`, "Tailwind Config"):

```javascript
import designSystemConfig from '@flamingo-stack/openframe-frontend-core/tailwind.config.ts'
import { appStyleSources } from '@flamingo-stack/openframe-frontend-core/style-sources'

export default {
  presets: [designSystemConfig],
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

Breakpoints are non-standard: `md` **800px**, `lg` 1280px, `xl` 1440px. The preset maps the `ods-attention-*` palette classes, but they are **legacy-only** — new and modified code uses the semantic `ods-error/success/warning` tokens, which alias the same palette 1:1 (`text-ods-attention-red-error` ≡ `text-ods-error`, `bg-ods-attention-red-error-secondary` ≡ `bg-ods-error-secondary`). Alpha modifiers work (`bg-ods-error/20`: the preset mixes the color with `color-mix`), but where a `-secondary` token exists it is the designed tint: use that.

## Key Component Systems

### Authentication

- **`AuthProvidersList`** — the list of SSO buttons a login page shows; the host passes `enabledProviders` (`SSOConfigStatus[]`) and `onProviderClick`
- **`ProviderButton`** — one SSO button (microsoft / google / slack / github / apple)
- **`src/components/features/auth/`** — the login, signup, join and password-reset forms and the shells around them

### Modal

`ModalV2` (`src/components/ui/modal-v2.tsx`), in-house, not Radix Dialog: portalled to `<body>`, Escape and backdrop close, focus contained and returned, scroll block, `z-[1300]`. `size` is `default`, `medium` (a form) or `wide` (with `ModalV2TwoColumn`). The older `Modal*` is deprecated.

```typescript
import { Button, ModalV2, ModalV2Content, ModalV2Footer, ModalV2Header, ModalV2Title } from '@flamingo-stack/openframe-frontend-core/components/ui'

<ModalV2 isOpen={open} onClose={close}>
  <ModalV2Header>
    <ModalV2Title>Title</ModalV2Title>
  </ModalV2Header>
  <ModalV2Content>…</ModalV2Content>
  <ModalV2Footer>
    <Button variant="outline" onClick={close}>Cancel</Button>
    <Button onClick={confirm}>Confirm</Button>
  </ModalV2Footer>
</ModalV2>
```

### Toast

**Sonner-based** (`src/components/ui/toaster.tsx` wraps sonner's `showToast`), stacked by sonner's own z-index, above everything. Use `useToast()` (`src/hooks/use-toast.ts`) — it normalizes `variant: 'destructive'` → sonner `'error'`, so both spellings work in consumers.

### Button

`variant` is one of two kinds (`src/components/ui/button/`):

- a push button: `accent` (the default), `outline`, `transparent`, `destructive`, `warning`, `inverted`, `glyph`, `overlay`, `link`, `bare`
- a control drawn as something else, which owns its whole box and its states (`BUTTON_KIND_CLASS` in `button-styles.ts`): `field`, `row`, `rail`, `tab`, `segment`, `chip`, `card`, `cell`, `stepper`. A call site's `className` on these is layout only, never a color

`href` renders the boxed `Link`: `onClick` still fires and `data-*` (a tone, a state) reaches the anchor; `loading`, `leftIcon` and `rightIcon` are props. Two click targets in one button are `SplitButton`.

### Skeleton

A component draws its own loading form from the parts in `src/components/loading/` (`UnifiedSkeleton`, `TextSkeleton`, `TextLineSkeleton`, `MediaSkeleton`, `InteractiveSkeleton`). All draw the one shared surface (`SKELETON_SURFACE_CLASS`, `src/components/ui/skeleton-surface.ts`). When to show them: Loading States, below.

### Tooltip

Radix-based, `z-[1400]`: above a modal (`z-[1300]`), and inside a `ModalV2` or a `Drawer` it portals into that container. `Dialog` (`z-[9999]`) and `Sheet` (`z-[9998]`) provide no container, so a tooltip opens under them: for content with tooltips use `ModalV2` or `Drawer`. Wrap the trigger in `TooltipProvider`.

### SiteHeader

`autoHide` prop of `SiteHeader`: true hides on scroll-down/shows on scroll-up, false stays fixed. Z-index `z-[50]`. `border-ods-border` is always applied.

### StickySectionNav

Paired with `useSectionNavigation(sections, { offset })` (`offset` defaults to 100). A click scrolls through `scrollElementIntoView`, the helper every in-page anchor uses; the `isScrollingFromClick` flag keeps scroll detection from fighting it. `orientation="horizontal"` makes it a bar across the page (a pill row, with `brand` and `action`). It does not hide itself on a phone: the host does.

### SiteFooter

Driven by the same `SiteNav` as the header (`nav`), plus `logo`, `name`, and slots for what a platform adds: `cta`, `secondaryCta`, `social`, `brandExtra` (`src/components/navigation/site-footer.tsx`).

### FigmaPrototypeViewer

Location: `src/components/features/figma-prototype-viewer.tsx`.

- PostMessage navigation via Figma Embed Kit 2.0 (`NAVIGATE_TO_FRAME_AND_CLOSE_OVERLAYS`) — no iframe reloads
- Event-driven loading via Figma's `NEW_STATE` event — no timeouts
- Split mobile/desktop config: `desktopFileKey` / `mobileFileKey`, `desktopStartingPoint` / `mobileStartingPoint`, `desktopContentDimensions` / `mobileContentDimensions`
- Per-section `startingNodeId` (desktop) and `mobileStartingNodeId`
- Env-var overrides: `NEXT_PUBLIC_FIGMA_DESKTOP_FILE_KEY`, `NEXT_PUBLIC_FIGMA_MOBILE_FILE_KEY`, `*_STARTING_POINT`, `*_WIDTH`, `*_HEIGHT`, `NEXT_PUBLIC_FIGMA_DEBUG`
- Priority order: env > component config > defaults
- Mobile touch gesture detection with 500ms interaction window for page-scroll vs iframe-interact

The single `fileKey` is deprecated: use the split config.

### Video

`<Video>` (`src/components/features/video.tsx`) is the one player, for Mux and YouTube sources alike. A YouTube source shows a poster first and loads the `youtube-nocookie` iframe on play.

### ParallaxImageShowcase

Framer Motion. Global mouse tracking (window-level) + scroll-based transforms. Three-layer depth. `layout` is `non-boxed` (the default), `boxed` (with `logoElement`) or `grid` (with `shadow`). `intensity` scales the motion in all three.

### PageLayout

The shell of a page: breadcrumbs, title, actions, content (`src/components/layout/page-layout.tsx`; frozen, see Directories). `PageContainer` and its variants (`page-container.tsx`) are deprecated in favour of it.

### Breadcrumbs, and leaving a page
A page says where it sits with one row of breadcrumbs and has no back button (lint: `flamingo/no-page-back`).

- **Levels**: `breadcrumbs={[{ label, href }]}` on `PageLayout` or `TitleBlock`, outermost first; `PageTrail` for a page that draws its own title. Leave out the page itself: it is the title. A name still being read is `loading: true` on its level. A page right under Home draws none (`isBelowTopLevel`). In an app shell (`PageTrailSlot`) the header draws them.
- **A click on a level** is `crumbClick`, for every site: the level opens as the person left it, with its filters and page. A list shown on several pages names them with `shownAt`; unsaved work asks through `onLeave`; a page that keeps its record in another query param than `id` names it with `recordParam`.
- **Leaving a page that is done with** (Cancel, a save, a deleted record) is `leavePage(router, to)` or `useLeavePage(to)`, never `router.push` or `router.back`. `{ exactly: true }` for a control that names the page it goes to.
- **The browser's history is read in `src/utils/history-entries.ts` and nowhere else**: `historyEntries` lists it, `entriesFromHere` and `entriesBehind` walk it, `subscribeToHistory` says when it changes, `pageOf` says which page an entry shows. Never open `window.navigation`, or find an entry by its index, in a component or an app.
- **A step inside a window** (a booking's form to its calendar, a record in a drawer) has no address: `StepBackButton`, its file named in the `window-steps` block of `eslint.config.mjs`.

## Platform Configuration (single source of truth)

Two modules own every per-platform value; never re-declare one inside a component:

- `src/utils/platform-identity.ts` — strings and colors: `getPlatformDisplayName`, `getPlatformDescription`, `getPlatformAccentColor`, `platformDisplayNames`, `platformColors`, `PLATFORM_BRAND`. No JSX, so scripts and server code can import it by its own subpath
- `src/utils/platform-config.tsx` — icons and select options built on it: `getPlatformIconComponent`, `getSmallPlatformIcon`, `platformOptionsOf`

A new platform starts as a member of `PlatformName` (`src/types/platform.ts`): the `Record<PlatformName, …>` maps then fail to compile until each has its entry. The compiler does not see its name, description and slogan in `platform-identity.ts`, nor its `[data-app-type='…']` block in `src/styles/ods-colors.css`.

## Access Code System

Client utilities at `src/utils/access-code-client.ts`:

```typescript
validateAccessCode(email, code, endpoints)            // check only
consumeAccessCode(email, code, endpoints)             // mark as used
validateAndConsumeAccessCode(email, code, endpoints)  // both
useAccessCodeIntegration()                            // React hook: the same, endpoints bound
```

The host names the endpoints (`EndpointsRuntimeContext.accessCode`: `validateUrl`, `consumeUrl`). Codes are one-time-use; validate first, then consume *after* successful registration.

Types in `src/types/access-code-cohorts.ts`.

## Loading States

The rules, with their ids and exemptions, are the header of `src/loading-standard/engine.mjs`; the lib's own test (`src/__tests__/loading-standard.test.ts`) and every host's gate run that engine. In short:

- A component draws its own loading form: it reads `useLoadingScope()` and renders its real structure with skeleton parts in place of the data. No separate `XSkeleton` beside it, and no `isLoading ? <Grid of bars /> : <X />` at the call site
- `LoadingSuspense` is the one Suspense boundary. The component that waits returns it, around its own reader; it never wraps a page
- No spinner, no "Loading…" text and no pulse of your own
- The loading form takes the room of the content, so nothing jumps when the data arrives
- Controls keep their state through a refetch: a chosen filter stays chosen while the results load
- Order: auth, then data, then the empty state or the content

## Common Gotchas

- **External images** (e.g. Google avatars): in a component use `useProxiedImageUrl(url)`, which reads the host's proxy from the chat runtime — direct external URLs get blocked by ad-blockers / privacy extensions. `getProxiedImageUrl` proxies only when it is given a `proxyPrefix`.
- **URLSearchParams**: `.get()` returns `null`, not `undefined`, for missing keys. Handle accordingly.
- **Dynamic routes** (Next.js 15 and later): params are `Promise<{ id: string }>` — must `await params`.

## Development Workflow

- **Consumers only see built output** — after every change run `npm run build && npm run yalc:push` (or keep `npm run yalc:watch` running). Editing `src/` alone does nothing for linked apps. The styles and the Tailwind preset ship as source: they need the push, not the build.
- The consumer must be yalc-linked first (`npm run core:link` in `openframe-oss-frontend/apps/web`); apps periodically get de-yalc'd back to a pinned release — check the consumer's `package.json` before assuming a push reaches it.
- Type-check before shipping (`npm run type-check`, zero errors).
- Test across all platforms before releasing a breaking change — this package has many consumers and no semver discipline (0.0.x).

## Best Practices

1. **Reuse over recreate** — search first (see Core Rule 1)
2. **ODS compliance** — tokens only, no hardcoded colors or raw font sizes (see Core Rule 2)
3. **Hooks** unconditional at the top (see Core Rule 4)
4. **Platform agnostic** — core components must work across all platforms
5. **TypeScript strict** — zero errors
6. **Accessibility** — ARIA, keyboard, focus management
7. **Mobile-first** responsive design
8. **Loading states** drawn by the component itself (see Loading States)
9. **Error feedback** via toast
10. **Z-index** from the hierarchy in `src/ODS_TOKEN_RULES.md`, don't invent
