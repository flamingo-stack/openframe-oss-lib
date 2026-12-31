'use client';

import { type MouseEvent, useEffect, useRef, useState, useSyncExternalStore } from 'react';
import Link from '../../embed-shims/next-link';
import { useRouter } from '../../embed-shims/next-navigation';
import { HOVER_MEDIA_QUERY } from '../../hooks/ui/use-clipped-label-tooltip';
import { useIsomorphicLayoutEffect } from '../../hooks/ui/use-isomorphic-layout-effect';
import { useMediaQuery } from '../../hooks/ui/use-media-query';
import { cn } from '../../utils/cn';
import { UnifiedSkeleton } from '../loading/unified-skeleton';
import { ActionsMenuDropdown } from '../ui/actions-menu';
import {
  Breadcrumb,
  BreadcrumbItem,
  BreadcrumbLink,
  BreadcrumbList,
  BreadcrumbPage,
  BreadcrumbSeparator,
} from '../ui/breadcrumb';
import { Button } from '../ui/button';
import { FloatingTooltip } from '../ui/floating-tooltip';
import { useLoadingScope } from '../ui/loading-scope';
import { crumbClick, type LeavePage } from './crumb-click';
import { type BreadcrumbFit, CRUMB_FOLDED, type CrumbFit, fitBreadcrumbs, type TextMeasurer } from './fit-breadcrumbs';

/** A level above the current page: a link back to it. */
export interface PageBreadcrumbParent {
  label: string;
  href: string;
  /** Its name is still being read: a bar in its place. */
  loading?: boolean;
  /**
   * Another page that shows this level too, told by its URL (a list that is also a tab of a record's page): opened over
   * one of them, the page's level opens it as the user left it. Its `href` is where it opens from elsewhere.
   */
  shownAt?: (page: URL) => boolean;
  /**
   * A plain click on it (the main button, no modifier key), in place of the common one (`crumbClick`: the level as the
   * user left it). The host decides where it goes: call `event.preventDefault()` to keep the link from navigating. A
   * click with a modifier key (a new tab) is the browser's and does not call it.
   */
  onClick?: (event: MouseEvent<HTMLAnchorElement>) => void;
}

/**
 * A page shows where it sits from the second level down: a page right under the home page has only Home above it, which
 * the site's logo and menu already say. The host still states every level, for its structured data.
 */
export const isBelowTopLevel = (parents: readonly PageBreadcrumbParent[]): boolean =>
  parents.some(parent => parent.href !== '/');

/**
 * How the trail reads: `shell` in an app's header row, where it IS the page's name (the shell's body text, the page in
 * the primary colour); `page` above a page's own title, which says the name itself (caption text, one quiet colour).
 */
export type PageBreadcrumbsSize = 'shell' | 'page';

export interface PageBreadcrumbsProps {
  /** The levels above the current page, outermost first. */
  parents: readonly PageBreadcrumbParent[];
  /**
   * The current page's name. Omitted, the trail is the levels alone (CU-17tkuw6e71m: a row above the page's own
   * title, which would only repeat it): the last level takes the current page's place on the ladder and stays a link.
   */
  current?: string;
  /** The current page's name is still being read: a bar in its place. Ignored without `current`. */
  currentLoading?: boolean;
  /** See `PageBreadcrumbsSize`. Default `shell`. */
  size?: PageBreadcrumbsSize;
  /** Runs before a level is opened; `false` (or a promise of it) stays on the page. */
  onLeave?: LeavePage;
  /** The query param that names this page's record, when it opens on its list's own path. Default `id`. */
  recordParam?: string;
  className?: string;
  /** Measures a label in the trail's font. Default: a canvas in the trail's computed font. */
  measureText?: TextMeasurer;
}

