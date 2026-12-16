'use client';

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { CSSProperties, ReactNode } from 'react';
import { flushSync } from 'react-dom';
import { ContentAreaWidthContext, contentStepFor } from '../../hooks/ui/use-content-breakpoint';
import { useIsomorphicLayoutEffect } from '../../hooks/ui/use-isomorphic-layout-effect';
import type { NavigationSidebarConfig } from '../../types/navigation';
import { cn } from '../../utils';
import { NotificationDrawer } from '../features/notifications/notification-drawer';
import { previewFadeMask } from '../ui/fade-preview';
import { useMobileActionBarHeight } from '../ui/mobile-action-bar';
import { AppHeader, type AppHeaderProps } from './app-header';
import {
  AppLayoutDrawerContainerContext,
  type AppLayoutDrawerCoordination,
  AppLayoutDrawerCoordinationContext,
  type AppLayoutDrawerHandle,
  ComposerDockHeightContext,
} from './app-layout-context';
import { AppLayoutSidePanel, type AppLayoutSidePanelConfig, useAppLayoutSidePanel } from './app-layout-side-panel';
import { AppLayoutWorkArea, type AppLayoutWorkAreaMode } from './app-layout-work-area';
import { MobileBurgerMenu, type MobileBurgerMenuProps } from './mobile-burger-menu';
import { MobileSidePanel } from './mobile-side-panel';
import { NavigationSidebar } from './navigation-sidebar';

