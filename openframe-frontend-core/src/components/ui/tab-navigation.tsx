'use client';

import type React from 'react';
import {
  createContext,
  useContext,
  useState,
  useEffect,
  useLayoutEffect,
  useDeferredValue,
  useMemo,
  useRef,
  useCallback,
  memo,
  startTransition,
} from 'react';
import { useSearchParams, useRouter, usePathname } from '../../embed-shims/next-navigation';
import { cn } from '../../utils/cn';
import { TextLineSkeleton, UnifiedSkeleton } from '../loading/unified-skeleton';
import { BUTTON_KIND_CLASS, Button } from './button';
import { LOADING_NOOP, LoadingItems, useLoadingScope } from './loading-scope';
import { Tag } from './tag';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from './tooltip';
import { type TabAutoAdvance, VerticalTabList } from './vertical-tab-list';

export interface TabItem {
  id: string;
  label: string;
  /** Optional — text-only tabs (e.g. the homepage content-strip switcher) omit it. */
  icon?: React.ComponentType<React.SVGProps<SVGSVGElement>>;
  /**
   * The tab's panel. Its props come from the caller's shared `componentProps`
   * bag (see `<TabContent>`, which IS generic over that bag) — but a
   * heterogeneous tab LIST cannot name it, and the two live usage patterns
   * demand OPPOSITE defaults, so no single non-`any` type serves both:
   *
   *   a) panels WITH required props — `TabItem[]` holding
   *      `ComponentType<{ scheduleId: string }>` (openframe-oss-frontend's
   *      schedule / script detail tabs). Needs a default assignable INTO every
   *      concrete panel, i.e. `never`.
   *   b) panels rendered straight from `getTabComponent(...)` as
   *      `<TabComponent />` with no props (openframe-oss-frontend's customers /
   *      settings / scripts pages). Needs a default the empty prop bag
   *      satisfies, i.e. `Record<string, never>`.
   *
   * Verified with a generic `TabItem<P extends object = …>` against both
   * patterns: `Record<string, never>` rejects (a) (TS2322 — "Property
   * 'scheduleId' is missing"), `never` rejects (b) (TS2769/TS2786 — "'C' cannot
   * be used as a JSX component"). Typing this therefore means migrating the
   * consumers to `TabItem<TheirProps>`, not changing this line.
   */
  /* oxlint-disable-next-line typescript/no-explicit-any -- Only the embedding app can name this component's props.
   * Two live callers want opposite defaults for a generic `TabItem<P>`, so typing it changes the contract for
   * every embedder. */
  component?: React.ComponentType<any>;
  indicator?: 'success' | 'warning' | 'error';
  /**
   * A stamp drawn after the label, e.g. "Beta" on a tab that is shipped but
   * still behind its flag. The same `warning` chip the navigation sidebar draws
   * for `NavigationSidebarItem.badge`; the tab's accessible name becomes
   * "Label (Badge)". Cased as read — the chip upper-cases it.
   */
  badge?: string;
  /**
   * A note about the tab (what it holds, who sees it), shown in a tooltip under the tab while it is hovered or
   * focused, and read as the tab's description. Hover and focus only: on touch a tap still just opens the tab.
   */
  tooltip?: string;
  /** A second, quieter line of text: beside the label from `md`, under it below. */
  sublabel?: string;
  /** A leading visual used instead of `icon` (an avatar, a logo), drawn `TAB_AVATAR_PX` square. Rendered as given. */
  avatar?: React.ReactNode;
  /**
   * 0..1. Set on the ACTIVE tab, the underline stops being a selection marker
   * and becomes a progress line: its width is this fraction of the tab, and it
   * moves there linearly over `progressTransitionMs`. Start it above 0 (the
   * first step of N is 1/N): at 0 the open tab has no underline at all. A timed, auto-advancing
   * strip (a looping demo) uses it; `0` snaps back with no animation.
   */
  progress?: number;
  /**
   * The tab's own colour (a CSS colour, such as the hex an agent's identity
   * stores): its underline and its icon take it while the tab is open. Omitted,
   * they are the platform's accent.
   */
  accent?: string;
  /**
   * Vertical lists only: where the tab's content is a page of its own. Given on every tab, the rows are links below the
   * content's lg step, where no panel fits beside the list, and tabs from it.
   */
  href?: string;
}

/**
 * How a strip marks its tabs.
 *
 * - `default`: the tabs touch, and the open tab is marked by the underline alone.
 * - `admin`: the product admin's tab bar. A gap between tabs, and the open and the
 *   hovered tab carry an accent fade above the underline.
 */
export type TabNavigationVariant = 'default' | 'admin';

const TabNavigationVariantContext = createContext<TabNavigationVariant>('default');

/**
 * Sets the variant of every `TabNavigation` below it that does not pass its own
 * `variant`. An app whose tab bars all share one look mounts it once in its layout.
 */
export function TabNavigationVariantProvider({
  variant,
  children,
}: {
  variant: TabNavigationVariant;
  children: React.ReactNode;
}) {
  return <TabNavigationVariantContext.Provider value={variant}>{children}</TabNavigationVariantContext.Provider>;
}

export interface TabNavigationUrlSyncOptions {
  paramName?: string; // Default: 'tab'
  replaceState?: boolean; // Default: true (use replace instead of push)
}

interface TabNavigationProps {
  // Legacy controlled mode (when urlSync is disabled)
  activeTab?: string;
  onTabChange?: (tabId: string) => void;

