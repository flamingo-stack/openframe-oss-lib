'use client';

/**
 * THE single navigation-EXECUTION primitive for the whole lib.
 *
 * A record's ADDRESS is the server's; where a link goes and in which tab is ONE decision,
 * `navLinkTarget` (nav-anchor-props). This is the third leg: ONE place
 * that EXECUTES a navigation — new tab or same tab, in the app through the host's
 * `runtime.navigation.navigate`, or by the browser when the host does not take it.
 * Every surface routes through it:
 *   - chat cards / chips / markdown links → `executeNavigation` (click form).
 *   - buttons / page rows / form redirects → `executeNavigationImperative` directly.
 *
 * Decision tree:
 *   1. empty href → no-op (click form preventDefaults + reports handled)
 *   2. (click form) modifier / non-primary button → NOT handled — let the
 *      browser do its native thing (`<a>` opens a new tab, etc.)
 *   3. `navLinkTarget(...).isNewTab` true → (click form) a click on an anchor that already opens this very address in a
 *      new tab is the BROWSER's (`anchorOpensIt`): a browser that blocks tabs opened from code (`window.open`) still
 *      follows a link. Else `executeNewTabNavigation` (the host's `openExternal`, else `window.open` with the one
 *      referrer rule, `newTabFeatures`)
 *   4. else (same-tab) → `runtime.navigation.navigate({href,path,targetPlatform})`,
 *      the host's in-app navigation (every host wires it); a target the host does
 *      not take (another origin) is a browser navigation, `window.location.assign`.
 *
 * `runtime` is nullable: a surface with no `ChatRuntimeContext` mounted has no
 * host navigation, so its links are browser navigations.
 */

import type { ChatRuntime } from '../../../contexts/chat-runtime-context';
import { navigateSamePageHash, STICKY_HEADER_OFFSET_PX } from '../../../utils/same-page-hash-nav';
import { resolveExternalNavigation, stripSameOriginToPath } from './chat-nav-resolution';
import {
  isSameOriginAbsoluteHref,
  linkAddress,
  type NavOpenIn,
  navLinkTarget,
  newTabAddress,
} from './nav-anchor-props';
import { newTabFeatures } from './new-tab-rel';

/** Absolute `http(s)` URL pointing at an origin that is not ours. */
function isForeignOriginHref(href: string): boolean {
  return /^https?:\/\//i.test(href) && !isSameOriginAbsoluteHref(href);
}

/** Minimal mouse-event surface — structural so chip buttons / tiles can call it
 *  without casting `React.MouseEvent`. */
export interface NavClickEvent {
  preventDefault(): void;
  /** What was clicked: an anchor (or something inside one) that opens the address itself is left to the browser. */
  target?: EventTarget | null;
  button?: number;
  metaKey?: boolean;
  ctrlKey?: boolean;
  shiftKey?: boolean;
  altKey?: boolean;
}

export interface ExecuteNavigationClickArgs {
  event: NavClickEvent;
  runtime: ChatRuntime | null | undefined;
  href: string;
  path?: string | null;
  targetPlatform?: string | null;
  /** The host's `composeContentUrl` returned `href` as its own relative route (see `navLinkTarget`). */
  hostRoute?: boolean;
  /** The caller's explicit tab (see `navLinkTarget`). */
  openIn?: NavOpenIn;
}

export interface ExecuteNavigationImperativeArgs {
  runtime: ChatRuntime | null | undefined;
  href: string;
  /** Doc-tree path, for a host that swaps a mounted doc viewer in place (`runtime.navigation.navigate`). */
  path?: string | null;
  targetPlatform?: string | null;
  /** The host's `composeContentUrl` returned `href` as its own relative route (see `navLinkTarget`). */
  hostRoute?: boolean;
  /** The caller's explicit tab (see `navLinkTarget`). */
  openIn?: NavOpenIn;
  /** The click itself asked for a new tab (a modifier or middle click): what the link opens anyway, in a tab of its own.
   *  Not `openIn`, which is the link's own rule and keeps the address as written. */
  clickedForNewTab?: boolean;
}

/**
 * Open `href` in a new tab: the host's `openExternal` (through `resolveExternalNavigation`, which absolutizes it in
 * embed mode), else the browser. THE one way the lib opens a tab, for the decision below and for a click that asks
 * for a new tab itself (a modifier click on a row that is not an anchor).
 */
export function executeNewTabNavigation({
  runtime,
  href,
  targetPlatform,
}: {
  runtime: ChatRuntime | null | undefined;
  href: string;
  targetPlatform?: string | null;
}): void {
  if (runtime) resolveExternalNavigation({ href, targetPlatform, runtime }).open();
  else window.open(href, '_blank', newTabFeatures(href, targetPlatform));
}