export const PAGE_BREADCRUMB_SEPARATOR = '/';
/** Each size's type step, the current page's look, and a loading bar as tall as the text it stands for. */
const TRAIL_CLASS: Record<PageBreadcrumbsSize, { list: string; current: string; bar: string }> = {
  shell: { list: 'text-shell-body', current: 'font-medium', bar: 'h-5' },
  page: { list: 'text-h6', current: 'font-medium text-ods-text-panel-secondary', bar: 'h-[1lh]' },
};
/** A parent's loading bar (`BreadcrumbLink` `loading`: `w-16`). */
const LOADING_PARENT_PX = 64;
/** The current page's loading bar (`w-24`). */
const LOADING_CURRENT_PX = 96;
/** The trail's gap when the list's own cannot be read (`--spacing-system-xsf`). */
const FALLBACK_GAP_PX = 8;
/** Px kept free so a rounded width never pushes the last crumb out. */
const SAFETY_PX = 1;

/** Widths of text in `element`'s font, drawn on a canvas made on first use. */
function canvasMeasurer(element: Element): TextMeasurer {
  const style = getComputedStyle(element);
  const font = `${style.fontStyle} ${style.fontWeight} ${style.fontSize} ${style.fontFamily}`;
  const cache = new Map<string, number>();
  let context: CanvasRenderingContext2D | null | undefined;
  return text => {
    const known = cache.get(text);
    if (known !== undefined) return known;
    if (context === undefined) {
      context = document.createElement('canvas').getContext('2d');
      if (context) {
        context.font = font;
        const spaced = context as CanvasRenderingContext2D & { letterSpacing?: string };
        if ('letterSpacing' in spaced && style.letterSpacing !== 'normal') spaced.letterSpacing = style.letterSpacing;
      }
    }
    const width = context ? context.measureText(text).width : 0;
    cache.set(text, width);
    return width;
  };
}

/** The trail's row as measured: the px the trail may take, and the px between two of its items. */
interface TrailRow {
  available: number;
  gap: number;
}

/** How the trail is drawn: its ladder step, the page's fit, and one fit per parent (none for a loading one). */
interface TrailFit {
  step: BreadcrumbFit['step'];
  current: CrumbFit;
  parents: (CrumbFit | undefined)[];
}

function sameCrumb(a: CrumbFit | undefined, b: CrumbFit | undefined): boolean {
  if (!a || !b) return a === b;
  if (a.kind === 'clip') return b.kind === 'clip' && a.width === b.width;
  if (a.kind === 'text') return b.kind === 'text' && a.text === b.text;
  if (a.kind === 'folded') return b.kind === 'folded';
  if (a.kind === 'hidden') return b.kind === 'hidden';
  return b.kind === 'full';
}

function sameFit(a: TrailFit | null, b: TrailFit | null): boolean {
  if (!a || !b) return a === b;
  return (
    a.step === b.step &&
    sameCrumb(a.current, b.current) &&
    a.parents.length === b.parents.length &&
    a.parents.every((parent, i) => sameCrumb(parent, b.parents[i]))
  );
}

/**
 * The trail's row, outside React state, so that a resize which leaves every crumb as it was renders nothing: a
 * divider drag or a window resize changes the row on every px, the drawn trail only now and then (WEBVIEW-002).
 * `fit` hands back the fit it gave last while a new one draws the same, as `useSyncExternalStore` needs to bail out.
 */
function createRowStore() {
  let row: TrailRow | null = null;
  let last: TrailFit | null = null;
  const listeners = new Set<() => void>();
  return {
    measured(next: TrailRow) {
      if (row && row.available === next.available && row.gap === next.gap) return;
      row = next;
      for (const listener of listeners) listener();
    },
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    fit(fitRow: (row: TrailRow | null) => TrailFit | null): TrailFit | null {
      const next = fitRow(row);
      if (!sameFit(last, next)) last = next;
      return last;
    },
  };
}

/** A level folded into the "…" crumb. */
const FOLDED_FIT: CrumbFit = { kind: 'folded' };

/** Nothing is measured on the server, nor while the page hydrates: every crumb whole. */
const unmeasured = (): TrailFit | null => null;

/** The text a crumb draws for its fit, and whether that is less than its label. */
function drawn(label: string, fit: CrumbFit | undefined) {
  if (!fit || fit.kind === 'full' || fit.kind === 'folded' || fit.kind === 'hidden') {
    return { text: label, cut: false, maxWidth: undefined };
  }
  if (fit.kind === 'text') return { text: fit.text, cut: true, maxWidth: undefined };
  return { text: label, cut: true, maxWidth: fit.width };
}

