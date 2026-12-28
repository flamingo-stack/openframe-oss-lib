'use client';

/**
 * A record's link, below every card and chip that opens a record: the click router (`RecordNavWrap`) and the anchor over
 * it (`RecordAnchor`). It knows no card type, so the chip and the card dispatch can both draw it.
 */
import { type AnchorHTMLAttributes, forwardRef, type MouseEvent, type ReactNode } from 'react';
import { useRequiredChatRuntime } from '../../../contexts/chat-runtime-context';
import Link from '../../../embed-shims/next-link';
import { useChatPanel } from '../chat-panel-context';
import type { RecordLinkTarget } from '../utils/card-destination';
import { executeNavigation } from '../utils/execute-navigation';
import { newTabAnchorAttrs } from '../utils/nav-anchor-props';

// =============================================================================
// RecordNavWrap — click-capture interceptor that routes inner-anchor
// clicks through the chat runtime's nav handler.
//
// Single source of truth for click handling on EVERY inline card and on the
// chip of a record link (`RecordChip`). The card body provides its own `<a href={absolute}>` (per the
// pure-presentation contract) — this wrapper intercepts the primary
// click via `onClickCapture` BEFORE the browser's default navigation
// fires, and routes through `executeNavigation` to apply runtime nav
// rules (embed-mode `window.open` / cross-platform new-tab / host
// `runtime.navigation.navigate`). Modifier / non-primary clicks pass
// through (`executeNavigation` returns early so the browser opens
// the inner anchor's href naturally).
//
// Same click model as source chips — chips use `<a onClick={executeNavigation}>`
// directly; cards use `<span onClickCapture={→executeNavigation}>` outside
// the card's own anchor. Both ultimately call `executeNavigation` with
// the same `{href, targetPlatform}` resolved by `useRecordDestination` via
// `resolveSourceRowCTA`. The unification:
//   - Same URL composition (`resolveSourceRowCTA`)
//   - Same navigation decision (`navLinkTarget`)
//   - Same click router (`executeNavigation`)
//   - Same conditional close (`ChatPanelContext.closeChat` on same-tab only)
// =============================================================================

/**
 * RecordNavWrap — click-capture interceptor for inline cards and record chips.
 *
 * `<span onClickCapture>` wrapping the card body. The card renders its
 * own `<a href target rel>` with the canonical pre-resolved href +
 * new-tab decision applied (via `opts.isNewTab` from ChatCardLoader).
 *
 * Job:
 *   - PRIMARY clicks → preventDefault + route through `executeNavigation`
 *   - Modifier-clicks → pass through to the browser's native handling
 *   - Same-tab nav → close the chat panel (so the panel doesn't linger
 *     over the now-current-page content). New-tab nav leaves it open.
 *
 * Single close path for inline cards. The chip block in
 * `embeddable-chat.tsx` mirrors this logic for source chips. Both
 * gate on `!isNewTab` computed from the same `decideNewTab` rule, so
 * the close decision is consistent across surfaces.
 */
export function RecordNavWrap({
  href,
  path,
  targetPlatform,
  isNewTab,
  hostRoute,
  children,
}: {
  href: string | null;
  /** In-app doc-tree path for `markdown` / `data_room_doc` refs. The
   *  runtime's `navigate({path})` opportunistically swaps the active
   *  documentation section without a full page nav; null for everything
   *  else. Threaded straight through to `executeNavigation` so chips
   *  and inline cards apply the same routing rule. */
  path: string | null;
  targetPlatform: string | null;
  /** New-tab decision pre-computed by the parent `ChatCardLoader` —
   *  same value the card's `<a target>` already renders with.
   *  Consumed here ONLY to decide whether to close the panel. */
  isNewTab: boolean;
  /** `href` is the host's own relative route (see `navLinkTarget`), handed to the executor so the click decides as
   *  the render did. */
  hostRoute: boolean;
  children: ReactNode;
}) {
  const runtime = useRequiredChatRuntime();
  const panel = useChatPanel();
  const onClickCapture = (e: MouseEvent<HTMLElement>) => {
    if (!href) return;
    const targetEl = e.target as HTMLElement;
    // Only claim clicks that physically happened INSIDE this card.
    //
    // The card's "⋯" menu renders through a React PORTAL: its DOM lives in the
    // panel's portal host, but React still bubbles its events through this
    // subtree — so this capture handler sees them first and, being a capture
    // phase, runs BEFORE the menu row's own `stopPropagation`. That swallowed
    // the menu's trailing "↗ Open in new tab" button: `executeNavigation`
    // called `preventDefault()` and routed the card's href in the SAME tab,
    // so the anchor's `target="_blank"` never applied.
    const host = e.currentTarget as HTMLElement | null;
    if (!host?.contains(targetEl)) return;
    // Buttons rendered INSIDE the card's outer `<a>` (e.g. RoadmapCard
    // vote buttons, ImageGallery thumbnails) bubble up with
    // `closest('a')` truthy — without this guard, clicking them would
    // route through the chat nav handler and navigate away from the
    // page. The button's own onClick keeps working because we exit
    // before stopPropagation.
    if (targetEl?.closest?.('button')) return;
    if (!targetEl?.closest?.('a')) return;

    const handled = executeNavigation({ event: e, runtime, href, path, targetPlatform, hostRoute });
    if (!handled) return;
    // Modifier-clicks fall through (handled=false) without stopPropagation
    // so ancestor telemetry handlers still see the bubble.
    e.stopPropagation();
    if (!isNewTab && panel?.closeChat) panel.closeChat();
  };
  return (
    <span className="contents" onClickCapture={onClickCapture}>
      {children}
    </span>
  );
}

/**
 * A record's link: the anchor every surface that opens a record draws (a citation, a row of the sources strip, a chip in
 * a sentence, a search result), over the destination `resolveRecordDestination` answered. The card's own click router
 * (`RecordNavWrap`) routes the primary click with the destination's `hostRoute`, so a route of the host's own stays on
 * the host in every mode, embed included; the anchor's `target`/`rel` carry the same new-tab decision. The ref and any
 * other anchor attributes reach the `<a>`, so a menu row can be the anchor itself (`DropdownMenuItem asChild`).
 */
export const RecordAnchor = forwardRef<
  HTMLAnchorElement,
  Omit<AnchorHTMLAttributes<HTMLAnchorElement>, 'href' | 'target' | 'rel'> & {
    destination: RecordLinkTarget;
    ariaLabel?: string;
    ariaHidden?: boolean;
    children: ReactNode;
  }
>(function RecordAnchorLink({ destination, ariaLabel, ariaHidden, children, ...anchorProps }, ref) {
  const { url, targetPlatform, path, hostRoute, isNewTab } = destination;
  return (
    <RecordNavWrap href={url} path={path} targetPlatform={targetPlatform} isNewTab={isNewTab} hostRoute={hostRoute}>
      <Link
        ref={ref}
        {...anchorProps}
        href={url}
        aria-label={ariaLabel ?? anchorProps['aria-label']}
        aria-hidden={ariaHidden || anchorProps['aria-hidden'] || undefined}
        {...newTabAnchorAttrs(isNewTab, url, targetPlatform)}
      >
        {children}
      </Link>
    </RecordNavWrap>
  );
});