  tabs: TabItem[];
  className?: string;
  shadowClassName?: string; // Tailwind class for shadow gradient color, e.g. "from-black" or "from-red-500"
  /** Force the right-edge gradient to always render, independent of scroll state. */
  showRightGradient?: boolean;
  /** Force the left-edge gradient to always render, independent of scroll state. */
  showLeftGradient?: boolean;
  /** Tabs grow to share the bar's full width equally (Figma segmented-underline
   *  look, e.g. the 480px homepage strip switcher). Default: natural width. */
  stretchTabs?: boolean;
  /**
   * Where a tab's content sits inside the tab. `center` (default) suits tabs of
   * natural width; `start` reads better when `stretchTabs` makes each tab wide
   * (a timed demo's tabs: avatar, name and caption from the left edge).
   */
  tabAlign?: 'center' | 'start';
  /** How long the underline takes to reach a new `TabItem.progress` value. Default 200. */
  progressTransitionMs?: number;
  /** How the strip marks its tabs. Omitted: the nearest `TabNavigationVariantProvider`'s, else `default`. */
  variant?: TabNavigationVariant;
  /**
   * `vertical`: the tabs are a list beside their panel, for labels that are sentences (`VerticalTabList`): each row is its
   * `avatar` or `icon` and its whole label. The strip's own looks (`variant`, `stretchTabs`, `progress`, a badge, a
   * tooltip) are the horizontal one's. Default `horizontal`.
   */
  orientation?: 'horizontal' | 'vertical';
  /** Vertical: what the list holds, read out as its name. */
  label?: string;
  /** Vertical: the id of the panel the tabs change; its `aria-labelledby` is `verticalTabId(panelId, activeTab)`. */
  panelId?: string;
  /** Vertical: the list plays by itself (`useScenarioPlayer`); the open row shows its time as a filling line. */
  autoAdvance?: TabAutoAdvance;
  /** Vertical: what stands in for each row's `avatar` while the tabs are read. */
  skeletonRowAvatar?: React.ReactNode;

  // URL sync mode
  urlSync?: boolean | TabNavigationUrlSyncOptions;
  defaultTab?: string; // Fallback when no valid tab in URL or initial value
  /**
   * The tab labels are static copy (config, never read data): in a loading scope the real strip is drawn (inert)
   * instead of its skeleton bars. Default `false`: labels built from read data stay skeletons.
   */
  staticLabels?: boolean;
  /** The tabs are still being read: the strip draws its skeleton (or, with `staticLabels`, the real strip inert). A
   *  loading scope does the same. */
  loading?: boolean;
  /** Tabs the skeleton draws: the tabs the host reads. Default `tabs.length`. */
  skeletonCount?: number;
  /** The skeleton's tabs lead with an avatar (the host's read tabs carry one). Default: whether any tab in `tabs` has
   *  one, which a host that has not read its tabs yet (empty `tabs`) cannot answer: it states it here. */
  skeletonAvatar?: boolean;
  /** The skeleton's tabs carry a second line (the host's read tabs carry a `sublabel`). Default: whether any tab in
   *  `tabs` has one; a host with no tabs yet states it here. */
  skeletonSublabel?: boolean;

  /**
   * Render prop for the tab BODY. Receives the tab to render and, additively,
   * a `isStale` flag — true while the bar has already moved to a newly clicked
   * tab but the body is still showing the PREVIOUS one (see `deferredActiveTab`
   * below). Use it to dim the body or show a pending hint; without it a slow
   * tab looks like a tab that simply did nothing.
   */
  children?: (activeTab: string, state: { isStale: boolean }) => React.ReactNode;
}

/** Where the underline sits, in the strip's own coordinates. */
interface IndicatorRect {
  left: number;
  width: number;
}

const HIDDEN_INDICATOR: IndicatorRect = { left: 0, width: 0 };

/** The strip's layout, read by the strip and by its skeleton, so the skeleton is the strip's size. */
const STRIP_FRAME_CLASS = 'relative w-full';
const STRIP_ROW_CLASS =
  'scrollbar-hide relative flex h-full items-center justify-start overflow-x-auto overflow-y-hidden';
const ADMIN_TAB_GAP_CLASS = 'gap-[var(--spacing-system-xxs)]';
/** A tab's box, loaded and loading: the lib's tab (`Button variant="tab"`), which the loading tab draws too. */
const TAB_CLASS = BUTTON_KIND_CLASS.tab;
const TAB_AVATAR_GAP_CLASS = 'gap-[var(--spacing-system-xsf)]';
/** A tab's avatar, in px: the size a host draws `TabItem.avatar` at, and the circle the skeleton draws for it. */
export const TAB_AVATAR_PX = 24;
const TAB_STRETCH_CLASS = 'flex-1';
const tabAlignClass = (tabAlign: 'center' | 'start') =>
  tabAlign === 'start' ? 'justify-start text-left' : 'justify-center';
/** A tab with a second line: the label and its sublabel, beside each other from md, stacked below. */
const TAB_SUBLABEL_WRAP_CLASS =
  'flex min-w-0 flex-col items-start text-left content-md:flex-row content-md:items-baseline content-md:gap-[var(--spacing-system-xsf)]';
const STRIP_BORDER_CLASS = 'pointer-events-none absolute bottom-0 left-0 right-0 h-px';

/**
 * A tab's note (`TabItem.tooltip`), under the tab while it is hovered or focused. The tab stays the trigger, so its
 * click, ref and `data-state` are its own (the tab's props win over the trigger's in the merge).
 */
