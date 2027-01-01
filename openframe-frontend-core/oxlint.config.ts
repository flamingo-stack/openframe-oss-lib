import { defineConfig } from 'oxlint';

import { defineLint } from './oxlint-config/define.js';
import { ignores } from './oxlint-config/ignores.js';
import next from './oxlint-config/next.js';
import storybook from './oxlint-config/storybook.js';
import tests, { testSettings } from './oxlint-config/tests.js';
import typeChecked from './oxlint-config/type-checked.js';

/**
 * Files outside the TypeScript project (tsconfig.json includes only the src tree and leaves the stories out). Every rule
 * that needs no types still reads them.
 */
const OUTSIDE_THE_TYPESCRIPT_PROJECT = [
  'src/stories/**',
  '*.config.{ts,mts}',
  'vitest.setup.ts',
  '.storybook/**',
  'scripts/**',
];

/*
 * The one lint config: the editor, `npm run lint` and the review read it, the rules that need types included.
 *
 * The library ships Next-aware components (embed shims around next/image,
 * next/link) and keeps `next` as a devDependency, so it takes the `next` layer
 * rather than the plain `react` one — that is what makes rules like
 * nextjs/no-img-element meaningful here.
 *
 * Imports are relative rather than
 * `@flamingo-stack/openframe-frontend-core/oxlint-config/...` so the package
 * does not have to be installed into its own node_modules to lint itself, and
 * so a stale published copy can never shadow the working tree.
 *
 * Order is load-bearing: a later block wins over an earlier one.
 */
