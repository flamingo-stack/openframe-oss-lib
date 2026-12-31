'use client';

// Navigation component exports
// Site navigation: one data model (`SiteNav`), rendered by the header, its
// menu panels, the mobile sheet and the footer.
export { SiteHeader } from './site-header';
export type { SiteHeaderProps } from './site-header';
export { NavPanel, isMegaMenu } from './nav-panel';
export type { NavPanelProps } from './nav-panel';
export { NavItemRow } from './nav-item-row';
export type { NavItemRowProps, NavItemRowVariant } from './nav-item-row';
export type { AskAiOpenDetail } from './mingo-ai-button';
export { MingoAiButton, openAskAi } from './mingo-ai-button';
export { ASK_AI_OPEN_EVENT, ASK_AI_OPEN_WITH_REF_EVENT } from '../chat/utils/ask-ai-events';
export type { MingoAiButtonProps } from './mingo-ai-button';
export { MobileNavSheet } from './mobile-nav-sheet';
export { siteNavHasMobileMenus } from './site-nav-mobile-menus';
export { MOBILE_NAV_SHEET_ID } from './mobile-nav-sheet-id';
export type { MobileNavSheetProps } from './mobile-nav-sheet';
export type { MobileNavAccount } from './mobile-nav-account-group';
export { SiteFooter } from './site-footer';
export type { SiteFooterProps } from './site-footer';
export { defaultRenderSiteNavLink, navLinkLabel } from './site-nav-link';
export type { SiteNavLinkRenderer } from './site-nav-link';

export { SlidingSidebar } from './sliding-sidebar';
export type { SlidingSidebarProps } from './sliding-sidebar';

export { SideMenu } from './side-menu';
export type { SideMenuAction, SideMenuProps } from './side-menu';
export { StickySectionNav, useSectionNavigation } from './sticky-section-nav';
export type { StickyNavSection } from './sticky-section-nav';
// THE page's sticky section bar (tabs under the site header) and the anchor offsets that go with it.
export {
  PAGE_ANCHOR_GAP_PX,
  PAGE_ANCHOR_SCOPE_CLASS,
  PAGE_ANCHOR_SCROLL_MARGIN_CLASS,
  PageSectionBar,
  SECTION_BAR_HEIGHT_PX,
} from './page-section-bar';
export type { PageSectionBarProps } from './page-section-bar';
// The scroll spy behind a section nav that keeps the URL on the section being
// read (`syncHash`, two levels of anchors): the docs and trust-center spy.
export { useScrollSpy } from '../docs/use-scroll-spy';
export type { UseScrollSpyOptions } from '../docs/use-scroll-spy';

export {
  NAVIGATION_SIDEBAR_END_WIDTH_VAR,
  NAVIGATION_SIDEBAR_WIDTH_VAR,
  NavigationSidebar,
} from './navigation-sidebar';
export type { NavigationSidebarProps } from './navigation-sidebar';
export { NavigationSidebarActionRow } from './navigation-sidebar-grouped';
export type { NavigationSidebarActionRowProps } from './navigation-sidebar-grouped';
export { resolveNavigationActive } from './navigation-sidebar-match';
export type { NavigationActiveState, ResolveNavigationActiveOptions } from './navigation-sidebar-match';
export { AccountPopover } from './account-popover';
export type { AccountPopoverProps } from './account-popover';
export type { AccountPopoverDivider, AccountPopoverEntry, AccountPopoverItem } from './account-menu-items';
export { AccountMenu } from './account-menu';
export type { AccountMenuProps } from './account-menu';
export { AccountAvatarButton } from './account-avatar-button';
export type { AccountAvatarButtonProps } from './account-avatar-button';

export { AppHeader } from './app-header';
export type { AppHeaderProps, HeaderLoadingCell } from './app-header';
export type { AppHeaderCell } from './app-header';
export { NotificationsBellButton } from './notifications-bell-button';
export type { NotificationsBellButtonProps } from './notifications-bell-button';