export interface AppLayoutProps {
  children: ReactNode;
  sidebarConfig: NavigationSidebarConfig;
  headerProps: Omit<AppHeaderProps, 'isMobileMenuOpen' | 'onToggleMobileMenu' | 'disabled'>;
  mainClassName?: string;
  className?: string;
  mobileBurgerMenuProps: Omit<MobileBurgerMenuProps, 'isOpen' | 'onClose' | 'config' | 'disabled'>;
  /**
   * When true, disables navigation/header chrome interactions except the mobile
   * burger menu toggle and the sidebar collapse/expand button. Main content
   * (`children`) is not affected and stays fully interactive.
   */
  disabled?: boolean;
  /**
   * Slot for an in-layout drawer (typically an `AppLayoutDrawer` tree). Rendered
   * inside the layout's drawer-container context so the drawer can portal into
   * the main-area container. Keeping it separate from `children` clarifies that
   * the drawer is part of the layout chrome, not page content.
   */
  drawer?: ReactNode;
  /**
   * Full-width banner rendered ABOVE both the sidebar and the header, spanning
   * the entire viewport width and pinned to the top of the layout. Optional —
   * when omitted the layout is unchanged. Used for global, cross-page callouts
   * (e.g. an onboarding "complete your setup" bar). The sidebar + header + main
   * area occupy the remaining height below it.
   */
  topBar?: ReactNode;
  /**
   * A panel docked beside the content (the Mingo chat). It narrows the
   * content instead of covering it, and the content then lays out by its own
   * width: `<main>` becomes an `ods-content-area` whose tokens and
   * `content-md:` / `content-lg:` classes follow the room the panel leaves.
   * Without room to dock (or on a phone) the header's Mingo button opens it
   * over the content area. Optional; without it the layout is unchanged.
   */
  sidePanel?: AppLayoutSidePanelConfig;
  /**
   * A bar docked under the page (the Mingo composer). It sits below the
   * scrolling `<main>`, outside it, so it stays put while the page scrolls and
   * the page's scroll area ends above it: nothing is ever hidden under it. It
   * spans the page column — left of a `sidePanel` — and, on a phone, sits at
   * the bottom of the screen; the bottom safe-area inset belongs to the layout
   * root (the host's `className`), not to the dock.
   *
   * With it, the page column is an adaptive content area, as with `sidePanel`:
   * `<main>` and the dock each follow the column's width in their tokens and
   * `content-md:` / `content-lg:` classes, and `useContentBreakpoint()` answers
   * from it on both. Pass `null` to keep that (and the slot) while drawing
   * nothing, e.g. behind a paywall; `undefined` removes it. Either way the page
   * stays mounted. Optional; without it the layout is unchanged.
   */
  composerDock?: ReactNode;
  /**
   * A layer over the page that ends at the `composerDock`'s top edge — the
   * conversation sheet that rises from the composer over the page (a scrim over
   * the page, the thread above the composer). The layer spans the page column,
   * takes no pointer events itself (what the host draws in it opts in with
   * `pointer-events-auto`) and is the positioning box for it: anchor the sheet to
   * its bottom. It follows the dock's height as the composer grows. It is a
   * content area like the dock, so `content-md:` / `content-lg:` and
   * `useContentBreakpoint()` answer from the column's width. Above the page's own
   * layers (sticky bars, the `contentCorner`), under in-layout drawers and modals.
   * Only with a `composerDock`; omitted, `null` or `false` draws nothing and the
   * page is unchanged.
   */
  composerSheet?: ReactNode;
  /**
   * The `composerDock` lies over the bottom of the page instead of taking its height:
   * the page scrolls on under it (`<main>` is padded by the dock's height, so its end
   * still clears it) and fades out to fully transparent over the dock's height (the
   * shared preview fade, `previewFadeMask`), seen either side of the composer. Where the
   * dock is transparent the page takes the pointer and the wheel; the host makes its own
   * content take them back (`pointer-events-auto`). Off: the dock is a band of its own
   * under the page.
   *
   * `<main>` carries the floating dock's height as `--composer-dock-inset` (`0px`
   * otherwise), for a page that fills `<main>`'s height and runs on under the dock
   * rather than ending above it: it grows by the inset and gives it back as a negative
   * margin (`h-[calc(100%+var(--composer-dock-inset,0px))]
   * -mb-[var(--composer-dock-inset,0px)]`), and pads its own scroll areas' ends by it.
   */
  composerDockFloats?: boolean;
  /**
   * Paints the page column — the page and the `composerDock` under it — as one
   * surface: that surface's ground and the accent corner glow, so a chat page's
   * background runs under the composer to the bottom of the window (`'mingo'`,
   * with the dock's `EmbeddableChat` portalling its thread into the page). Takes
   * effect on a column with a dock or a `contentCorner`. Omitted: the column is
   * transparent, as before.
   */
  pageSurface?: 'mingo';
  /**
   * The desktop `AppHeader`. `false` drops it from md up — the sidebar and the
   * page start at the top of the window — and keeps the phone top bar (burger,
   * logo, action cells) below md. Decided in CSS, so the first paint is right
   * at every width. Default `true`.
   *
   * Without the header the notifications bell has no place of its own: render
   * a `NotificationsBellButton variant="floating"` in `contentCorner`. The
   * `NotificationDrawer` this layout mounts follows the `NotificationsProvider`,
   * not the header.
   */
  desktopHeader?: boolean;
  /**
   * Controls pinned to the top-right corner of the page column (the
   * notifications bell when `desktopHeader` is off). Floats over the page at
   * the header's layer and does not scroll with it; in-layout drawers cover it.
   * From md up only — below md it is not displayed, as the phone top bar
   * carries those controls. Leave room for it in the page's title row.
   * Optional; without it the layout is unchanged.
   */
  contentCorner?: ReactNode;
  /**
   * Controlled phone burger menu (below md). With it the host owns whether the
   * menu is open — e.g. a top-bar cell that opens it on its chat history, or a
   * navigation started from one of its slots that has to close it. Omitted:
   * the layout keeps its own state, as before.
   */
  mobileMenuOpen?: boolean;
  /**
   * Every open / close the layout asks for, controlled or not: the burger
   * toggle, a nav entry clicked in the menu, an in-layout drawer opening over
   * it, and — when `sidebarConfig.currentPath` is set — any change of that
   * location while the menu is open (so a navigation started anywhere, a slot
   * included, closes it). A host opening it through `mobileMenuOpen` also
   * closes any open in-layout drawer, as the toggle does.
   */
  onMobileMenuOpenChange?: (open: boolean) => void;
  /**
   * A chat column beside the page (`AppLayoutWorkArea`): the page column and it
   * share the row, side by side or one at a time (`workAreaMode`), a divider
   * between them. With it `<main>` is a content area, as with `sidePanel`. Keep
   * it present for the whole session (pass the same element tree): a slot that
   * comes and goes changes the elements above the page, and React remounts it.
   * `null` keeps the work area with no chat column (the page alone), for a host
   * that may add one once it knows (a flag still loading): the page does not
   * remount when the column arrives. Optional; without it the layout is unchanged.
   */
  chatColumn?: ReactNode;
  /** Which work-area columns show (`chatColumn` only). Default `'page'`. */
  workAreaMode?: AppLayoutWorkAreaMode;
  /** `localStorage` key for the divider position (`chatColumn` only). */
  workAreaStorageKey?: string;
  /** How far the divider may squeeze a column below its min width (`AppLayoutWorkArea` `squeezeFloor`). */
  workAreaSqueezeFloor?: number;
  /** The columns actually on screen, whenever they change (`AppLayoutWorkArea` `onShownModeChange`). */
  onWorkAreaShownModeChange?: (shown: AppLayoutWorkAreaMode) => void;
  /**
   * A bar at the top of the page column, over `<main>` and outside its scroll (e.g. an
   * `AppColumnHeader` with the page's title and the work area's layout buttons). Keep it
   * present for the whole session, like `chatColumn`; `null` draws nothing. Optional;
   * without it the layout is unchanged.
   */
  pageHeader?: ReactNode;
  /**
   * A second navigation sidebar on the window's right edge (`side: 'right'` is
   * forced), e.g. the navigation while `sidebarConfig` holds the chat list. Not in
   * the phone burger menu, which draws `sidebarConfig`. Optional.
   */
  endSidebarConfig?: NavigationSidebarConfig;
  /**
   * Animate the sidebars' width on collapse / expand (300ms, the rows' curve) even
   * where the page column is a content area. Off by default there: each frame of
   * the transition re-evaluates the page's `content-*` container queries. The
   * three-column shell turns it on — its centre keeps at least 800px, so the page
   * rarely crosses a content breakpoint mid-toggle.
   */
  animateSidebars?: boolean;
  /**
   * What the phone burger menu draws (below md). Default `sidebarConfig`. A layout whose
   * `sidebarConfig` is not the navigation (the three-column shell's chat list, with the
   * navigation in `endSidebarConfig`) hands the menu a config that has both.
   */
  mobileMenuConfig?: NavigationSidebarConfig;
  /**
   * A phone panel from the left, below the top bar, the burger menu's twin for other content (the three-column
   * shell's chat list): `MobileSidePanel`, 320px, the whole width under 400px, closing on the scrim, Escape and a
   * swipe left. The host owns `open` and closes it in `onClose`. Phone only; omitted, nothing is drawn.
   */
  mobileStartPanel?: { open: boolean; onClose: () => void; label: string; content: ReactNode };
}