/**
 * Whether the click is on an anchor that opens exactly this address in a new tab by itself. Never when the host opens
 * its own tabs (`openExternal`), nor when the address resolves to another one than the anchor holds (a hub-relative href
 * in embed mode, made absolute only here).
 */
function anchorOpensIt(
  event: NavClickEvent,
  runtime: ChatRuntime | null | undefined,
  href: string,
  targetPlatform: string | null | undefined,
): boolean {
  if (runtime?.navigation.openExternal || !(event.target instanceof Element)) return false;
  const anchor = event.target.closest('a');
  if (anchor?.target !== '_blank') return false;
  const address = runtime ? resolveExternalNavigation({ href, targetPlatform, runtime }).href : href;
  return anchor.href === new URL(address, document.baseURI).href;
}

/** Core: make the new-tab decision (when a runtime is present) and execute. */
function runNavigation(
  runtime: ChatRuntime | null | undefined,
  address: string,
  path: string | null | undefined,
  targetPlatform: string | null | undefined,
  hostRoute?: boolean,
  openIn?: NavOpenIn,
  clickedForNewTab = false,
): void {
  // THE navigation decision (no runtime → same tab).
  const decided = navLinkTarget(runtime, address, targetPlatform, { hostRoute, openIn });
  if (decided.isNewTab || clickedForNewTab) {
    executeNewTabNavigation({ runtime, href: newTabAddress(decided, address), targetPlatform });
    return;
  }
  const href = linkAddress(decided, address);
  // A FOREIGN href the caller keeps in this tab (`openIn`, or its named platform) must reach the
  // router whole: stripping its origin pushes `/webinars/x` onto OUR origin and
  // 404s. Same-origin absolutes still get stripped, so an in-app soft nav stays
  // one. (`stripSameOriginToPath` itself strips unconditionally on purpose — the
  // hub is one app across several origins and depends on that.)
  const target = isForeignOriginHref(href) ? href : stripSameOriginToPath(href);
  // Same-page hash target (e.g. a chat card deep-linking to `/faqs#faq-item-49`):
  // route through the UNIFIED same-page-hash primitive FIRST. A host router /
  // `router.push` performs `pushState`, which the HTML spec says does NOT fire a
  // `hashchange` event — so URL-hash-bound listeners (FAQ auto-expand,
  // `useScrollToHash`) never react on a SOFT same-page nav and the cited row
  // neither opens nor scrolls. `navigateSamePageHash` does the pushState AND
  // dispatches the synthetic `hashchange` (+ anchoring-proof scroll). It returns
  // false for cross-page targets (different pathname/search) — those fall through
  // to the host's navigation below, which mounts the new route where the hash is
  // read fresh on first render.
  if (target.includes('#') && navigateSamePageHash(target, { headerOffset: STICKY_HEADER_OFFSET_PX })) {
    return;
  }
  // A page of the host's own in the address's place: `path` named the other one's document.
  const docPath = href === address ? path : null;
  if (!runtime?.navigation.navigate?.({ href, path: docPath, targetPlatform })) window.location.assign(target);
}

/**
 * Click-handler form. Returns `true` when the click is taken care of: it navigated (and called `preventDefault`), or the
 * anchor opens its own new tab (`anchorOpensIt`); `false` for modifier / non-primary clicks the browser should handle
 * natively. Spread the result into your anchor's `onClick`.
 */
export function executeNavigation({
  event,
  runtime,
  href,
  path,
  targetPlatform,
  hostRoute,
  openIn,
}: ExecuteNavigationClickArgs): boolean {
  if (!href) {
    event.preventDefault();
    return true;
  }
  // Modifier / non-primary clicks → NOT handled; let the browser do its native thing.
  // Deliberately NOT the shared `isModifierClick` (chat-nav-resolution): that predicate
  // treats an UNDEFINED `button` as a modifier (`button !== 0`), but a structural
  // NavClickEvent from a chip tile may omit `button` and MUST be a primary click (navigate).
  if (event.button !== undefined && event.button !== 0) return false;
  if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return false;
  const decided = navLinkTarget(runtime, href, targetPlatform, { hostRoute, openIn });
  if (decided.isNewTab && anchorOpensIt(event, runtime, newTabAddress(decided, href), targetPlatform)) {
    return true;
  }
  event.preventDefault();
  runNavigation(runtime, href, path, targetPlatform, hostRoute, openIn);
  return true;
}

/**
 * Imperative form — for buttons, list-row onClicks, and post-action redirects
 * that aren't anchor clicks. Same decision tree, no event/modifier handling.
 */
export function executeNavigationImperative({
  runtime,
  href,
  path,
  targetPlatform,
  hostRoute,
  openIn,
  clickedForNewTab,
}: ExecuteNavigationImperativeArgs): void {
  runNavigation(runtime, href, path, targetPlatform, hostRoute, openIn, clickedForNewTab);
}