function TabTooltip({ text, children }: { text: string; children: React.ReactElement }) {
  return (
    <TooltipProvider delayDuration={300}>
      <Tooltip>
        <TooltipTrigger asChild>{children}</TooltipTrigger>
        <TooltipContent side="bottom" className="max-w-xs">
          {text}
        </TooltipContent>
      </Tooltip>
    </TooltipProvider>
  );
}

const StatusDot = ({ indicator, className }: { indicator: NonNullable<TabItem['indicator']>; className?: string }) => (
  <div
    className={cn(
      'h-3 w-3 rounded-full border-2 border-ods-bg',
      indicator === 'error' && 'bg-ods-error',
      indicator === 'warning' && 'bg-ods-accent',
      indicator === 'success' && 'bg-ods-success',
      className,
    )}
  />
);

interface TabBarProps {
  tabs: TabItem[];
  activeTab: string;
  onTabChange: (tabId: string) => void;
  className?: string;
  shadowClassName?: string;
  showLeftGradient: boolean;
  showRightGradient: boolean;
  stretchTabs: boolean;
  tabAlign: 'center' | 'start';
  progressTransitionMs: number;
  variant: TabNavigationVariant;
  /** The tabs are read data (not `staticLabels`): each tab carries `data-loading-item`, as its skeleton's tabs do. */
  itemMarks: boolean;
}

/**
 * The strip itself — buttons, overflow scrolling, edge fades, underline.
 *
 * Split out of `TabNavigation` for one reason, and it is a performance one: the
 * strip keeps state that changes for reasons having nothing to do with which tab
 * is open (scroll position → edge fades, ResizeObserver → re-measure). While
 * that state lived on `TabNavigation`, every one of those updates re-rendered
 * the component that CALLS the body render prop, so merely scrolling the tab
 * strip on a narrow screen re-rendered whatever heavy table was open underneath.
 * Down here it re-renders only the bar; `TabNavigation` — and the body — never
 * hear about it.
 */