const isPlainClick = (event: MouseEvent) =>
  event.button === 0 && !event.metaKey && !event.ctrlKey && !event.shiftKey && !event.altKey;

/** A level's link click: the host's for a plain click, the browser's for a modifier one (a new tab). Drawn or folded alike. */
function hostClick(onClick: NonNullable<PageBreadcrumbParent['onClick']>) {
  return (event: MouseEvent<HTMLAnchorElement>) => {
    if (!event.defaultPrevented && isPlainClick(event)) onClick(event);
  };
}

/**
 * The page header's breadcrumbs (CU-17tkuw6dnq7, Figma open-design-system `nav/dashboard-header`): the levels above
 * the page as grey links, `/` between them, the page itself in the primary colour. When the trail does not fit its
 * row the crumbs shrink by the ladder in `fitBreadcrumbs` (the parents first, then the page, down to "Kn.."); the
 * first crumb never moves. A parent drawn shorter than its name shows the name in a tooltip (a pointer that can
 * hover) and keeps it as its accessible name. A row too narrow even for the last step folds the parents after the
 * first into one "…" crumb, the middle ones first (CU-17tkuw6e71m), then the page's own (CU-17tkuw6egnh): a button
 * that opens a menu of links to them, by pointer, touch or keyboard. In a row narrower still the page's own name
 * goes and the trail ends in the "…" or the first crumb; it never ends in a separator.
 *
 * Without `current` the trail ends at the last level, still a link, and that level shrinks as the page's name would.
 *
 * Until the row is measured (the server's HTML, the first render) every crumb is whole and the page's name
 * truncates, so hydration matches.
 */