export { AppLayout } from './app-layout';
export { useAppLayoutDrawerContainer } from './app-layout-context';
export type { AppLayoutProps } from './app-layout';
export type {
  AppLayoutSidePanelConfig,
  AppLayoutSidePanelMode,
  AppLayoutSidePanelRenderState,
} from './app-layout-side-panel';
export { SIDE_PANEL_FRAME_WIDTH } from './app-layout-side-panel';
export {
  AppLayoutWorkArea,
  useWorkAreaColumn,
  WORK_AREA_MIN_COLUMN_WIDTH,
  WORK_AREA_RAISE_ATTRIBUTE,
  WorkAreaColumnContext,
} from './app-layout-work-area';
export { WORK_AREA_SHARE_CSS_VAR, workAreaShareSeedScript } from '../../utils/work-area-share';
export type { AppLayoutWorkAreaMode, AppLayoutWorkAreaProps, WorkAreaColumnState } from './app-layout-work-area';
export { AppColumnHeader } from './app-column-header';
export type {
  AppColumnHeaderButtons,
  AppColumnHeaderCrumbs,
  AppColumnHeaderLayoutAction,
  AppColumnHeaderProps,
} from './app-column-header';
export { PageTrailSlot, useColumnCrumbs, useColumnParents, useHandPageTrail } from '../layout/page-trail-slot';
export { PageTrailSlotReset } from '../layout/page-trail-slot-reset';
export type { ColumnCrumbs, ColumnSection, HandedPage } from '../layout/page-trail-slot';
// The breadcrumbs, their shrinking ladder (CU-17tkuw6dnq7) and what a click on a level does (CU-17tkuw6hyv9).
export { isBelowTopLevel, PAGE_BREADCRUMB_SEPARATOR, PageBreadcrumbs } from './page-breadcrumbs';
export type { PageBreadcrumbParent, PageBreadcrumbsProps } from './page-breadcrumbs';
export { crumbClick, stepsBackToCrumb } from './crumb-click';
export type { CrumbClickOptions, LeavePage } from './crumb-click';
// Leaving a page that is done with: Cancel, a save, a deleted record.
export { leavePage, useLeavePage } from './leave-page';
export type { LeavePageOptions } from './leave-page';
export { CRUMB_ELLIPSIS, CRUMB_LADDER, CRUMB_LAST_STEP_SUFFIX, fitBreadcrumbs } from './fit-breadcrumbs';
export type { BreadcrumbFit, CrumbFit, FitBreadcrumbsInput, TextMeasurer } from './fit-breadcrumbs';

export {
  AppLayoutDrawer,
  AppLayoutDrawerTrigger,
  AppLayoutDrawerClose,
  AppLayoutDrawerContent,
  AppLayoutDrawerHeader,
  AppLayoutDrawerTitle,
  AppLayoutDrawerDescription,
  AppLayoutDrawerBody,
  AppLayoutDrawerFooter,
} from './app-layout-drawer';
export type { AppLayoutDrawerContentProps } from './app-layout-drawer';

export { MobileBurgerMenu } from './mobile-burger-menu';
export type { MobileBurgerMenuProps } from './mobile-burger-menu';
export { MOBILE_SIDE_PANEL_SWIPE_CLOSE_PX, MobileSidePanel } from './mobile-side-panel';
export type { MobileSidePanelProps } from './mobile-side-panel';

export { HeaderButton } from './header-button';
export type { HeaderButtonProps } from './header-button';
export { UnreadDot, UnreadCountBadge } from './unread-dot';
export type { UnreadDotProps, UnreadCountBadgeProps } from './unread-dot';
export { CountPill } from './count-pill';
export type { CountPillProps } from './count-pill';
export { UnreadNotificationsIndicator, unreadNotificationsLabel } from './unread-notifications-indicator';
export type { UnreadNotificationsIndicatorProps } from './unread-notifications-indicator';
export { NavigationItemBadge } from './navigation-item-badge';
export type { NavigationItemBadgeProps } from './navigation-item-badge';
export { TicketAlertsButton } from './ticket-alerts-button';
export type { TicketAlertsButtonProps } from './ticket-alerts-button';

export { ThemeToggleButton } from './theme-toggle-button';
export { ThemeToggleRow } from './theme-toggle-row';
export type { ThemeSwitchProps } from './use-theme-switch';
export { useThemeAccountItem } from './use-theme-account-item';

export { TopNavigation } from './top-navigation';
export type { TopNavigationProps, TopNavigationCenterBreakpoint } from './top-navigation';

export { HeaderMingoButton } from './header-mingo-button';
export type { HeaderMingoButtonProps } from './header-mingo-button';

export { HeaderGlobalSearch } from './header-global-search';
export type { HeaderGlobalSearchProps } from './header-global-search';

export { HeaderOrganizationFilter } from './header-organization-filter';
export type { HeaderOrganizationFilterOrganization, HeaderOrganizationFilterProps } from './header-organization-filter';

// Multi-level navigation — sidebar + mobile dropdown for the doc-viewer
// (DocViewer / DocSourceViewer) and any other tree-shaped navigation surface.
export { MultiLevelNavigation, MobileNavigationDropdown } from './multi-level-navigation';
export type { NavigationNode } from './multi-level-navigation';

// Re-export types from navigation types
export type {
  NavFeature,
  NavGroup,
  NavLink,
  NavMenu,
  NavigationItem,
  NavigationSidebarConfig,
  NavigationSidebarItem,
  NavigationSidebarLocation,
  NavigationSidebarMatch,
  NavigationSidebarMatchRule,
  NavigationSidebarSlot,
  NavigationSidebarSlotState,
  SiteNav,
  SiteNavPrimaryCta,
  SlidingSidebarConfig,
  UnifiedSidebarUser,
} from '../../types/navigation';