const TabBar = memo(function TabBarImpl({
  tabs,
  activeTab,
  onTabChange,
  className,
  shadowClassName,
  showLeftGradient,
  showRightGradient,
  stretchTabs,
  tabAlign,
  progressTransitionMs,
  variant,
  itemMarks,
}: TabBarProps) {
  const isAdmin = variant === 'admin';
  const scrollRef = useRef<HTMLDivElement>(null);
  const activeTabRef = useRef<HTMLButtonElement>(null);
  const isFirstActiveScrollRef = useRef(true);
  const [canScrollLeft, setCanScrollLeft] = useState(false);
  const [canScrollRight, setCanScrollRight] = useState(false);

  // The underline is ONE element that slides, not a div mounted under whichever
  // tab is active — that version could only ever pop from tab to tab. Position
  // is measured rather than derived from CSS because the tabs are natural-width
  // (label-dependent) and live in a scroll container, so nothing but layout
  // knows where the active one actually is.
  const [indicator, setIndicator] = useState<IndicatorRect>(HIDDEN_INDICATOR);
  // Suppresses the slide for the FIRST placement: a deep link landing on the
  // third tab should not open with the underline gliding in from the left edge.
  //
  // It must only become true one render AFTER the underline first gets a real
  // position. Flipping it in the SAME render would put the transition class on
  // the element for the very paint where width and opacity jump off zero, and
  // the browser would animate exactly the entrance this exists to suppress.
  //
  // Tracked as state adjusted while rendering rather than a ref written in a
  // layout effect: it drives a className, i.e. rendered output, and output must
  // not depend on a value React is not tracking. `measureIndicator` keeps
  // `indicator`'s identity stable when the measurement is unchanged, so
  // comparing by identity is what "the position moved" means. Once
  // `placedOnce` is true nothing here writes again.
  const [placement, setPlacement] = useState<{ indicator: IndicatorRect; placedOnce: boolean }>({
    indicator: HIDDEN_INDICATOR,
    placedOnce: false,
  });

  const measureIndicator = useCallback(() => {
    const active = activeTabRef.current;
    // No active tab (unknown id, or an empty tabs array) → collapse it away
    // rather than leaving it under whichever tab it last sat on.
    const next = active ? { left: active.offsetLeft, width: active.offsetWidth } : HIDDEN_INDICATOR;
    setIndicator(prev => (prev.left === next.left && prev.width === next.width ? prev : next));
  }, []);

  const updateScrollShadows = useCallback(() => {
    const el = scrollRef.current;
    if (!el) return;
    setCanScrollLeft(el.scrollLeft > 0);
    setCanScrollRight(el.scrollLeft + el.clientWidth < el.scrollWidth - 1);
  }, []);

  // Layout effect: the underline's first frame must already be under the right
  // tab. In a passive effect it would paint at the previous position first.
  useLayoutEffect(() => {
    measureIndicator();
  }, [measureIndicator, activeTab, tabs]);

  useEffect(() => {
    const el = scrollRef.current;
    if (!el) return undefined;

    updateScrollShadows();

    // Translate a vertical mouse wheel into horizontal scroll. macOS mice emit
    // only deltaY, which the browser won't apply to a horizontal-only overflow
    // container, so the strip is otherwise un-scrollable with a plain mouse.
    // Non-passive so preventDefault() can suppress the page from scrolling.
    const onWheel = (e: WheelEvent) => {
      // A trackpad's horizontal gesture (deltaX) already scrolls natively; a
      // pinch-zoom arrives as wheel+ctrlKey — leave both untouched.
      if (e.deltaX !== 0 || e.ctrlKey) return;
      if (el.scrollWidth <= el.clientWidth) return;
      // deltaY isn't always pixels: Firefox mice report lines (deltaMode 1),
      // some devices pages (mode 2). Normalize so the scroll isn't a no-op.
      const delta = e.deltaMode === 1 ? e.deltaY * 40 : e.deltaMode === 2 ? e.deltaY * el.clientWidth : e.deltaY;
      // Only consume the event while there's room to scroll in that direction;
      // at either edge, let it bubble so the page scrolls (native chaining).
      const canGoRight = el.scrollLeft + el.clientWidth < el.scrollWidth - 1;
      const canGoLeft = el.scrollLeft > 0;
      if ((delta > 0 && !canGoRight) || (delta < 0 && !canGoLeft)) return;
      el.scrollLeft += delta;
      e.preventDefault();
    };

    // Scrolling moves the viewport, not the content — `offsetLeft` is unchanged,
    // so only the fades need recomputing. A resize moves both.
    el.addEventListener('scroll', updateScrollShadows, { passive: true });
    el.addEventListener('wheel', onWheel, { passive: false });
    const ro = new ResizeObserver(() => {
      updateScrollShadows();
      measureIndicator();
    });
    ro.observe(el);
    // Web fonts land after first paint and change every label's width, which
    // moves every tab but fires no resize on the strip itself.
    let cancelled = false;
    document.fonts?.ready
      .then(() => {
        if (!cancelled) measureIndicator();
      })
      .catch(() => {});

    return () => {
      cancelled = true;
      el.removeEventListener('scroll', updateScrollShadows);
      el.removeEventListener('wheel', onWheel);
      ro.disconnect();
    };
  }, [updateScrollShadows, measureIndicator]);

  // Bring the active tab into view when it changes (e.g. clicking a partly
  // off-screen tab, or a URL-driven change). Uses the browser's own smooth
  // scroll and moves ONLY the strip — never the page — by nudging just enough
  // to reveal the tab on whichever edge it's clipped. Complements the native
  // trackpad / Shift+wheel / mouse-wheel scrolling rather than fighting it.
  useEffect(() => {
    const el = scrollRef.current;
    const active = activeTabRef.current;
    if (!el || !active) return;
    // On mount (e.g. a deep link landing on an off-screen tab, such as
    // `?tab=software` as the last of many), snap instantly instead of visibly
    // sliding right after first paint — smooth is reserved for later tab changes.
    const behavior = isFirstActiveScrollRef.current ? 'auto' : 'smooth';
    isFirstActiveScrollRef.current = false;
    const elRect = el.getBoundingClientRect();
    const aRect = active.getBoundingClientRect();
    if (aRect.left < elRect.left) {
      el.scrollBy({ left: aRect.left - elRect.left, behavior });
    } else if (aRect.right > elRect.right) {
      el.scrollBy({ left: aRect.right - elRect.right, behavior });
    }
  }, [activeTab]);

  const leftFade = canScrollLeft || showLeftGradient;
  const rightFade = canScrollRight || showRightGradient;

  const borderStyle = useMemo<React.CSSProperties>(() => {
    const c = 'var(--color-border-default)';
    if (leftFade && rightFade) {
      return {
        background: `linear-gradient(to right, transparent 0, ${c} 40px, ${c} calc(100% - 40px), transparent 100%)`,
      };
    }
    if (leftFade) {
      return { background: `linear-gradient(to right, transparent 0, ${c} 40px, ${c} 100%)` };
    }
    if (rightFade) {
      return { background: `linear-gradient(to right, ${c} 0, ${c} calc(100% - 40px), transparent 100%)` };
    }
    return { background: c };
  }, [leftFade, rightFade]);

  // Real width, moved by `translateX`. This used to be a 1px bar stretched with
  // `scaleX(width)` — transform and opacity being the only properties the
  // compositor can animate without laying out again — but scaling from a ONE
  // PIXEL base turns that pixel into an error multiplier.
  //
  // A CSS pixel only lands on a whole device pixel at integer scale factors. At
  // 125% / 150% OS scaling, a scaled Mac resolution, or any browser zoom, the
  // base is rasterized at the nearest whole device pixel — call it 0.8 or 1.33
  // CSS px — and `scaleX(150)` multiplies that rounding by 150. The underline
  // then renders a fifth short or a third long, per tab, with `measureIndicator`
  // having been perfectly correct all along. It shows up from the SECOND tab
  // change on, because that is when the transition promotes the bar into its own
  // composited layer, where it is rasterized in its own 1×4 coordinate space and
  // only then stretched.
  //
  // Animating `width` costs a layout per frame for this one element — it is
  // `absolute`, so nothing else in the strip is laid out with it, and 200ms of
  // that for a 4px-tall bar is not measurable. Correctness at every zoom level
  // is worth more than keeping one property on the compositor.
  const isPlaced = indicator.width > 0;
  // A tab that reports `progress` turns the underline into a progress line.
  const activeProgress = tabs.find(tab => tab.id === activeTab)?.progress;
  const hasProgress = typeof activeProgress === 'number';
  // A progress line always GROWS from the start of its tab. A run that starts
  // over (another tab opened, by the rotation or by choice, or the same tab
  // chosen again: its progress fell back) is first drawn EMPTY, with no
  // transition, and only then let run to its value. Without that the line
  // either slid across from the last tab, shrank back, or appeared already
  // part-way and sat still until the next step.
  const target = hasProgress ? Math.max(0, Math.min(1, activeProgress)) : 1;
  // It starts on no tab at all, so the FIRST paint is a run starting over too:
  // a page load, the rotation and a click all begin the line the same way.
  const [run, setRun] = useState<{ tab: string | null; progress: number }>({ tab: null, progress: 0 });
  const startsOver = hasProgress && (run.tab !== activeTab || target < run.progress);
  // The same run moving forward: follow it (state derived from props during render).
  if (hasProgress && !startsOver && run.progress !== target) setRun({ tab: activeTab, progress: target });
  useEffect(() => {
    if (!startsOver) return undefined;
    // Two frames: the empty line has to be painted before it is let run.
    let second = 0;
    const first = requestAnimationFrame(() => {
      second = requestAnimationFrame(() => setRun({ tab: activeTab, progress: target }));
    });
    return () => {
      cancelAnimationFrame(first);
      cancelAnimationFrame(second);
    };
  }, [startsOver, activeTab, target]);
  const progress = startsOver ? 0 : target;
  // The open tab's own colour, when it has one; else the platform's accent.
  const activeAccent = tabs.find(tab => tab.id === activeTab)?.accent;
  const indicatorStyle: React.CSSProperties = {
    width: `${indicator.width * progress}px`,
    transform: `translateX(${indicator.left}px)`,
    opacity: isPlaced ? 1 : 0,
    // Width only, linear: a progress line is a clock, not a slide between
    // tabs. At 0 it snaps, so a restarted or newly chosen tab starts empty.
    ...(hasProgress
      ? {
          transitionProperty: 'width',
          transitionTimingFunction: 'linear',
          transitionDuration: progress === 0 ? '0ms' : `${progressTransitionMs}ms`,
        }
      : null),
  };
  // True from the render AFTER the one that first committed a real position.
  const shouldAnimateIndicator =
    placement.placedOnce || (placement.indicator !== indicator && placement.indicator.width > 0);
  if (!placement.placedOnce && placement.indicator !== indicator) {
    setPlacement({ indicator, placedOnce: shouldAnimateIndicator });
  }

  return (
    <div className={cn(STRIP_FRAME_CLASS, className)}>
      {/* scrollbar-hide: tabs stay swipe/wheel-scrollable, bar never shows.
          `relative` makes this the offsetParent the underline is measured against. */}
      <div ref={scrollRef} className={cn(STRIP_ROW_CLASS, isAdmin && ADMIN_TAB_GAP_CLASS)}>
        {tabs.map(tab => {
          const isActive = activeTab === tab.id;

          const tabButton = (
            <Button
              variant="tab"
              key={tab.id}
              ref={isActive ? activeTabRef : undefined}
              data-loading-item={itemMarks || undefined}
              data-state={isActive ? 'active' : undefined}
              // The admin strip marks its open and hovered tab with the accent fade; the default one by the underline alone.
              data-emphasis={isAdmin ? 'fade' : undefined}
              type="button"
              onClick={() => onTabChange(tab.id)}
              aria-label={tab.badge ? `${tab.label} (${tab.badge})` : undefined}
              className={cn(
                tabAlignClass(tabAlign),
                stretchTabs && TAB_STRETCH_CLASS,
                tab.avatar && TAB_AVATAR_GAP_CLASS,
              )}
            >
              {tab.avatar ? (
                <div className="relative flex shrink-0 items-center justify-center">
                  {tab.avatar}
                  {tab.indicator && <StatusDot indicator={tab.indicator} className="absolute right-0 top-[-3px]" />}
                </div>
              ) : tab.icon ? (
                <div className="relative flex items-center justify-center">
                  <tab.icon
                    className={cn(
                      'h-4 w-4 transition-colors content-md:h-6 content-md:w-6',
                      isActive
                        ? !tab.accent && 'text-ods-accent'
                        : cn('text-ods-text-secondary', !isAdmin && 'group-hover:text-ods-text-primary'),
                    )}
                    style={isActive && tab.accent ? { color: tab.accent } : undefined}
                  />
                  {tab.indicator && <StatusDot indicator={tab.indicator} className="absolute right-0 top-[-3px]" />}
                </div>
              ) : tab.indicator ? (
                // Text-only tabs keep their status badge — inline dot before
                // the label (there's no icon corner to anchor to).
                <StatusDot indicator={tab.indicator} className="shrink-0" />
              ) : null}

              {tab.sublabel ? (
                <span className={TAB_SUBLABEL_WRAP_CLASS}>
                  <span
                    className={cn(
                      'whitespace-nowrap transition-colors text-h4',
                      isActive
                        ? 'text-ods-text-primary'
                        : cn('text-ods-text-secondary', !isAdmin && 'group-hover:text-ods-text-primary'),
                    )}
                  >
                    {tab.label}
                  </span>
                  <span className="whitespace-nowrap text-ods-text-secondary text-h6">{tab.sublabel}</span>
                </span>
              ) : (
                <span
                  className={cn(
                    'whitespace-nowrap transition-colors text-h4',
                    isActive ? 'text-ods-text-primary' : 'text-ods-text-secondary',
                  )}
                >
                  {tab.label}
                </span>
              )}

              {tab.badge && (
                // The chip is 32px against a 20/24px label line. The negative
                // margin takes the difference back, so a stamped tab is exactly
                // as tall as its neighbours at every breakpoint. No hover shade:
                // the tab is the target, and the cursor passes through to it.
                <Tag
                  as="span"
                  aria-hidden
                  label={tab.badge}
                  variant="warning"
                  className="pointer-events-none my-[calc((var(--font-line-space-h4-body)_-_2rem)/2)] ml-[var(--spacing-system-xxs)] shrink-0"
                />
              )}
            </Button>
          );
          return tab.tooltip ? (
            <TabTooltip key={tab.id} text={tab.tooltip}>
              {tabButton}
            </TabTooltip>
          ) : (
            tabButton
          );
        })}

        {/* One underline for the whole strip, sliding between tabs. Inside the
            scroll container so it travels with the content. Width comes from the
            style below in real pixels — see why it is not a scaled 1px bar. */}
        <div
          aria-hidden
          // Deliberately reachable by test id: the bar is aria-hidden and
          // carries no text, so there is no accessible query for it, and its
          // computed width/transform is a real contract (see tab-navigation
          // tests) rather than incidental styling.
          data-testid="tab-navigation-underline"
          className={cn(
            'pointer-events-none absolute bottom-0 left-0 h-1 motion-reduce:transition-none',
            !activeAccent && 'bg-ods-accent',
            !hasProgress && shouldAnimateIndicator && 'transition-[transform,width,opacity] duration-200 ease-out',
          )}
          style={activeAccent ? { ...indicatorStyle, backgroundColor: activeAccent } : indicatorStyle}
        />
      </div>

      {/* Fade shadows — visible when content overflows or when forced via props */}
      {leftFade && (
        <div
          className={cn(
            'pointer-events-none absolute bottom-0 left-0 top-0 w-10 bg-gradient-to-r to-transparent',
            shadowClassName || 'from-ods-bg',
          )}
        />
      )}
      {rightFade && (
        <div
          className={cn(
            'pointer-events-none absolute bottom-0 right-0 top-0 w-10 bg-gradient-to-l to-transparent',
            shadowClassName || 'from-ods-bg',
          )}
        />
      )}

      {/* Bottom border — a gradient-capable 1px line that fades to transparent on any edge that has an active fade shadow. */}
      <div className={STRIP_BORDER_CLASS} style={borderStyle} />
    </div>
  );
});