export function PageBreadcrumbs({
  parents: levels,
  current,
  currentLoading,
  size = 'shell',
  onLeave,
  recordParam,
  className,
  measureText,
}: PageBreadcrumbsProps) {
  const router = useRouter();
  const clickOf = (level: PageBreadcrumbParent) =>
    hostClick(
      crumbClick(level.href, {
        push: href => router.push(href),
        onLeave,
        onClick: level.onClick,
        recordParam,
        shownAt: level.shownAt,
      }),
    );
  const trailClass = TRAIL_CLASS[size];
  const navRef = useRef<HTMLElement>(null);
  const listRef = useRef<HTMLOListElement>(null);
  const [rowStore] = useState(createRowStore);
  // In an object: a function in state would be taken for an updater.
  const [canvas, setCanvas] = useState<{ measure: TextMeasurer } | null>(null);
  const canHover = useMediaQuery(HOVER_MEDIA_QUERY) === true;
  // In a loading scope a name still being read is '' and is a bar; a given one is the page's own word, drawn as is.
  const scoped = useLoadingScope();
  const parents = scoped ? levels.map(level => (level.label === '' ? { ...level, loading: true } : level)) : levels;
  const trailOnly = current === undefined;
  const pageLoading = !trailOnly && (!!currentLoading || (scoped && current === ''));

  useIsomorphicLayoutEffect(() => {
    const nav = navRef.current;
    if (!nav || typeof ResizeObserver === 'undefined') return undefined;
    let fontRead = false;
    const observer = new ResizeObserver(() => {
      const list = listRef.current;
      const gap = list ? Number.parseFloat(getComputedStyle(list).columnGap) : Number.NaN;
      rowStore.measured({ available: nav.clientWidth, gap: Number.isFinite(gap) ? gap : FALLBACK_GAP_PX });
      // The list carries the trail's font. Once: a state update on every report would render on every px too.
      if (fontRead) return;
      fontRead = true;
      setCanvas(known => known ?? { measure: canvasMeasurer(list ?? nav) });
    });
    observer.observe(nav);
    return () => observer.disconnect();
  }, [rowStore]);

  // Widths measured in the fallback font are wrong once the real one arrives: measure again.
  useEffect(() => {
    const list = listRef.current;
    const fonts = typeof document === 'undefined' ? undefined : document.fonts;
    if (!list || !fonts) return undefined;
    let alive = true;
    const remeasure = () => {
      if (alive) setCanvas({ measure: canvasMeasurer(list) });
    };
    fonts.ready.then(remeasure, () => undefined);
    fonts.addEventListener?.('loadingdone', remeasure);
    return () => {
      alive = false;
      fonts.removeEventListener?.('loadingdone', remeasure);
    };
  }, []);

  const measure = measureText ?? canvas?.measure;
  const fitRow = (row: TrailRow | null): TrailFit | null => {
    if (!measure || !row || row.available <= 0) return null;
    // A loading parent is a bar of its own width, outside the ladder.
    const ready = parents.filter(parent => !parent.loading);
    // Without a current page its place on the ladder is the last level's, when that one is drawn.
    const last = parents[parents.length - 1];
    const anchor = trailOnly && last && !last.loading ? last : undefined;
    const laddered = anchor ? ready.slice(0, -1) : ready;
    const reserved =
      (parents.length - ready.length) * (LOADING_PARENT_PX + measure(PAGE_BREADCRUMB_SEPARATOR) + 2 * row.gap) +
      (pageLoading ? LOADING_CURRENT_PX : 0);
    const result = fitBreadcrumbs({
      parents: laddered.map(parent => parent.label),
      current: anchor ? anchor.label : pageLoading ? '' : (current ?? ''),
      available: row.available - SAFETY_PX,
      gap: row.gap,
      separator: PAGE_BREADCRUMB_SEPARATOR,
      reserved,
      measure,
    });
    let next = 0;
    // One fit per parent, in order; a loading one has none.
    const perParent = parents.map(parent =>
      parent.loading
        ? undefined
        : parent === anchor
          ? // The last level is a link: rather than leave it out, it joins the "…" menu.
            result.current.kind === 'hidden'
            ? FOLDED_FIT
            : result.current
          : result.parents[next++],
    );
    return { step: result.step, current: anchor ? { kind: 'full' } : result.current, parents: perParent };
  };
  // Renders again only when the drawn trail changes, not on every px the row moves.
  const fit = useSyncExternalStore(rowStore.subscribe, () => rowStore.fit(fitRow), unmeasured);

  const currentDrawn = drawn(current ?? '', fit?.current);
  // Not drawn: too narrow even for its first letter, with nothing left to fold. A loading page keeps its bar.
  const currentHidden = !trailOnly && !pageLoading && fit?.current.kind === 'hidden';
  const runs = foldedRuns(fit?.parents ?? []);

  return (
    <Breadcrumb ref={navRef} className={cn('w-full min-w-0 overflow-hidden', className)} data-step={fit?.step}>
      <BreadcrumbList
        ref={listRef}
        className={cn(
          'flex-nowrap gap-[var(--spacing-system-xsf)] whitespace-nowrap break-normal text-ods-text-panel-secondary content-md:gap-[var(--spacing-system-xsf)]',
          trailClass.list,
        )}
      >
        {parents.map((parent, i) => {
          const parentFit = fit?.parents[i];
          const run = runs.get(i);
          if (run !== undefined) {
            // One "…" for a run of folded parents, where the run starts.
            if (run === 0) return null;
            const end = i + run;
            return (
              <FoldedCrumb
                key={`folded:${i}`}
                parents={parents.slice(i, end).filter(level => !level.loading)}
                clickOf={clickOf}
                last={end === parents.length && (trailOnly || currentHidden)}
              />
            );
          }
          const { text, cut, maxWidth } = drawn(parent.label, parentFit);
          return (
            <ParentCrumb
              key={`${i}:${parent.href}`}
              parent={parent}
              onLinkClick={clickOf(parent)}
              text={text}
              cut={cut}
              maxWidth={maxWidth}
              canHover={canHover}
              barClassName={trailClass.bar}
              last={(trailOnly || currentHidden) && i === parents.length - 1}
            />
          );
        })}
        {!trailOnly && !currentHidden && (
          <BreadcrumbItem className="min-w-0">
            {pageLoading ? (
              <UnifiedSkeleton as="span" className={cn('inline-block w-24', trailClass.bar)} />
            ) : (
              <BreadcrumbPage
                className={cn('block min-w-0 truncate', trailClass.current)}
                style={currentDrawn.maxWidth === undefined ? undefined : { maxWidth: currentDrawn.maxWidth }}
                aria-label={currentDrawn.cut ? current : undefined}
              >
                {currentDrawn.text}
              </BreadcrumbPage>
            )}
          </BreadcrumbItem>
        )}
      </BreadcrumbList>
    </Breadcrumb>
  );
}

