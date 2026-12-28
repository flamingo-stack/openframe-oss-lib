# react-embedding-example

A standalone **Vite + React** app that embeds the chat (`EmbeddableChat`) and every
page-level content surface from `@flamingo-stack/openframe-frontend-core` (onboarding
guides, roadmap, delivery, product releases, authors, FAQ, trust center, legal, contact,
tickets, announcements), talking to the multi-platform hub through a **`/content` reverse proxy**.

Credentials are pasted once on the app's `/debug` page (localStorage), so
the chat greets that user with no client-side auth — exactly how a real embedder works.

## How this maps to production

In production the client is React and the proxy is an existing **Spring Boot** service. The
local proxy here (`proxy/`, or Vite's built-in dev proxy) is a stand-in that only
rewrites paths:

1. Rewrite `/content/api/*` → `${HUB_ORIGIN}/api/*`.
2. Forward request headers untouched — credentials are CLIENT-side: the app's
   `/debug` page stores a platform API key + act-as email in localStorage, and
   every surface attaches `Authorization: Bearer` + `X-Chat-Act-As` itself.
   (Production Spring Boot may still inject gateway credentials server-side —
   its deployment's concern, not this example's.)

The React client is byte-identical in both — it only ever calls `/content/api/...`.
The proxy holds NO credentials; the key + identity live in the browser's
localStorage (`chat.proxy-auth.v1`), set once on `/debug`.

```
Browser SPA ──fetch('/content/api/...')──▶ proxy (path rewrite only) ──▶ hub /api/*
```

## Prerequisites

1. **The lib is yalc-linked** (`file:.yalc/@flamingo-stack/openframe-frontend-core`
   in `package.json` — same yalc-watched lib the multi-platform-hub consumes).
   You don't need to set anything up by hand — `npm run dev` runs
   `scripts/ensure-setup.mjs` first, which:

   - builds the lib if `../openframe-frontend-core/dist` is missing,
   - `yalc publish`es + `yalc add`s if `.yalc/` is missing,
   - `npm install`s if the lib's 74 transitive deps haven't been pulled
     into the embed's own `node_modules` yet.

   Each step is gated on the artifact it produces, so warm runs are sub-100ms.
   Once set up, the lib's `yalc:watch` script (run alongside dev from the lib
   directory) does `yalc push --changed` on every dist rebuild and Vite's
   optimizeDeps cache invalidates on the version bump — no `--force` needed.
2. **Run the hub** locally on `:3000` (or point `HUB_ORIGIN` elsewhere). From a Claude/IDE
   subshell prefix with `unset ANTHROPIC_API_KEY` (Claude Desktop shadows it and chat 500s):
   ```bash
   unset ANTHROPIC_API_KEY && npm run dev:openframe   # in the hub repo
   ```
3. **Paste credentials on `/debug`.** Mint a key in the hub's `/admin/api-keys` (on the
   platform `HUB_ORIGIN` points at — keys are platform-bound), open this app's `/debug`
   page, and paste the key + the act-as email. They persist in localStorage; every surface
   attaches them client-side. A missing/wrong key surfaces as
   `401 CHAT_PROXY_AUTH_INVALID`.

## Run

```bash
cp .env.example .env          # edit HUB_ORIGIN if the hub is not on :3000
npm install
npm run dev                   # Vite dev server proxies /content → hub (no credential injection)
# → open the printed URL, paste creds on /debug, and the chat greets that user.
```

Built-app path (uses the standalone Node proxy instead of Vite's):
```bash
npm run build && npm run preview:proxy
```

## Configuration (`.env`)

| Var | Side | Purpose |
|-----|------|---------|
| `HUB_ORIGIN` | server only | Where `/content/api/*` is forwarded. Default `http://localhost:3000`. |
| `VITE_HUB_ORIGIN` | client | Public hub origin for new-tab "open full content" links. |
| `ANTHROPIC_API_KEY` | server only | The model key Mingo's chat loop calls Anthropic with (Mingo mode only). |
| `MINGO_MODEL` | server only | Mingo's model. Default `claude-opus-5-5`, the AI service's production default. |
| `HUB_MCP_API_KEY` | server only | The platform key Mingo calls the hub's MCP server with (the AI service's own variable name). Unset: the browser's `/debug` key. |