interface TabNavigationSkeletonProps {
  /** How many tabs the strip draws. */
  count: number;
  /** Each tab leads with an avatar: a `TAB_AVATAR_PX` circle before its label. */
  avatar?: boolean;
  /** Each tab carries a quieter second line (`TabItem.sublabel`): beside the label from md, under it below. */
  sublabel?: boolean;
  stretchTabs?: boolean;
  tabAlign?: 'center' | 'start';
  variant?: TabNavigationVariant;
  className?: string;
}

/**
 * The strip while its tabs are read: the same strip, tab padding and gaps, each label a bar at the label's type
 * step, and the strip's bottom border drawn for real. `TabNavigation` draws it in a loading scope.
 */
function TabNavigationSkeleton({
  count,
  avatar = false,
  sublabel = false,
  stretchTabs = false,
  tabAlign = 'center',
  variant,
  className,
}: TabNavigationSkeletonProps) {
  const providedVariant = useContext(TabNavigationVariantContext);
  const isAdmin = (variant ?? providedVariant) === 'admin';
  return (
    <div className={cn(STRIP_FRAME_CLASS, className)} aria-hidden>
      <div className={cn(STRIP_ROW_CLASS, isAdmin && ADMIN_TAB_GAP_CLASS)}>
        <LoadingItems count={count}>
          {() => (
            <div
              data-loading-item
              className={cn(
                TAB_CLASS,
                tabAlignClass(tabAlign),
                stretchTabs && TAB_STRETCH_CLASS,
                avatar && TAB_AVATAR_GAP_CLASS,
              )}
            >
              {avatar && (
                <UnifiedSkeleton variant="circular" width={TAB_AVATAR_PX} height={TAB_AVATAR_PX} className="shrink-0" />
              )}
              {sublabel ? (
                <span className={TAB_SUBLABEL_WRAP_CLASS}>
                  <TextLineSkeleton as="span" type="h4" className="w-20" />
                  <TextLineSkeleton as="span" type="h6" className="w-28" />
                </span>
              ) : (
                <TextLineSkeleton type="h4" className="w-20" />
              )}
            </div>
          )}
        </LoadingItems>
      </div>
      <div className={cn(STRIP_BORDER_CLASS, 'bg-ods-border')} />
    </div>
  );
}