const blocks = [
  ...next,
  ...storybook,
  ...tests,
  ...typeChecked.map(block => ({ ...block, ignores: OUTSIDE_THE_TYPESCRIPT_PROJECT })),

  {
    // A module exports what it declares; only an index barrel re-exports (see ./oxlint-config/rules/re-exports.js).
    name: 'openframe-frontend-core/no-re-export',
    files: ['src/**/*.{js,jsx,mjs,ts,tsx}'],
    rules: { 'flamingo/no-re-export': 'error' },
  },

  {
    // Every extension the Next preset matches, not just ts/tsx: the rule prints
    // its "Pages directory cannot be found" warning from inside `create()`, so a
    // single unconfigured `.js` file in the repo is enough to emit it. Off since
    // 2026-08-24 — this is a library, there is no pages/ or app/ directory for
    // it to compare hrefs against, and there never will be.
    name: 'openframe-frontend-core/no-pages-dir',
    files: ['**/*.{js,jsx,mjs,cjs,ts,tsx,mts,cts}'],
    rules: { 'nextjs/no-html-link-for-pages': 'off' },
  },

  {
    // Three deliberate, permanent dependency-array decisions. Every other
    // `exhaustive-deps` finding in this repo was fixed (57 -> 3) — these are the
    // ones with no source-level expression, so they are declared here where the
    // reason is reviewable. A named block is the ONLY place an unfixed finding
    // may live in this repo — see CLAUDE.md:
    //
    //   - chat-message-list: `useImperativeHandle(ref, () => scrollRef.current,
    //     [scrollRef, isLoading])`. The factory does not READ `isLoading`, so
    //     the rule calls it unnecessary — but it is what forces the handle to be
    //     republished when the loading branch unmounts. Without it a parent that
    //     mounted the list while loading held `null` for the component's life.
    //   - use-auto-limit-tags: `placeholder` is not read either. It is rendered
    //     into an off-screen measuring node whose `offsetWidth` the callback
    //     DOES read, so the text changing must retrigger the measurement. No
    //     dependency array can say "re-run when this DOM measurement changes".
    //   - use-outer-or-default: the hook FORWARDS its caller's `deps` array to
    //     `useMemo`. `exhaustive-deps` cannot verify a forwarded array and
    //     `use-memo` (off for this file above) requires a literal.
    name: 'openframe-frontend-core/deliberate-dependency-arrays',
    files: [
      'src/components/chat/chat-message-list.tsx',
      'src/hooks/ui/use-auto-limit-tags.ts',
      'src/contexts/use-outer-or-default.ts',
    ],
    rules: { 'react/exhaustive-deps': 'off' },
  },

  {
    // `static-components` fires on `const Icon = resolveIcon(name); <Icon/>`.
    // The rule's target is a component DECLARED inside render (whose state
    // resets every time the parent renders); these five sites instead LOOK UP
    // an existing module-level component in an icon registry. The component is
    // stable for a stable name, and a changed name SHOULD remount. There is no
    // way to write a name-driven registry lookup that the rule accepts short of
    // a hand-written switch over every icon.
    name: 'openframe-frontend-core/icon-registry-lookup',
    files: [
      'src/components/chat/entity-cards/task-type-icon.tsx',
      'src/components/features/os-type-badge.tsx',
      'src/components/icon-display.tsx',
      'src/components/ui/file-manager/file-icon.tsx',
    ],
    rules: { 'react/static-components': 'off' },
  },

  {
    // `useOuterOrDefault(context, factory, deps)` FORWARDS its caller's
    // dependency array to `useMemo` — that is the hook's entire contract, and
    // it is documented at length in the file. `react-hooks/use-memo` requires
    // an array literal so it can verify the deps statically, which no
    // deps-forwarding wrapper can ever satisfy, and the rule has no
    // `additionalHooks`-style escape.
    name: 'openframe-frontend-core/deps-forwarding-hook',
    files: ['src/contexts/use-outer-or-default.ts'],
    rules: { 'react/use-memo': 'off' },
  },

  {
    // `ColumnMeta<TData, TValue>` is a declaration MERGE into
    // @tanstack/react-table. TypeScript requires every declaration of an
    // interface to carry identical type parameters — names included (TS2428) —
    // so the two cannot be renamed to `_TData` / `_TValue`, and none of the
    // members this repo adds happens to reference them. Verified by trying it:
    // the rename fails to compile. There is no source-level fix.
    name: 'openframe-frontend-core/declaration-merge-type-params',
    files: ['src/components/ui/data-table/types.ts'],
    rules: { 'no-unused-vars': 'off' },
  },

  {
    // The ONE namespace import left in src. `import * as IconsV2` is not a
    // shorthand here — the module IS the registry: `resolveFromLibrary` builds
    // candidate names from a runtime string ("ai-agent" -> `AIAgentIcon`) and
    // looks them up, so the whole export map has to be addressable by name.
    // Named imports cannot express that, and every icon ends up in the bundle
    // either way because any of them may be requested at runtime.
    name: 'openframe-frontend-core/icon-registry-is-a-namespace',
    files: ['src/components/chat/utils/icon-library.tsx'],
    rules: { 'import/no-namespace': 'off' },
  },

  {
    // zod is the other namespace import. Its named `z` export is the whole
    // library as one object, so a bundler has to keep all of it, every locale
    // included (about 400 KB of script in a consumer's first load, measured
    // 2026-10-12). `import * as z from 'zod'` is zod's own tree-shakable form:
    // the consumer keeps only what the schemas call.
    name: 'openframe-frontend-core/zod-is-a-namespace',
    files: ['src/schemas/**/*.ts'],
    rules: { 'import/no-namespace': 'off' },
  },

  {
    // `no-node-access` / `no-container` encode "test what the user sees, not
    // the markup". That is right for a component test and wrong for these four,
    // where the DOM *is* the unit under test and a semantic query cannot
    // express the assertion at all:
    //   - markdown-parity: golden HTML for the markdown renderer. The contract
    //     is the emitted tree (heading ids in document order, innerHTML vs a
    //     snapshot), which `getByRole` has no vocabulary for.
    //   - sanitize-render: the XSS sanitizer. "Did a <script> node survive"
    //     and "was the onerror attribute stripped" are questions about nodes
    //     the user must NEVER see — an accessible query would find nothing and
    //     pass while the payload sat in the DOM.
    //   - embed-viewer-frame: an explicit structural parity pin for the
    //     EmbedViewerFrame extraction. Coupling to wrapper classes and iframe
    //     attributes is the stated purpose of the file, not an accident.
    //   - streaming: asserts NODE IDENTITY across re-renders
    //     (`Object.is(container.querySelector('p'), firstParagraph)`) to prove
    //     completed blocks stay memoized. A fresh query returns the element but
    //     the memo claim is about the node itself.
    // Everything else in the suite was converted to `screen` queries instead
    // of being listed here; adding a fifth file should require the same
    // argument, which is why this is an explicit list and not a glob.
    name: 'openframe-frontend-core/dom-is-the-unit-under-test',
    files: [
      'src/components/ui/__tests__/markdown-parity.test.tsx',
      'src/components/ui/markdown/__tests__/sanitize-render.test.tsx',
      'src/components/ui/markdown/__tests__/streaming.test.tsx',
      'src/components/embeds/__tests__/embed-viewer-frame.test.tsx',
      // Same argument as its sibling above, one layer down: this file asserts
      // on the IFRAME the frame renders — `sandbox`, `src`, `loading`, `allow`
      // — and on the box's height and border classes. An `<iframe>` with no
      // title exposes no accessible role, so there is no `screen` query that
      // reaches it; the attributes ARE the contract under test (an artifact is
      // user-authored HTML, so losing the sandbox is a security regression).
      'src/components/embeds/__tests__/claude-embed.test.tsx',
      // The filters panel has no role and no name of its own — it is a plain
      // box of checkboxes with Reset/Apply — and what is under test is WHERE
      // it hangs: the `left-0` / `right-0` class on that box. No `screen`
      // query reaches a role-less element, so the test walks up from Apply.
      'src/components/features/__tests__/filters-dropdown-placement.test.tsx',
      // The floating panel's vertical fit: what is under test is the role-less panel's inline `top` / `bottom` and its
      // card's `maxHeight`, and the stubbed layout is keyed on the panel's role-less parts (card, option list). No
      // `screen` query reaches them, so the test walks up from Apply and into the panel.
      'src/components/features/__tests__/filters-dropdown-floating.test.tsx',
      // Same shape again: FieldWrapper's wrapper is a role-less <div>, and what
      // is under test is its display mode — `contents` versus a positioned box —
      // which no `screen` query can reach, so the test walks up from the control.
      'src/components/ui/__tests__/field-wrapper-error-slot.test.tsx',
      // Where a menu opened inside ModalV2 hangs: in the role-less `z-[1300]` layer,
      // not under <body>. The test walks up from the dialog to reach that layer.
      'src/components/ui/__tests__/modal-portal-host.test.tsx',
      // The store badges paint through <linearGradient>/<clipPath> elements addressed
      // by id, and the contract is that those ids are unique PER INSTANCE — two badge
      // rows on one page must not resolve each other's <defs>. A <defs> child has no
      // role, no name and no text, so `screen` cannot see it at all; the test collects
      // every `[id]` in the container and asserts the set size, which is the only
      // formulation of that claim.
      'src/components/ui/__tests__/store-badges.test.tsx',
      // A loading state is aria-hidden skeleton shapes: what is under test is that
      // the shapes are there (the skeleton surface) and that one surface never
      // pulses inside another, which `screen` cannot reach.
      'src/components/ui/__tests__/loading-scope.test.tsx',
      'src/__tests__/one-pulse.test.tsx',
      'src/__tests__/skeleton-nesting.test.tsx',
      // Every table row and skeleton row carries `data-loading-item`, the height gate's marker: an attribute on
      // aria-hidden or role-less row cards, which `screen` cannot count.
      'src/__tests__/data-table-loading-items.test.tsx',
      // The same marker on the chat's conversation rows (loaded and loading), counted per list.
      'src/components/chat/__tests__/chat-history-loading.test.tsx',
      // The same marker on the source strip's skeleton chips under an answer being written, counted per host setting.
      'src/components/chat/__tests__/embeddable-chat-source-skeleton.test.tsx',
      // Static controls drawn real and inert while loading: the `inert` ancestor and the skeleton surfaces are
      // role-less and aria-hidden, so `screen` cannot see what is under test.
      'src/components/ui/__tests__/static-controls-loading.test.tsx',
      // A header action's icon in the mobile "..." row: what is under test is the
      // re-tint wrapper around it, a role-less <span> whose class IS the contract
      // (an accent-tinted icon must not stay dark on the menu's dark row). No
      // `screen` query reaches it, so the test walks up from the icon.
      'src/components/ui/__tests__/page-actions-menu-icon.test.tsx',
      // The same kind of wrapper on a Button: the role-less <span> that holds a labelled button's icon and sets the
      // tone a `currentColor` glyph inherits (secondary on outline). Its class IS the contract, so the test walks up
      // from the icon.
      'src/components/ui/__tests__/button-icon-tone.test.tsx',
      // Where a line can break inside an inline chip: what holds its last word to its action
      // are role-less boxes whose nesting and classes ARE the contract, so the test walks them from the text.
      'src/components/chat/__tests__/inline-chip.test.tsx',
      // The file manager table's box is a role-less <div>, and what is under test is its height: the parent's
      // (`h-full`), never an inline one measured from the window, and the rows' scroll box inside it. No `screen`
      // query reaches either, so the test walks up from the header label and a row.
      'src/components/ui/__tests__/file-manager-table-height.test.tsx',
      // A guardrail level's tone and the level picker's size: the colour sits on the role-less span around a level's
      // icon (and on the icon in each segment), the size on the strip and the segments' icon box. Their classes ARE
      // the contract (Figma 1608-49525 / 4365-22670), and no `screen` query reaches them, so the tests walk from the
      // name or the segment.
      'src/components/features/__tests__/approval-level.test.tsx',
      'src/components/features/__tests__/policy-configuration-panel.test.tsx',
      'src/components/ui/__tests__/tab-selector.test.tsx',
      // A radio row's hover stays off while the pointer is on its trailing control: the contract is the row's class and
      // the role-less wrapper the rule keys on, so the test walks from the label and the button.
      'src/components/ui/__tests__/radio-group-block-trailing.test.tsx',
      'src/components/features/notifications/__tests__/approval-tile-escalation.test.tsx',
      // A page drawn only in the browser loads the complete stylesheet: the contract is the <link> RouteStyle appends
      // to <head>, outside anything it renders, which no `screen` query reaches.
      'src/__tests__/route-styles-client.test.tsx',
      // FadePreview's item mode: the contract is the height it measures onto its role-less clamp box.
      'src/components/ui/__tests__/fade-preview.test.tsx',
      // A product screen is a picture: its frame is `role="img"` and the screen inside is `inert` and `aria-hidden`, so
      // no `screen` query reaches a row. The contract is the grid's geometry (the column widths it sets on its root)
      // against the frame's layout width (the frame's inner box style).
      'src/__tests__/product-demo-tables-layout.test.tsx',
      // The Devices screen draws the grid and the phone rows and its frame's content area shows one: the contract is
      // the `content-md:` classes on the box around each form, inside the same inert picture, which jsdom does not
      // apply and no `screen` query reaches.
      'src/__tests__/product-demo-devices-layout.test.tsx',
      // What a tenants card row guarantees its tenant on a phone: the contract is the flex classes on the row's
      // role-less cell boxes (a floor, a width, whether a cell gives way) and the box around the access tag, which
      // jsdom does not lay out and no `screen` query reaches, so the test walks from the tenant's name and the tag.
      'src/components/features/cloud-tenants/tenants-table-phone-row.test.tsx',
      // The same contract for the Scripts card's run rows on a phone: the device floor and the status column's width
      // are classes on the row's role-less cell boxes, and the tag's ellipsis on the box around its label.
      'src/__tests__/product-demo-scripts-phone-row.test.tsx',
      // The same contract for the Logs card's rows on a phone: Log ID's floor and the status column's width are classes
      // on the row's role-less cell boxes, and the tag's ellipsis on the tag's own box around its label.
      'src/__tests__/product-demo-logs-phone-row.test.tsx',
      // The Logs toolbar's search field shrinks beside the filter button in a narrow frame: the contract is `min-w-0`
      // on the field's role-less box (the `<label>` the Input's className lands on; the inner input has its own), which
      // jsdom does not lay out and no `screen` query reaches, so the test walks up from the input.
      'src/components/features/logs/__tests__/logs-page-view-search-shrinks.test.tsx',
      // A wrapping text's loading lines per width: the contract is which aria-hidden bar each width shows (its classes)
      // and how many lines it draws, on boxes no `screen` query reaches.
      'src/components/loading/__tests__/unified-skeleton.test.tsx',
      // A markdown table on a phone: the contract is the two role-less boxes around it (the frame that clips, the
      // scroller that fades), which no `screen` query reaches, so the test walks up from the table.
      'src/components/ui/__tests__/markdown-table-scroll.test.tsx',
      // A selector's loading rows are the height of its loaded ones: the contract is which boxes each aria-hidden row
      // holds (an icon, one line of words or two), which no `screen` query reaches.
      'src/components/features/__tests__/push-button-selector-loading.test.tsx',
      // A story cover's square places: the contract is one box (its size classes) loading, with a picture, without one
      // and with a failed one, on a decorative, aria-hidden box no `screen` query reaches.
      'src/components/shared/security-story/__tests__/security-story-cover.test.tsx',
      // The room the list of stories takes: the contract is how many cells its grid draws, read and being read, and a
      // card being read is aria-hidden, so `screen` cannot count them.
      'src/components/shared/security-story/__tests__/security-stories-view-room.test.tsx',
      // A card's check mark: its tooltip listens on the role-less wrapper around the mark, and what is under test beside
      // it is that the mark adds no keyboard stop inside the card's link, which no `screen` query counts.
      'src/components/shared/security-story/__tests__/security-story-checkers.test.tsx',
      // The pager's row loading and loaded: the contract is each cell's classes (the widths it is shown at) on the same
      // cells, and the loading row is aria-hidden and inert.
      'src/components/__tests__/pagination-row.test.tsx',
      // A deck's cards behind: the contract is where each stands (its transform, its order), the same loading and
      // loaded, on role-less frames no `screen` query reaches.
      'src/components/shared/security-story/__tests__/security-story-deck.test.tsx',
      // A menu stops at the room its popup has: the contract is the width class on the menu's own frame, a role-less box
      // under the menu's role, which jsdom does not lay out and no `screen` query reaches.
      'src/components/ui/__tests__/actions-menu-width.test.tsx',
    ],
    rules: {
      'testing-library/no-node-access': 'off',
      'testing-library/no-container': 'off',
    },
  },

  {
    // `no-manual-cleanup` is right that RTL cleans up on its own — but it
    // assumes the ONLY thing that matters is that cleanup happens, not WHEN.
    // This suite stubs `globalThis.WebSocket` in `beforeEach` and restores it
    // in `afterEach`. RTL registers its auto-cleanup at import time, and Vitest
    // stacks `afterEach` hooks in reverse registration order, so the auto
    // cleanup runs AFTER this file's — i.e. after the real WebSocket is back.
    // A retry timer still armed at that point would dial jsdom's real socket.
    // The explicit `cleanup()` unmounts first, which is the whole point.
    //
    // `react-hooks/immutability` is off for the same file: the harness
    // publishes its `setToken` / `setChatOpen` onto the `controls` object the
    // test passes in, from inside an effect, so the test can drive the
    // component from outside. That is a prop mutation by construction — the
    // alternative is a forwardRef + useImperativeHandle ceremony around a
    // throwaway harness.
    name: 'openframe-frontend-core/ordered-teardown',
    files: ['src/nats/__tests__/reconnect-lifecycle.test.tsx'],
    rules: {
      'testing-library/no-manual-cleanup': 'off',
      'react/immutability': 'off',
    },
  },

  {
    // `no-control-regex` assumes a control character in a pattern is a typo
    // (`\x1b` where `\e` was meant). These three modules are the exceptions
    // where matching them IS the job:
    //   - encode.ts frames SSE on \0 / \x1E / \x1F and must strip those bytes
    //     out of model text before they reach the wire;
    //   - sanitize.ts strips them from markdown before it is rendered;
    //   - url-safety.ts rejects `\x00-\x1f` inside a URL, because that is how
    //     `java\x00script:` slips past a naive scheme check. It is the ONE
    //     owner of that class for both the wire decoder (`source-metadata.ts`)
    //     and the render-time guard (`compact-card-classes.ts`), which import
    //     it rather than carrying their own copies.
    // Rewriting the ranges to dodge the rule would make three security-relevant
    // regexes harder to read, so the exception is declared here where it can be
    // reviewed.
    name: 'openframe-frontend-core/control-chars-are-the-payload',
    files: ['src/chat-protocol/encode.ts', 'src/utils/url-safety.ts', 'src/components/ui/markdown/sanitize.ts'],
    rules: { 'no-control-regex': 'off' },
  },

  {
    // `no-img-element` is on for a reason (§ header) and 24 raw `<img>` tags in
    // this library were converted to the `next/image` embed shim. These two
    // are the residue where the rule's premise does not hold — the whole point
    // of `next/image` is an optimizer fetching the source, and none of these
    // sources can be fetched:
    //   - next-image.tsx IS the shim's own `<img>` fallback. Routing it through
    //     itself is infinite recursion.
    //   - chat-attachment-bar renders a `blob:` object URL for a file the user
    //     has not uploaded yet. It exists only in this tab's memory.
    // Declared as a named block so the reasoning is reviewable and a new raw
    // `<img>` anywhere else still fails the build.
    name: 'openframe-frontend-core/img-the-optimizer-cannot-fetch',
    files: ['src/embed-shims/next-image.tsx', 'src/components/chat/chat-attachment-bar.tsx'],
    rules: { 'nextjs/no-img-element': 'off' },
  },

  {
    // ONE finding: the rising-edge theater seed reads `resumeHandleRef` during
    // render (~line 582). It has to. `resumeMode` collapses in this very render,
    // so `VideoHoverPreviewSurface` re-keys its inner <Video> and the mini
    // player's `useImperativeHandle` cleanup nulls the ref in THIS commit's
    // mutation phase — before any layout effect in this component runs. Measured:
    // render sees resumeHandle=200, a layout effect sees null. The layout-effect
    // version was built and tested: the theater reopens from the stale stored
    // handoff instead of the live mini-player position. Render is the last point
    // at which that player is readable at all. The only alternative is plumbing a
    // `timeupdate` mirror through Video -> VideoHoverPreviewSurface, trading
    // exactness for ~250ms staleness — a redesign, not a lint fix.
    //
    // This block used to cover 37 findings on a DIFFERENT and false premise:
    // that MuxPlayer is constructed in the render that flips `open`, making an
    // effect "one render too late". It is not — Radix `Presence` only dispatches
    // MOUNT from its own layout effect, so the player is built one render after
    // the flip either way. The other 36 moved to a layout effect and a pure
    // seed helper on 2026-08-25, with no set-state-in-effect debt traded for it.
    name: 'openframe-frontend-core/render-phase-media-handoff',
    files: ['src/components/features/walkthrough-video.tsx'],
    rules: { 'react/refs': 'off' },
  },

  {
    // `renderItem(item, { rootRef: getCardRef(i), ... })` is a render prop called
    // during render, and the compiler flags any ref-carrying closure passed to a
    // call it cannot see into. Verified by probe that the ref callback alone
    // triggers it, so decoupling the handlers would not help. Passing a callback
    // ref through a render prop is the correct pattern; the alternative is
    // redesigning the per-card IntersectionObserver registration.
    name: 'openframe-frontend-core/ref-through-render-prop',
    files: ['src/components/features/cards-strip.tsx'],
    rules: { 'react/refs': 'off' },
  },

  {
    // A host-injection slot: only the EMBEDDER can name its type. Every alternative
    // was compiled against the real consumers, not argued: tab-navigation
    // `TabItem.component`, vs two live openframe-oss-frontend patterns that demand
    // OPPOSITE defaults for a generic `TabItem<P>`:
    //   - `ComponentType<{scheduleId: string}>` in a `TabItem[]` needs `P = never`;
    //   - `<TabComponent />` with no props needs `P = Record<string, never>`.
    // Each default rejects the other call site (TS2322 / TS2769+TS2786). Typing it
    // means changing the injection contract and breaking every embedder — a product
    // decision, not a lint fix. The reasoning is also in the declaration's docblock.
    name: 'openframe-frontend-core/host-injection-slots',
    files: ['src/components/ui/tab-navigation.tsx'],
    rules: { 'typescript/no-explicit-any': 'off' },
  },

  {
    // The rule's own message endorses "update external systems with the latest
    // state from React" — these three effects do exactly that, and the setState
    // is bookkeeping around the external call, not derivable during render:
    //   - video.tsx drives the HTMLMediaElement; the mute fallbacks are written
    //     in response to what play() actually permits, unknowable at render time.
    //   - figma-prototype-viewer postMessages the iframe to navigate.
    //   - use-nats-chat-adapter kicks off loadDialogHistory.
    // Verified by probe that the rule flags any TRANSITIVE setState from an effect
    // body regardless of `await`, so the only way to clear these is to duplicate
    // each controller inside its effect — which would break the uncontrolled
    // mouse-handler path in video.tsx and, in the adapter, restructure the chat
    // pipeline for zero lint benefit.
    name: 'openframe-frontend-core/imperative-external-systems',
    files: [
      'src/components/features/video-file-player.tsx',
      'src/components/features/figma-prototype-viewer.tsx',
      'src/components/chat/hooks/use-nats-chat-adapter.ts',
    ],
    rules: { 'react/set-state-in-effect': 'off' },
  },

  {
    // Components that rendered a <style> element before the rule existed. None
    // is on the chat streaming or drawer-resize paths the rule was measured on,
    // and their re-render frequency in WebKit has not been measured. Move the
    // CSS to the Tailwind preset or a stylesheet when touching one, and drop it
    // from this list.
    name: 'openframe-frontend-core/pre-existing-style-elements',
    files: [
      'src/components/chart.tsx',
      'src/components/date-time-picker.tsx',
      'src/components/icons-block.tsx',
      'src/components/loading/openmsp-heartbeat.tsx',
      'src/components/ui/date-picker.tsx',
      'src/components/ui/markdown/mermaid-diagram.tsx',
      'src/components/ui/toaster.tsx',
    ],
    rules: { 'flamingo/no-inline-style-element': 'off' },
  },

  {
    // `useDataTableLoadMoreStore` reads a store object from React context; it
    // is not a zustand subscription, so there is no selector to pass. Its
    // updates arrive through `useSyncExternalStore` on the line that follows.
    name: 'openframe-frontend-core/context-store-getter',
    files: [
      'src/components/ui/data-table/data-table-body.tsx',
      'src/components/ui/data-table/data-table-infinite-footer.tsx',
    ],
    rules: { 'flamingo/no-whole-store-subscription': 'off' },
  },

  {
    // A link is the boxed `Link` (`src/embed-shims/next-link`), the way a
    // picture is the boxed `Image` (`@next/next/no-img-element`) and a form is `Form`: see
    // ./oxlint-config/rules/boxed-primitives.js. Tests and stories are not shipped.
    name: 'openframe-frontend-core/boxed-primitives',
    files: ['src/**/*.{jsx,tsx}'],
    ignores: ['**/*.{test,spec}.{jsx,tsx}', '**/__tests__/**', '**/*.stories.{jsx,tsx}'],
    rules: { 'flamingo/no-raw-anchor': 'error', 'flamingo/no-raw-form': 'error' },
  },

  {
    // The two link primitives own their `<a>`: the boxed `Link`'s fallback, and
    // the chat's link, whose click is decided by the host's navigation rule.
    name: 'openframe-frontend-core/link-primitives',
    files: ['src/embed-shims/next-link.tsx', 'src/components/chat/nav-link-anchor-via-runtime.tsx'],
    rules: { 'flamingo/no-raw-anchor': 'off' },
  },

  {
    name: 'openframe-frontend-core/form-primitive',
    files: ['src/components/ui/form.tsx'],
    rules: { 'flamingo/no-raw-form': 'off' },
  },

  {
    // Popups portal into the active portal container, so a modal or panel that
    // owns its overlays keeps them above itself: ./oxlint-config/rules/popup-portal.js.
    name: 'openframe-frontend-core/popup-portal-container',
    files: ['src/**/*.{jsx,tsx}'],
    ignores: ['**/*.{test,spec}.{jsx,tsx}', '**/__tests__/**', '**/*.stories.{jsx,tsx}'],
    rules: { 'flamingo/popup-portal-container': 'error' },
  },

  {
    // `aria-selected` is ContextMenuRow's to draw, from its `selected`: the rule reads the role at the call.
    name: 'openframe-frontend-core/option-row-draws-its-state',
    files: ['src/components/chat/context-items-list.tsx'],
    rules: { 'jsx-a11y/role-has-required-aria-props': 'off' },
  },

  {
    // Oxlint's React Compiler is newer than the one ESLint ran (eslint-plugin-react-hooks 7.1): it reads components the
    // old one gave up on and counts `new Date()` as impure. These were in the code when the linter changed
    // (2026-12-31), and each is a change to how a live component renders, so they are not a linter's to rewrite.
    // The four lists only shrink: take a file off when its component is next worked on.
    name: 'openframe-frontend-core/newer-react-compiler-refs',
    files: [
      'src/components/chat/chat-input.tsx',
      'src/components/chat/chat-message-list.tsx',
      'src/components/chat/embeddable-chat-loader.ts',
      'src/components/chat/engine/use-stream-turns.ts',
      'src/components/ui/markdown-editor.tsx',
    ],
    rules: { 'react/refs': 'off' },
  },
  {
    name: 'openframe-frontend-core/newer-react-compiler-memoization',
    files: ['src/components/chat/chat-input.tsx'],
    rules: { 'react/preserve-manual-memoization': 'off' },
  },
  {
    name: 'openframe-frontend-core/newer-react-compiler-effects',
    files: [
      'src/components/chat/ask-display.tsx',
      'src/components/chat/chat-input.tsx',
      'src/components/ui/modal.tsx',
      'src/components/ui/modal-v2.tsx',
    ],
    rules: { 'react/set-state-in-effect': 'off' },
  },
  {
    name: 'openframe-frontend-core/newer-react-compiler-purity',
    files: [
      'src/components/features/policies/policy-summary-cards.tsx',
      'src/components/meeting-scheduler/index.tsx',
      'src/components/meeting-scheduler/slot-picker.tsx',
      'src/components/navigation/site-footer.tsx',
      'src/components/ui/date-picker.tsx',
      'src/components/ui/json-detail-list.tsx',
    ],
    rules: { 'react/purity': 'off', 'react/immutability': 'off' },
  },
];

export default defineConfig(
  defineLint({
    blocks,
    // SVGR output — regenerated by `npm run generate:icons`, never hand-edited.
    ignores: [...ignores, 'src/components/icons-v2-generated/**'],
    settings: testSettings,
    typeAware: true,
    maxWarnings: 0,
  }),
);