> There is intentionally **no chat-source / platform variable**. The client is platform-agnostic: the chat wire resolves `source` server-side (the hub's `currentPlatform()`), client-side same-tab/new-tab link decisions fall back to an origin comparison, and the chat-history namespace falls back to a lib default. Point `HUB_ORIGIN` at any platform's hub and it just works.

## Guide and Mingo

The chat's corner switch picks which chat answers:

| Mode | Who answers | Path |
|---|---|---|
| Guide | The hub's own chat, the Help Center chat | browser → `/content/api/docs/chat` → hub |
| Mingo | The OpenFrame AI agent, as production runs him | browser → `/agent/mingo/chat` → [`proxy/agent.mjs`](proxy/agent.mjs) (Anthropic) → hub `/api/mcp` |

Mingo's loop is a port of the OpenFrame AI agent service (`openframe-saas-ai-agent`, openframe-saas-tenant): it reaches
the hub ONLY over its MCP server, with the same rules (each function in [`proxy/agent-mcp.mjs`](proxy/agent-mcp.mjs) and
[`proxy/agent-slash.mjs`](proxy/agent-slash.mjs) names the Java class it mirrors): the hub's read tools minus
`ask_guide`, `confirm_proposal` and `get_entity_cards`; search previews removed and the hub's answer rules attached to
docs results; slash commands resolved through MCP `prompts/get`, a forced tool offered alone on the first round; and a
command the hub marks `responseMode: direct` answered with its tool's result unchanged (`/what-can-you-do` as chips).
His opening screen and the "/" menu are the hub's, as in the OpenFrame app.

What it does not have: the AI service's own tools (devices, scripts, Fleet, tickets…: they need a tenant), write
tools and their approval step, its system prompt rules (Java constants; a copy would drift), and saved conversations
(they live in the server's memory). Fae is not offered: in production she runs in the desktop client with device
tools only, no hub tools.

## How it's wired

- **Single base.** The `/content` prefix lives once in [`proxy/content-prefix.mjs`](proxy/content-prefix.mjs);
  every endpoint derives from it in [`src/config/endpoints.ts`](src/config/endpoints.ts) (the `EP` map).
- **Runtime.** [`src/providers/content-runtime.ts`](src/providers/content-runtime.ts) builds the
  lib's `ChatRuntime` + `EndpointsRuntime` from `EP`; mounted (memoized) in
  [`app-providers.tsx`](src/providers/app-providers.tsx) alongside `QueryClientProvider`.
- **Routing.** [`embed-router-bridge.tsx`](src/providers/embed-router-bridge.tsx) adapts
  react-router into the lib's `embed-shims` so lib pages navigate in-app.
- **Theme.** `data-theme="dark"` on `<html>` drives the ODS tokens shipped by the lib's
  `/styles` import — no theme provider needed.

## Endpoint map

All client calls use `/content/api/...`. Per-surface retargeting:

| Surface | Endpoint(s) | Retargeted via |
|---------|-------------|----------------|
| Chat (`EmbeddableChat`) | `/content/api/docs/chat`, `/commands`, `/auth/identity`, … | `ChatRuntime` |
| Onboarding catalog/detail | `/content/api/onboarding-guides[/:slug\|/sections]` | props-driven fetch (`content-api.ts`) |
| Roadmap | `/content/api/roadmap`, `/roadmap/vote`, `/roadmap/:id` | `items` + `buildRefreshUrl` + `votingOptions` |
| Delivery | `/content/api/delivery/{completed,in-progress}` | `completedApiEndpoint` / `inProgressApiEndpoint` |
| Release detail | `/content/api/product-releases/:slug`, `/roadmap` | host-resolved `release` / `isLoading` / `error` + injected section |
| Authors (`ArticleAuthorByline` + `RelatedContentSection authorId`) | `/content/api/related-content?authorId=…` + per-type list endpoints, `/content/api/image-proxy` (avatar) | `apiBaseUrl` prop + ambient `ChatRuntime` |
| Trust center (`TrustCenterPage`) | `/content/api/trust-center` (+ `/content/api/contact` for document requests) | `endpoint` prop (`EP.trustCenter`) + `EndpointsRuntime.contactUrl` |
| Download (`DownloadAppsPage`) | `/content/api/downloads` | `endpoint` prop (`EP.downloads`); the store links and the install QR code are lib constants |
| Legal | `/content/api/legal/:docType` | `apiEndpoint` |
| Contact | `/content/api/contact` | `EndpointsRuntime.contactUrl` |
| Announcements | `/content/api/announcements/active` | `EndpointsRuntime.announcementsUrl` |

### Announcement bar (dual mode, this app = client-only)

`<AnnouncementBar />` is mounted prop-less in `app-shell.tsx` — client-only mode for
hosts without SSR. It reads `EndpointsRuntime.announcementsUrl`; the `/content` proxy
forwards the request and the hub returns ITS OWN active announcement (resolved
server-side via `currentPlatform()`) — the platform is never sent as a parameter and
no per-component URL exists. The bar fetches once on mount (animated entrance),
refetches only on tab refocus when its data is older than 60s (no polling), and
persists dismissal in a cookie on this embed's domain. SSR hosts (e.g. the hub
itself) use the other mode instead: resolve the announcement plus the dismissal
cookie server-side and pass `initialAnnouncement` so the bar renders in the first
HTML byte with zero layout shift.

### Video captions (`endpoints.captionsUrlPrefix` — standard runtime wiring)

Since lib **0.0.543** captions are no longer burned into video pixels. Every caption —
main video AND highlight reel — is a native `<track>` served from the hub's
`/api/captions/<entityType>/<entityId>?v=<hash>[&variant=highlight]` route. Wiring is
the SAME as every other endpoint: one `EP.captions` entry (`src/config/endpoints.ts`)
set as `endpoints.captionsUrlPrefix` in `content-runtime.ts`. Unset, the lib falls back
to the same-origin relative `/api/captions` (what the hub uses).

Every video surface — release detail, onboarding guide detail, the walkthrough widget —
derives both track URLs through the lib's `getEntityCaptionUrls` /`rebaseCaptionsUrl`
(`components/features/captions-url.ts`) reading that one prefix from the runtime, so no
page-level captions code exists anywhere in this app, and no extra proxy rule is needed
(the captions endpoint rides the standard `/content/api/*` mapping). Don't point tracks
at the hub origin directly instead: cross-origin `<track>` also requires `crossOrigin`
on the `<video>` element, which the lib's `<Video>` doesn't set — the proxy route is the
supported path.

### Two documented `/api` exceptions (dev only)

Two lib surfaces still hardcode bare `/api` with no override prop today:
- the onboarding **catalog's in-view doc-search** → `/api/docs/search`
- the **tickets** hooks → `/api/chat/agent/{find-ticket,ticket-action,list-engagements}`

`vite.config.ts` (and `proxy/server.mjs`) add a narrow fallback that forwards just those two
prefixes to the hub. Everything else rides `/content`. The clean fix (recommended) is a small
lib change so these read their base from the runtime — forward a `searchEndpoint` prop from
`OnboardingGuidesCatalogView`, and derive the tickets paths from a single `agentBaseUrl` on
`ChatRuntime.endpoints`. After that, drop the fallback rules.

## Configuring URL endpoints

Every hub call is `/content/api/<path>`, and every such string is derived **once** from the
shared `/content` prefix — no endpoint literal appears twice.

| To change… | Edit | Effect |
|---|---|---|
| **Which hub** the proxy forwards to | `.env` → `HUB_ORIGIN` (server) + `VITE_HUB_ORIGIN` (client, new-tab links) | `/content/api/*` → `${HUB_ORIGIN}/api/*` |
| **The client-facing namespace** (`/content`) | `proxy/content-prefix.mjs` (single source, imported by client + proxy + Vite) | renames the prefix everywhere at once |
| **An individual endpoint** | `src/config/endpoints.ts` (the `EP` map) | every page/runtime reads from `EP`, so one edit retargets all callers |

`EP` is the single table; `src/providers/content-runtime.ts` feeds it into the lib's
`ChatRuntime.endpoints` + `EndpointsRuntime`, and each page passes the relevant `EP.*` to
its component's endpoint prop. To repoint a surface, change its `EP` entry — never hand-write
a URL in a page.

## Configuring routes & navigation

Two distinct concerns, configured in two places:

### 1. The app's own page routes — `src/app-routes.tsx`

Plain react-router; each `<Route>` mounts a lib page. The paths are yours, but they must
match what you tell the lib about *where content lives* (§2–3) so a chat card and a nav link
land on the same place.

```tsx
<Route path="roadmap"        element={<RoadmapPage />} />
<Route path="delivery"       element={<DeliveryPage />} />
<Route path="releases/:slug" element={<ReleaseDetailRoute />} />
```

### 2. Where *content* navigates — `composeContentUrl` (in `content-runtime.ts`)

When the chat renders an entity card (release, roadmap item, …) or a page lists links, the
lib asks **one resolver** "where does this go?". Wire it once → chat cards and page links
agree. The server answers every record's address; the lib's one embedder composer opens a record
on the page this app names for it, and every other record at the server's address.

```ts
composeContentUrl: makeEmbedderComposeContentUrl({
  // A record with no address of its own opens the hub.
  contentOrigin: HUB_PUBLIC_ORIGIN,
  // The pages this app has: each one named, every other record opens on the hub in a new tab.
  routes: {
    onboardingGuide: slug => `/onboarding-guides/${slug}`,
    release: slug => `/releases/${slug}`,
    knowledgeBase: '/knowledge-base',
    roadmap: '/roadmap',
    delivery: '/delivery',
    legalDocument: docType => `/legal/${docType}`,
    trustCenter: '/trust-center',
  },
}),
```

The same routes answer for a page named by its **address** (a cited website page, a link written in an answer or a
document), through `navigation.ownPage`. A page that is the same on every site (`SharedPageRoutes`) opens in the app
when it is named there, and at its own address when it is not:

```ts
navigation: { mode: 'host', navigate, ownPage: href => sharedPageHref(href, CONTENT_ROUTES) },
```

| Content type | Resolution | Lands at |
|---|---|---|
| `onboarding_guide`, `product_release` | a detail route | in-app, by slug |
| `roadmap_item`, `delivery_item` | a list route | in-app `/<route>?search=<id>` (filtered to that item) |
| a legal document, the trust center, the roadmap… by address | `ownPage` | in-app, at its `#section` |
| `podcast`, `webinar`, `blog_post`, `author`, … | the server's address | hub, new tab |

### 3. Where *doc chips* navigate — `docPlatformTargets` (in `content-runtime.ts`)

Doc chips (`markdown` = product docs, `data_room_doc` = data room) carry no public URL, so
they're routed **per `documentType`** to the platform whose public doc viewer hosts them — a
chat mixing several doc sources sends each to its own home, no single static fallback:

```ts
docPlatformTargets: {
  markdown:      { platform: 'flamingo',    basePath: 'knowledge-base' },
  data_room_doc: { platform: 'company-hub', basePath: 'data-room' },
},
// markdown chip → getPlatformUrl('flamingo')/knowledge-base/<path>, opened in a new tab.
```

### 4. Shared-page chrome — `DevSectionPage` props

The roadmap / delivery / releases pages share `DevSectionPage`. Its hero **title**,
**subtitle**, and **back button** default to the section's (OpenFrame) copy but are
per-page overridable — nothing is hard-shared:

```tsx
<DevSectionPage
  sectionKey="roadmap"
  title="Our Roadmap"                          // override the default hero title
  subtitle="What we're shipping next."         // override the default subtitle
  backButton={{ label: 'Back', href: '/' }}    // customize, or `false` to hide
>
  <RoadmapView … />
</DevSectionPage>
```

## Add a surface

1. Add the endpoint(s) to `EP` in `src/config/endpoints.ts`.
2. Add a page under `src/pages/` that renders the lib component (data via `content-api.ts` or
   the component's own endpoint props).
3. Register one `<Route>` in `src/app-routes.tsx`.
4. If the chat can reference this content, point the lib at the new page — add the type to
   `hostedTypes` / `overrides` in `composeContentUrl` (see *Configuring routes & navigation*).

## Troubleshooting

- **`[vite] Failed to load url …/dist/components/<x>/index.js`** — the lib is a `file:`
  dependency whose dev watcher (`yalc:watch`) runs `rm -rf dist && tsup` on every lib source
  edit. Vite reads the linked `dist` on demand, so a page load that lands in that ~1s rebuild
  window transiently can't find the file. It's harmless: **reload once the lib rebuild
  finishes**. If it persists, the lib build failed or is stale — rebuild it:
  `cd ../openframe-frontend-core && npm run build`.
- **Doc / roadmap / delivery chips don't navigate** — check `composeContentUrl` /
  `docPlatformTargets` in `content-runtime.ts` (see *Configuring routes & navigation*); an
  unmapped type falls back to Ask-only or the hub origin.
- **Chat 401s with `CHAT_PROXY_AUTH_INVALID`** — no credentials pasted on `/debug`, or the
  key is revoked / minted on a different platform than `HUB_ORIGIN` points at.