/**
 * Only a URL-synced bar reads the URL. `useSearchParams()` in a component makes Next render the whole page in the
 * browser when it is prerendered (or fail the build without a Suspense boundary), so a page whose tabs are plain
 * controlled state (`urlSync` off, the default) must not call it: that is what kept every page with a tab strip
 * (the flamingo homepage) from being served from a CDN (CU-17tkuw5xp4q). `urlSync` is fixed per bar; switching it
 * remounts the bar.
 */
export function TabNavigation(props: TabNavigationProps) {
  return props.urlSync ? <UrlSyncedTabNavigation {...props} /> : <TabNavigationBody {...props} searchParams={null} />;
}

function UrlSyncedTabNavigation(props: TabNavigationProps) {
  return <TabNavigationBody {...props} searchParams={useSearchParams()} />;
}

function TabNavigationBody({
  activeTab: controlledActiveTab,
  onTabChange: controlledOnTabChange,
  tabs,
  className,
  shadowClassName,
  showRightGradient = false,
  showLeftGradient = false,
  stretchTabs = false,
  tabAlign = 'center',
  progressTransitionMs = 200,
  variant: variantProp,
  urlSync = false,
  defaultTab,
  staticLabels = false,
  loading: loadingProp,
  skeletonCount,
  skeletonAvatar,
  skeletonSublabel,
  orientation = 'horizontal',
  label,
  panelId,
  autoAdvance,
  skeletonRowAvatar,
  children,
  searchParams,
}: TabNavigationProps & { searchParams: ReturnType<typeof useSearchParams> | null }) {
  const providedVariant = useContext(TabNavigationVariantContext);
  const variant = variantProp ?? providedVariant;
  const router = useRouter();
  const pathname = usePathname();

  // Determine URL sync settings
  const isUrlSyncEnabled = !!urlSync;
  const paramName = typeof urlSync === 'object' ? urlSync.paramName || 'tab' : 'tab';
  const replaceState = typeof urlSync === 'object' ? urlSync.replaceState !== false : true;

  // Valid tab IDs set
  const validTabIds = useMemo(() => new Set(tabs.map(t => t.id)), [tabs]);
  // A string, so the sync effect below depends on a VALUE rather than on the
  // `tabs` array identity — a consumer passing an inline array literal would
  // otherwise re-run that effect on every one of its renders.
  const fallbackTab = defaultTab || tabs[0]?.id || '';

  // What the URL currently says. Read during render (not in the effect) so the
  // effect can compare it against the last value it ACTED on.
  const urlTab = isUrlSyncEnabled ? searchParams?.get(paramName) || '' : '';

  // Get initial tab value
  const getInitialTab = () => {
    if (isUrlSyncEnabled && validTabIds.has(urlTab)) return urlTab;
    return fallbackTab;
  };

  // Internal state for URL sync mode
  const [internalActiveTab, setInternalActiveTab] = useState(getInitialTab);

  // Use internal state if URL sync is enabled, otherwise use controlled prop
  const activeTab = isUrlSyncEnabled ? internalActiveTab : controlledActiveTab || '';

  // The last URL value this component reconciled against.
  const lastSyncedUrlTabRef = useRef(urlTab);
  // Tabs written to the URL whose navigation has not landed yet, oldest first.
  // Until a write lands, `searchParams` still reports the PREVIOUS tab — and
  // reading that as somebody else editing the URL is exactly what used to push
  // the tab back to where the click started.
  const inFlightUrlTabsRef = useRef<string[]>([]);

  // Sync with URL changes (back/forward navigation, a link into a tab).
  //
  // Not guarded on `nextTab !== internalActiveTab`, which is what this used to
  // compare. That re-ran whenever our own click moved the state, and at that
  // moment `router.replace` has not landed — so it read the tab we just left,
  // decided the state was wrong, and pushed the tab BACK, only for the arriving
  // URL to move it forward again. Whether the flicker was visible came down to
  // whether the navigation beat the passive-effect flush.
  //
  // The three cases below are the three things that can actually have happened.
  useEffect(() => {
    if (!isUrlSyncEnabled) return;

    // 1. One of our own writes arriving. The state moved on the click, so there
    //    is nothing to set — just drop it, along with anything written before it
    //    that a faster second click has already superseded.
    const landed = inFlightUrlTabsRef.current.indexOf(urlTab);
    if (landed !== -1) {
      inFlightUrlTabsRef.current.splice(0, landed + 1);
      lastSyncedUrlTabRef.current = urlTab;
      return;
    }

    // 2. The URL has not moved. Either a write is still in flight and this run
    //    is an unrelated re-render landing in the gap (a `tabs` array with a
    //    fresh identity, say — which a guard on the URL alone would misread as
    //    an external change and use to undo the click), or the TAB LIST itself
    //    changed. The latter is why a URL guard is not enough on its own: a
    //    consumer whose tabs load asynchronously mounts with an empty list,
    //    resolves to no tab, and would then wait for a URL change that never
    //    comes — deep link dropped, nothing ever active. So re-resolve, but only
    //    when what we are showing is no longer in the list.
    if (urlTab === lastSyncedUrlTabRef.current) {
      setInternalActiveTab(prev => (validTabIds.has(prev) ? prev : validTabIds.has(urlTab) ? urlTab : fallbackTab));
      return;
    }

    // 3. The URL moved somewhere we did not write it: back/forward, a redirect,
    //    a link elsewhere on the page. That wins, and anything still in flight
    //    is stale by definition.
    inFlightUrlTabsRef.current.length = 0;
    lastSyncedUrlTabRef.current = urlTab;
    setInternalActiveTab(validTabIds.has(urlTab) ? urlTab : fallbackTab);
  }, [isUrlSyncEnabled, urlTab, validTabIds, fallbackTab]);

  // Everything the click handler reads but must not be re-created for. Held in
  // a ref so `handleTabChange` is reference-stable: it is the one prop that
  // would otherwise break `TabBar`'s memo on every navigation, since
  // `searchParams` gets a new identity each time ANY query param moves.
  const navRef = useRef({ isUrlSyncEnabled, controlledOnTabChange, searchParams, pathname, paramName, replaceState });
  // Filled in an effect rather than in the render body. With `useDeferredValue`
  // this component renders more than once per commit, and React is free to
  // discard a render outright — a ref written during one of those would hand the
  // click handler a `pathname`/`searchParams` pair that never committed, and the
  // click would write its query string against the wrong URL. A click can only
  // arrive after a commit, so the handler still reads current values.
  useEffect(() => {
    navRef.current = { isUrlSyncEnabled, controlledOnTabChange, searchParams, pathname, paramName, replaceState };
  });

  const handleTabChange = useCallback(
    (tabId: string) => {
      const nav = navRef.current;

      if (!nav.isUrlSyncEnabled) {
        // Legacy controlled mode
        nav.controlledOnTabChange?.(tabId);
        return;
      }

      // The bar follows the click immediately — this update stays urgent.
      setInternalActiveTab(tabId);
      // ...and is what the URL is about to say. Recorded so the sync effect knows
      // the param arriving later is ours, and knows that until it does arrive the
      // URL is merely stale rather than disagreeing with us. Skipped when it is
      // already the newest thing in flight, so a double-click on one tab does not
      // queue the same id twice.
      const inFlight = inFlightUrlTabsRef.current;
      if (inFlight[inFlight.length - 1] !== tabId) inFlight.push(tabId);

      const params = new URLSearchParams(nav.searchParams?.toString());
      params.set(nav.paramName, tabId);
      const method = nav.replaceState ? 'replace' : 'push';
      // Non-urgent: the navigation re-renders every `useSearchParams()` subscriber
      // on the page, which is a lot of work for a query param nobody is waiting
      // on. In a transition it yields to the click feedback instead of competing
      // with it.
      startTransition(() => {
        // `scroll: false` because only a query param moves here. The App Router
        // otherwise scrolls to the top on every navigation, which throws away the
        // reading position of anyone using a tab strip partway down a page.
        router[method](`${nav.pathname}?${params.toString()}`, { scroll: false });
      });

      nav.controlledOnTabChange?.(tabId);
    },
    [router],
  );

  // The tab BAR follows the click immediately; the tab BODY is deferred, which
  // makes React treat swapping it as a transition. That is the whole fix for the
  // flash: a tab whose data is not in the client cache yet SUSPENDS the moment it
  // mounts, and outside a transition React has to show that Suspense fallback —
  // so the skeleton appears for a frame before the real content lands. Inside a
  // transition React keeps the previous tab on screen and swaps only once the new
  // one is ready. Deferring the body rather than the whole state keeps the
  // underline responsive, so the click still feels instant.
  //
  // Two things this asks of the consumer, both worth knowing:
  //  - The render prop runs on BOTH passes (once with the old id, once with the
  //    new). Put anything expensive behind `memo` so the first pass is free.
  //  - A SLOW tab leaves the previous tab's content under the new tab's
  //    underline with nothing saying so — worse than a skeleton, because stale
  //    data reads as fresh data. `isStale` is handed to the render prop so the
  //    body can mark itself while it waits.
  const deferredActiveTab = useDeferredValue(activeTab);
  const isStale = activeTab !== deferredActiveTab;
  // In a loading scope the body below draws its own loading state. The strip draws its skeleton, unless the caller
  // says its labels are static copy (`staticLabels`): then the real strip is drawn, inert.
  const loading = useLoadingScope() || !!loadingProp;

  return (
    <>
      {orientation === 'vertical' ? (
        <VerticalTabList
          tabs={tabs}
          activeTab={activeTab}
          onTabChange={handleTabChange}
          label={label}
          panelId={panelId}
          autoAdvance={autoAdvance}
          loading={loading}
          rows={{ skeletonCount, skeletonAvatar: skeletonRowAvatar }}
          className={className}
        />
      ) : loading && staticLabels ? (
        <div className="contents" aria-hidden="true" inert>
          <TabBar
            tabs={tabs}
            activeTab={activeTab}
            onTabChange={LOADING_NOOP}
            className={className}
            shadowClassName={shadowClassName}
            showLeftGradient={showLeftGradient}
            showRightGradient={showRightGradient}
            stretchTabs={stretchTabs}
            tabAlign={tabAlign}
            progressTransitionMs={progressTransitionMs}
            variant={variant}
            itemMarks={false}
          />
        </div>
      ) : loading ? (
        <TabNavigationSkeleton
          count={skeletonCount ?? tabs.length}
          avatar={skeletonAvatar ?? tabs.some(tab => Boolean(tab.avatar))}
          sublabel={skeletonSublabel ?? tabs.some(tab => Boolean(tab.sublabel))}
          stretchTabs={stretchTabs}
          tabAlign={tabAlign}
          variant={variant}
          className={className}
        />
      ) : (
        <TabBar
          tabs={tabs}
          activeTab={activeTab}
          onTabChange={handleTabChange}
          className={className}
          shadowClassName={shadowClassName}
          showLeftGradient={showLeftGradient}
          showRightGradient={showRightGradient}
          stretchTabs={stretchTabs}
          tabAlign={tabAlign}
          progressTransitionMs={progressTransitionMs}
          variant={variant}
          itemMarks={!staticLabels}
        />
      )}

      {/* Render children with active tab if provided */}
      {children && children(deferredActiveTab, { isStale })}
    </>
  );
}

// Utility function to get tab by id
export const getTabById = (tabs: TabItem[], tabId: string): TabItem | undefined => tabs.find(tab => tab.id === tabId);

// Utility function to get tab component
export const getTabComponent = (tabs: TabItem[], tabId: string): TabItem['component'] | null => {
  const tab = getTabById(tabs, tabId);
  return tab?.component || null;
};