/** The floating dock's height on `<main>`, for a page that runs on under it (`composerDockFloats`). */
const COMPOSER_DOCK_INSET_VAR = '--composer-dock-inset';

/**
 * The column's clipping boxes stop clipping while a page holds `WORK_AREA_RAISE_ATTRIBUTE` (a `fixed inset-0`
 * overlay in document fullscreen, such as a remote screen). WebKit (Safari, and the desktop app's WKWebView)
 * composites that overlay clipped to the nearest box with `overflow` other than `visible`, though a fixed
 * element escapes it by spec and its clicks do: the window showed the banner and both sidebars over the
 * overlay, none of them clickable. Chrome draws it whole. Literal for Tailwind: keyed on the same attribute.
 */
const RAISED_PAGE_UNCLIPS = 'has-[[data-work-area-raise]]:overflow-visible';

export function AppLayout({
  children,
  sidebarConfig,
  headerProps,
  mainClassName,
  className,
  mobileBurgerMenuProps,
  disabled = false,
  drawer,
  topBar,
  sidePanel,
  composerDock,
  composerSheet,
  composerDockFloats = false,
  pageSurface,
  desktopHeader = true,
  contentCorner,
  mobileMenuOpen: mobileMenuOpenProp,
  onMobileMenuOpenChange,
  chatColumn,
  workAreaMode = 'page',
  workAreaStorageKey,
  workAreaSqueezeFloor,
  onWorkAreaShownModeChange,
  pageHeader,
  endSidebarConfig,
  animateSidebars = false,
  mobileMenuConfig,
  mobileStartPanel,
}: AppLayoutProps) {
  const menuControlled = mobileMenuOpenProp !== undefined;
  const [uncontrolledMenuOpen, setUncontrolledMenuOpen] = useState(false);
  const mobileMenuOpen = menuControlled ? mobileMenuOpenProp : uncontrolledMenuOpen;
  const [drawerContainer, setDrawerContainer] = useState<HTMLDivElement | null>(null);
  const [mainElement, setMainElement] = useState<HTMLElement | null>(null);
  const [contentWidth, setContentWidth] = useState<number | null>(null);
  const [dockElement, setDockElement] = useState<HTMLDivElement | null>(null);
  const [dockHeight, setDockHeight] = useState(0);

  const hasSidePanel = sidePanel !== undefined;
  const hasChatColumn = chatColumn !== undefined;
  const hasDock = composerDock !== undefined;
  const dockFloats = hasDock && composerDockFloats;
  // A page's window-pinned action bar (`PageActions` below md) lies over the page's end
  // as well, over the dock where there is one: the page runs on by its height too.
  const actionBarHeight = useMobileActionBarHeight();
  const bottomInset = (dockFloats ? dockHeight : 0) + actionBarHeight;
  const hasCorner = contentCorner !== undefined;
  // The page column lays out by its own width: something narrows it (the
  // panel, the chat column) or shares it with the page (the dock).
  const adaptive = hasSidePanel || hasChatColumn || hasDock;
  // The column needs a box of its own only to stack the dock under <main> and
  // to anchor the corner; otherwise it is `contents` and <main> stays the row's
  // flex item exactly as before.
  const hasPageHeader = pageHeader !== undefined;
  const columnIsBox = hasDock || hasCorner || hasPageHeader;
  const sidePanelState = useAppLayoutSidePanel(sidePanel, drawerContainer);

  useIsomorphicLayoutEffect(() => {
    if (!adaptive || !mainElement) return undefined;
    // Every reader asks for a step (`useContentBreakpoint`, `useContentXlUp`), so
    // only a crossing re-renders the layout: kept at the old width, the state bails out.
    // Per pixel, the uncompiled layout and every breakpoint consumer re-rendered on
    // each frame of a sidebar toggle, a window drag or a side-panel resize.
    const update = () => {
      const width = mainElement.clientWidth;
      setContentWidth(previous =>
        previous !== null && contentStepFor(previous) === contentStepFor(width) ? previous : width,
      );
    };
    update();
    const observer = new ResizeObserver(update);
    // Its border box: `<main>`'s padding follows the floating dock, set inside the dock's own
    // observer (below), and a content box changed there would be a second notification at the
    // same depth in one delivery ("ResizeObserver loop completed with undelivered notifications").
    observer.observe(mainElement, { box: 'border-box' });
    return () => observer.disconnect();
  }, [adaptive, mainElement]);
  const contentAreaWidth = adaptive ? contentWidth : null;

  // The sheet layer ends where the dock begins, and the dock grows with the
  // composer (a longer draft, a staged attachment): follow its height. The page
  // reads it too (`ComposerDockHeightContext`): a phone's bottom action bar
  // (`PageActions`) is pinned to the window and would cover the composer.
  const hasSheet = hasDock && composerSheet != null && composerSheet !== false;
  useIsomorphicLayoutEffect(() => {
    if (!hasDock || !dockElement) return undefined;
    let last = dockElement.offsetHeight;
    setDockHeight(last);
    // A new height lands in the frame the dock changed in. An update set from an observer
    // renders after that frame is painted, so for one frame the page kept the old inset and
    // a page centred above the dock (Start Work) moved when it caught up (CU-17tkuw6633f).
    // Rendered synchronously here, before paint; an unchanged height renders nothing.
    const observer = new ResizeObserver(() => {
      const height = dockElement.offsetHeight;
      if (height === last) return;
      last = height;
      flushSync(() => setDockHeight(height));
    });
    // Its border box, what `offsetHeight` reads: a padding or border change is a new height too.
    observer.observe(dockElement, { box: 'border-box' });
    return () => observer.disconnect();
  }, [hasDock, dockElement]);

  // With a side panel the header's Mingo button only exists while the panel
  // cannot dock: it opens the panel over the content and closes it again.
  const resolvedHeaderProps =
    sidePanelState === null
      ? headerProps
      : {
          ...headerProps,
          showMingoAI: !sidePanelState.canDock,
          onMingoAI: sidePanelState.toggle,
          isMingoAIActive: sidePanelState.isOpen,
          mingoAICloseWhenActive: true,
        };
  const contentCovered = sidePanelState?.coversContent === true;
  const contentOverlapped = sidePanelState?.overlapsContent === true;

  // Mirrors `mobileMenuOpen` (and the host's control of it) so the callbacks
  // below can stay identity-stable. Refreshed after every commit rather than in
  // the render body: the readers are clicks and effects, always past a commit.
  const mobileMenuOpenRef = useRef(mobileMenuOpen);
  const menuControlledRef = useRef(menuControlled);
  const onMobileMenuOpenChangeRef = useRef(onMobileMenuOpenChange);
  useEffect(() => {
    mobileMenuOpenRef.current = mobileMenuOpen;
    menuControlledRef.current = menuControlled;
    onMobileMenuOpenChangeRef.current = onMobileMenuOpenChange;
  });

  // Every open / close goes through here: the layout's own state when it owns
  // it, and the host hears of each actual change either way.
  const setMobileMenuOpen = useCallback((next: boolean) => {
    if (!menuControlledRef.current) setUncontrolledMenuOpen(next);
    if (next !== mobileMenuOpenRef.current) onMobileMenuOpenChangeRef.current?.(next);
  }, []);

  const drawerHandlesRef = useRef(new Set<AppLayoutDrawerHandle>());

  const handleToggleMobileMenu = useCallback(() => {
    const opening = !mobileMenuOpenRef.current;
    // Opening the menu closes any open in-layout drawer — otherwise the menu
    // would open invisibly underneath it (the drawer renders above the menu).
    if (opening) {
      for (const handle of drawerHandlesRef.current) handle.close();
    }
    setMobileMenuOpen(opening);
  }, [setMobileMenuOpen]);

  const handleCloseMobileMenu = useCallback(() => {
    setMobileMenuOpen(false);
  }, [setMobileMenuOpen]);

  // A host that opens the menu itself gets what the toggle does: no in-layout
  // drawer left open over it. Before paint, so the two never show together.
  const menuWasOpenRef = useRef(mobileMenuOpen);
  useIsomorphicLayoutEffect(() => {
    const opened = mobileMenuOpen && !menuWasOpenRef.current;
    menuWasOpenRef.current = mobileMenuOpen;
    if (opened && menuControlled) {
      for (const handle of drawerHandlesRef.current) handle.close();
    }
  }, [mobileMenuOpen, menuControlled]);

  // A navigation closes the menu wherever it started — a nav entry already
  // does, a slot (the chat history, an account item) cannot tell the menu.
  // Only a CHANGE of the location counts, and only with one to watch.
  const currentPath = sidebarConfig.currentPath;
  const menuPathRef = useRef(currentPath);
  useEffect(() => {
    if (menuPathRef.current === currentPath) return;
    menuPathRef.current = currentPath;
    if (mobileMenuOpenRef.current) setMobileMenuOpen(false);
  }, [currentPath, setMobileMenuOpen]);

  const drawerCoordination = useMemo<AppLayoutDrawerCoordination>(
    () => ({
      notifyDrawerDidOpen: self => {
        setMobileMenuOpen(false);
        // Only one in-layout panel may be open at a time — each dims the main
        // area, so stacking them reads as broken.
        for (const handle of drawerHandlesRef.current) {
          if (handle !== self) handle.close();
        }
      },
      registerDrawer: handle => {
        drawerHandlesRef.current.add(handle);
        return () => drawerHandlesRef.current.delete(handle);
      },
    }),
    [setMobileMenuOpen],
  );

  // The page column: `<main>` and what stacks on it (the corner, the sheet, the dock).
  const pageColumn = (
    <>
      {/* The page column. One element tree whatever the slots: a
      slot that comes or goes (the side panel on every cold load
      with Mingo v2, the dock behind the paywall) must not change
      the element types above the page, or React remounts it. */}
      <div
        data-surface={columnIsBox ? pageSurface : undefined}
        className={
          columnIsBox
            ? cn(
                'relative flex min-h-0 min-w-0 flex-1 flex-col',
                pageSurface && 'ods-glow-accent-corner bg-ods-bg',
                contentCovered && 'hidden',
                contentOverlapped && 'isolate',
              )
            : 'contents'
        }
      >
        {hasCorner && (
          // z-40: the layer of the sticky header it stands in for —
          // over the page's own layers, under in-layout drawers.
          // Desktop only: the phone top bar holds these controls.
          <div className="absolute right-[var(--spacing-system-mf)] top-[var(--spacing-system-mf)] z-40 hidden items-center gap-[var(--spacing-system-xsf)] md:flex">
            {contentCorner}
          </div>
        )}
        {/* Over <main>, outside its scroll; its own token scope (it is chrome). */}
        {hasPageHeader && pageHeader}
        {/* `hidden` while the panel covers the area: the page stays
        mounted, it just takes no room. */}
        <main
          ref={setMainElement}
          className={cn(
            adaptive ? 'ods-content-area min-w-0 flex-1 overflow-y-auto' : 'flex-1 overflow-y-auto',
            // A squeezed page column (`AppLayoutWorkArea` `squeezeFloor`): the page keeps the
            // column's min width and scrolls sideways here, under the page header, with the
            // vertical scrollbar still on screen. Its blocks sit in the content scope (`contents`).
            hasChatColumn &&
              'group-data-[squeezed]/work-area-page:overflow-x-auto [&>div>*]:group-data-[squeezed]/work-area-page:min-w-[var(--work-area-min-width)]',
            contentCovered && 'hidden',
            // While the panel is drawn over the page, keep the page's own
            // z-indexed layers (sticky headers, fixed bars) under it.
            contentOverlapped && 'isolate',
            mainClassName,
          )}
          // The page column's sideways scroller while it is squeezed: the work area reads how
          // far it is scrolled to shade the side of the page that is out of view.
          data-work-area-scroller={hasChatColumn ? '' : undefined}
          // A floating dock and a page's action bar lie over the page's end: the
          // page runs on by their height, so its last line clears them. The dock's
          // share is a variable too, for a page that runs on under it, and the
          // page fades out to transparent under the dock (the mask stays with
          // `<main>`'s box while its content scrolls).
          style={
            bottomInset > 0 || dockFloats
              ? ({
                  paddingBottom: bottomInset,
                  [COMPOSER_DOCK_INSET_VAR]: `${dockFloats ? dockHeight : 0}px`,
                  ...(dockFloats && dockHeight > 0 ? previewFadeMask(`calc(100% - ${dockHeight}px)`) : {}),
                } as CSSProperties)
              : undefined
          }
        >
          <ContentAreaWidthContext.Provider value={contentAreaWidth}>
            <ComposerDockHeightContext.Provider value={hasDock ? dockHeight : 0}>
              {/* `display: contents` either way; it carries the content
              tokens only inside an adaptive area. */}
              <div className={adaptive ? 'ods-content-scope' : 'contents'}>{children}</div>
            </ComposerDockHeightContext.Provider>
          </ContentAreaWidthContext.Provider>
        </main>
        {hasSheet && (
          // Over the page down to the dock's top edge. z-40: the
          // layer of the corner and the page's own sticky bars' top —
          // in-layout drawers (45) and modals still cover it.
          <div
            data-composer-sheet-layer=""
            className="ods-content-area pointer-events-none absolute inset-x-0 top-0 z-40"
            style={{ bottom: dockHeight }}
          >
            <ContentAreaWidthContext.Provider value={contentAreaWidth}>
              {/* The sheet's scrim runs on under the dock, by its height. */}
              <ComposerDockHeightContext.Provider value={dockHeight}>
                <div className="ods-content-scope">{composerSheet}</div>
              </ComposerDockHeightContext.Provider>
            </ContentAreaWidthContext.Provider>
          </div>
        )}
        {hasDock && (
          // Its own container + token scope: a container query cannot
          // reach from <main> to a sibling. Same column width. With a
          // sheet it rises over the sheet's scrim, which runs on under it.
          <div
            ref={setDockElement}
            className={cn(
              'ods-content-area shrink-0',
              hasSheet && 'relative z-40',
              // Over the page's end; the page keeps the pointer where the dock
              // is transparent.
              dockFloats && 'pointer-events-none absolute inset-x-0 bottom-0 z-40',
            )}
          >
            <ContentAreaWidthContext.Provider value={contentAreaWidth}>
              <div className="ods-content-scope">{composerDock}</div>
            </ContentAreaWidthContext.Provider>
          </div>
        )}
      </div>
    </>
  );

  return (
    <AppLayoutDrawerContainerContext.Provider value={drawerContainer}>
      <AppLayoutDrawerCoordinationContext.Provider value={drawerCoordination}>
        <div className={cn('flex h-screen flex-col bg-ods-bg', className)}>
          {/* Full-width top banner above sidebar + header (optional) */}
          {topBar}
          {/* Sidebar + header + main occupy the remaining height below the banner.
            `relative` so the tablet sidebar (position:absolute) anchors to this
            row — below the topBar — instead of the viewport. */}
          <div className="relative flex min-h-0 flex-1">
            <NavigationSidebar
              config={sidebarConfig}
              disabled={disabled}
              pushOnTablet={hasSidePanel}
              animateWidth={animateSidebars || !adaptive}
            />
            {/* Mobile Burger Menu - opens below header */}
            <MobileBurgerMenu
              {...mobileBurgerMenuProps}
              isOpen={mobileMenuOpen}
              onClose={handleCloseMobileMenu}
              config={mobileMenuConfig ?? sidebarConfig}
              disabled={disabled}
            />
            {mobileStartPanel && (
              <MobileSidePanel
                open={mobileStartPanel.open}
                onClose={mobileStartPanel.onClose}
                label={mobileStartPanel.label}
              >
                {mobileStartPanel.content}
              </MobileSidePanel>
            )}

            {/* Main Content Area. `overflow-clip`, not `overflow-hidden`: a hidden box is still a scroll container, and
                Next's scroll to a new page segment (`scrollIntoView`) scrolled it, sliding the column headers out of
                view until the next layout. A clipped box cannot be scrolled. It is no scroll container, so the flex
                item's minimum size is restated (`min-h-0 min-w-0`) as overflow-hidden gave it. */}
            <div className={cn('flex min-h-0 min-w-0 flex-1 flex-col overflow-clip', RAISED_PAGE_UNCLIPS)}>
              <AppHeader
                {...resolvedHeaderProps}
                className={
                  desktopHeader ? resolvedHeaderProps.className : cn(resolvedHeaderProps.className, 'md:hidden')
                }
                isMobileMenuOpen={mobileMenuOpen}
                onToggleMobileMenu={handleToggleMobileMenu}
                disabled={disabled}
              />
              <NotificationDrawer showClose={!desktopHeader} />

              {/* Main + AppLayoutDrawer portal target. `relative` so the drawer
              can absolutely position within just this area (not over
              header/sidebar); `overflow-clip` clips the drawer's slide-in
              animation visually AND contains layout overflow so it doesn't
              propagate up to <html>. Clip, not hidden: a hidden box can still be
              scrolled by script, and the scroll Next runs to a new page segment
              moved this one by the column headers' height (both headers slid
              out of view for a moment on every navigation from a scrolled page). */}
              <div
                ref={setDrawerContainer}
                className={cn(
                  'relative flex min-h-0 min-w-0 flex-1 overflow-clip',
                  RAISED_PAGE_UNCLIPS,
                  sidePanel ? 'flex-row' : 'flex-col',
                )}
              >
                {hasChatColumn ? (
                  <AppLayoutWorkArea
                    mode={workAreaMode}
                    chat={chatColumn}
                    page={pageColumn}
                    storageKey={workAreaStorageKey}
                    squeezeFloor={workAreaSqueezeFloor}
                    onShownModeChange={onWorkAreaShownModeChange}
                  />
                ) : (
                  pageColumn
                )}
                {sidePanel && sidePanelState && <AppLayoutSidePanel config={sidePanel} state={sidePanelState} />}
                {/* `drawer` slot — rendered here so it sits inside the
                AppLayoutDrawerContainerContext and can portal into this exact
                container. Mount location is irrelevant for visual placement
                (Radix Portal handles that), but keeping it close to the target
                makes the React tree match the visual nesting. */}
                {drawer}
              </div>
            </div>
            {endSidebarConfig && (
              <NavigationSidebar
                config={{ ...endSidebarConfig, side: 'right' }}
                disabled={disabled}
                pushOnTablet={hasSidePanel}
                animateWidth={animateSidebars || !adaptive}
              />
            )}
          </div>
        </div>
      </AppLayoutDrawerCoordinationContext.Provider>
    </AppLayoutDrawerContainerContext.Provider>
  );
}