/**
 * The runs of folded parents: at a run's start its length, at the rest of it 0, nothing elsewhere. A loading parent
 * (no fit: it is outside the ladder) between two folded ones belongs to their run, so the trail keeps one "…".
 */
function foldedRuns(fits: readonly (CrumbFit | undefined)[]): Map<number, number> {
  const runs = new Map<number, number>();
  let i = 0;
  while (i < fits.length) {
    if (fits[i]?.kind !== 'folded') {
      i++;
      continue;
    }
    let end = i + 1;
    for (let j = i + 1; j < fits.length; j++) {
      if (fits[j]?.kind === 'folded') end = j + 1;
      else if (fits[j] !== undefined) break;
    }
    runs.set(i, end - i);
    for (let j = i + 1; j < end; j++) runs.set(j, 0);
    i = end;
  }
  return runs;
}

/**
 * Step 6's "…": the folded parents behind one button, a menu of links to them (pointer, touch and keyboard alike).
 * `last`: nothing is drawn after it (the page's name too narrow, or a trail without one), so no separator.
 */
function FoldedCrumb({
  parents,
  clickOf,
  last = false,
}: {
  parents: readonly PageBreadcrumbParent[];
  clickOf: (level: PageBreadcrumbParent) => (event: MouseEvent<HTMLAnchorElement>) => void;
  last?: boolean;
}) {
  const items = parents.map((parent, i) => ({
    id: `${i}:${parent.href}`,
    label: parent.label,
    href: parent.href,
    onLinkClick: clickOf(parent),
  }));
  return (
    <>
      <BreadcrumbItem className="shrink-0">
        <ActionsMenuDropdown
          align="start"
          variant="overlay"
          groups={[{ items }]}
          customTrigger={
            // The trail's own type and grey, the primary on hover, as its links (`link`, tone neutral; `wrap`: no box).
            <Button
              type="button"
              variant="link"
              size="wrap"
              data-tone="neutral"
              aria-label={`Hidden levels: ${parents.map(parent => parent.label).join(', ')}`}
            >
              {CRUMB_FOLDED}
            </Button>
          }
        />
      </BreadcrumbItem>
      {!last && <BreadcrumbSeparator className="shrink-0">{PAGE_BREADCRUMB_SEPARATOR}</BreadcrumbSeparator>}
    </>
  );
}

function ParentCrumb({
  parent,
  onLinkClick,
  text,
  cut,
  maxWidth,
  canHover,
  barClassName,
  last = false,
}: {
  parent: PageBreadcrumbParent;
  onLinkClick: (event: MouseEvent<HTMLAnchorElement>) => void;
  text: string;
  cut: boolean;
  maxWidth: number | undefined;
  canHover: boolean;
  /** The loading bar's height, the trail's line. */
  barClassName: string;
  /** The trail's end (no current page): no separator after it, and it truncates as the page's name would. */
  last?: boolean;
}) {
  const { label, href, loading } = parent;
  return (
    <>
      <BreadcrumbItem className={last ? 'min-w-0' : 'shrink-0'}>
        {loading ? (
          <BreadcrumbLink loading className={barClassName} />
        ) : (
          <FloatingTooltip as="span" content={label} disabled={!cut || !canHover} triggerClassName="flex min-w-0">
            <BreadcrumbLink asChild loading={false}>
              <Link
                href={href}
                className="block truncate"
                style={maxWidth === undefined ? undefined : { maxWidth }}
                aria-label={cut ? label : undefined}
                onClick={onLinkClick}
              >
                {text}
              </Link>
            </BreadcrumbLink>
          </FloatingTooltip>
        )}
      </BreadcrumbItem>
      {!last && <BreadcrumbSeparator className="shrink-0">{PAGE_BREADCRUMB_SEPARATOR}</BreadcrumbSeparator>}
    </>
  );
}
