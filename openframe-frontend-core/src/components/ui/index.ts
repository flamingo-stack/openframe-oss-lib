'use client';

// UI Components exports
export * from './allowed-domains-input';
export * from './announcement-bar-view';
export * from './autocomplete';
export * from './timezone-select';
export * from './button';
export * from './card';
export * from './checkbox';
export * from './checkbox-block';
export * from './checkbox-with-description';
export * from './date-picker';
export * from './duration-input';
export * from './field';
export * from './field-wrapper';
export * from './field-value-skeleton';
export * from './form';
export * from './honeypot-field';
export * from './info-hint';
export * from './json-detail-list';
export * from './info-card';
export * from './info-row';
export * from './info-section';
export * from './input';
export * from './input-trigger';
export * from './interactive-card';
export * from './label';
export * from './media-type-selector';
export * from './no-data';
export * from './page-loader';
export * from './progress-bar';
export * from './radio-group';
export * from './scroll-fade';
export * from './edge-fade-mask';
export * from './match-highlight';
export * from './key-hints';
export * from './select';
export * from './switch';
export * from './switch-block';
export * from './tag-select-dropdown';
export * from './tags-input';
export * from './tags-manager';
export * from './textarea';
export { ChipTextarea, type ChipTextareaProps, type ChipTextareaRef, type TextChip } from './chip-textarea';
// Layout components
export * from './alert-dialog';
export * from './aspect-ratio';
export * from './dialog';
export * from './image-gallery-modal';
export type { ImageGallerySlot } from './gallery-image';
export * from './modal';
export * from './modal-v2';
export * from './modal-guarded-close';
export * from './admin-form-drawer';
export * from './admin-form-modal';
export * from './separator';
export * from './sheet';
export * from './drawer';
export * from './tabs';
// Navigation components
export * from './accordion';
export * from './breadcrumb';
export * from './dropdown-menu';
export * from './menubar';
export * from './navigation-menu';
export * from './crossfade-panels';
export * from './tab-content';
export * from './tab-navigation';
export { type TabAutoAdvance, verticalTabId } from './vertical-tab-list';
// Feedback components
export * from './alert';
export * from './badge';
export * from './ai-generated-badge';
export * from './fade-preview';
export * from './layout-hold';
export * from './skeleton-surface';
export * from './input-styles';
export * from './loading-scope';
export * from './progress';
export * from './release-changelog-section';
export * from './stacked-rows-panel';
export * from './slack-channel-chip';
export * from './status-badge';
export * from './palette-badge';
export * from './department-badge';
export * from './store-badges';
export * from './mobile-app-qr';
export * from './status-indicator';
export * from './toaster';
// TODO: Add other UI components as they are moved to ui-kit
export * from './hover-dropdown';
// Chat components
export * from '../chat';
export * from '../layout/back-button';
export * from '../layout/list-page-layout';
export * from '../layout/page-container';
export * from '../layout/page-heading';
export * from '../layout/page-title-header';
export * from '../layout/page-section';
export * from '../layout/page-layout';
export * from '../layout/article-detail-layout';
export * from '../layout/site-frame';
export { ToggleGroup, ToggleGroupItem } from '../toggle-group';
export * from './action-requirement';
export * from './actions-menu';
export * from './actions-menu-on-demand';
export * from './actions-menu-trigger';
export * from './benefit-card';
export * from './brand-association-card';
export * from './brand-association-grid';
export * from './bullet-list';
export * from './step-arrow-button';
export * from './chevron-button';
export * from './circular-progress';
export {
  CheckIcon,
  CheckCircleIcon as LucideCheckCircleIcon,
  XIcon as LucideXIcon,
  MinusIcon,
  XCircleIcon,
} from './custom-icons';
export * from './dashboard-info-card';
export * from './info-card-row';
export * from './device-card';
export * from './device-card-compact';
export * from './entity-image';
export * from './data-attribution';
export * from './live-data-attribution';
export * from './live-dot';
export * from './sources-row';
// The sources `DataSyncLine` / `DataSyncIcon` take, beside them, so a page draws a source's name and mark from one import.
export * from '../../types/data-sync';
export * from './download-button';
export * from './join-community-button';
export * from './compliance-badge';
export * from './feature-card';
export * from './feature-list';
export { FloatingTooltip } from './floating-tooltip';
export {
  Trendline,
  TrendHistory,
  TREND_TONES,
  formatTrendChange,
  trendlinePoints,
  trendBars,
  trendTone,
  trendToneClass,
  type TrendTone,
  type TrendlineProps,
  type TrendHistoryProps,
  type TrendHistoryColumn,
} from './trendline';
export { SourceTooltip, type SourceTooltipProps, type SourceRef } from './source-tooltip';
export { TruncateText, type TruncateTextProps } from './truncate-text';
export * from './highlight-card';
export * from './icons-block';
export * from './filter-modal';
export * from './dropdown-button';
export * from './more-actions-menu';
export * from './organization-card';
export * from './page-actions';
export * from './mobile-action-bar';
export * from './service-card';
export * from './slider';
export * from './avatar-stack';
export * from './people-cell';
export * from './deleted-user-avatar';
export * from './square-avatar';
export * from './timeline';
export * from './by-flamingo';
export * from './typography';
// THE sizes of the library's components (avatars, icons, tiles, media, text rows).
export * from '../../styles/component-sizes';
export * from '../../styles/image-sizes';
export * from './tab-selector';
export * from './tag';
export * from './title-content-block';
export * from './toggle';
export * from './tooltip';
export * from './touch-friendly-tooltip';
export * from './error-state';
export * from './content-loader';

// Query Report Table (dynamic columns for osquery results)
export {
  QueryReportTable,
  QueryReportTableHeader,
  QueryReportTableRow,
  deriveColumns,
  exportToCSV,
} from './query-report-table';

export type {
  QueryReportTableProps,
  QueryReportTableHeaderProps,
  QueryReportTableRowProps,
  QueryResultRow,
} from './query-report-table';

// Pagination components
export { CursorPagination, CursorPaginationSimple, cursorPaginationText } from './cursor-pagination';
export type { CursorPaginationProps } from './cursor-pagination';
export {
  DEFAULT_PAGE_SIZE_OPTIONS,
  isFirstPagerPage,
  TABLE_PAGINATION_PENDING,
  TablePagination,
} from './table-pagination';
export type { TablePagerState, TablePaginationProps, TablePaginationRowsPerPage } from './table-pagination';
export {
  AUTO_REFRESH_OFF,
  AutoRefreshControl,
  DEFAULT_AUTO_REFRESH_OPTIONS,
  autoRefreshIntervalMs,
} from './auto-refresh-control';
export type { AutoRefreshControlProps, AutoRefreshOption } from './auto-refresh-control';

// DataTable (headless, TanStack Table-based): the lib's one table.
export * from './data-table';

// Password input (show/hide toggle)
export * from './password-input';

// Phone input
export * from './phone-input';

// Search
export * from './search-input';
export * from './filter-checkbox-item';
export * from './filter-list';
export * from './hidden-tags-popup';
export * from './tag-search-input';
export * from './tag-key-value-filter';

// Markdown Editor (MDEditor-based)
export * from './markdown-editor';
export * from './markdown-link-command';

// File Upload
export * from './file-upload';
export * from './image-uploader';

// Ticket components
export * from './ticket-status-tag';
export * from './ticket-status-config-row';
export * from './color-swatch';
export * from './color-preset-select';
export * from './searchable-select';
export * from './test-run';
export * from './assignee-dropdown';
export * from './ticket-info-section';
export * from './take-over-ticket-modal';
export * from './reopen-ticket-modal';
export * from './reopen-ticket-request-modal';
export * from './ticket-detail-section';
export * from './ticket-attachments-list';
export * from './ticket-note-card';
export * from './ticket-notes-section';
export * from './marquee-wall';
export * from './photo-wall';
export * from './markdown';
export * from './filter-pill';
export * from './filter-pill-row';

// Viewport-gated mounting for heavy previews (players, large images)
export { LazyMount, type LazyMountProps } from './lazy-mount';

// Product-demo stage primitives (marketing pages): window + phone chrome, the
// incident feed, the swipe carousel and the sticky call-to-action bar.
export * from './app-window-frame';
export * from './product-screen-frame';
export * from './phone-frame';
export * from './notification-stack';
export * from './numbered-step';
export * from './strip-card';
export * from './benefit-list';
export * from './leader-row';
export * from './device-wallpaper';
export * from './analyzing-state';
export * from './incident-feed';
export * from './status-line';
export * from './snap-carousel';
export * from './sticky-action-bar';
export * from './super-user-banner-view';
export { RequiredMark } from './required-mark';
export { IconTile } from './icon-tile';
export { PolicyLink } from './policy-link';
export type { DateRange } from 'react-day-picker';
export { TitleBlock, TITLE_BLOCK_MIN_HEIGHT } from '../layout/title-block';
export { PageTitle } from '../layout/page-picture';
export type { TitleBlockProps } from '../layout/title-block';
export type { SortableColumn, SortConfig, SortDirection } from './sort-column-item';
export {
  ORGANIZATION_CARD_RADIUS_CLASS,
  ORGANIZATION_CARD_LAYOUT_CLASS,
  ORGANIZATION_CARD_SURFACE_CLASS,
  ORGANIZATION_CARD_HEADER_CLASS,
  ORGANIZATION_CARD_TEXT_CLASS,
  ORGANIZATION_CARD_DESCRIPTION_CLASS,
  ORGANIZATION_CARD_FOOTER_CLASS,
  ORGANIZATION_CARD_STATS_CLASS,
  ORGANIZATION_CARD_STAT_CLASS,
} from './organization-card';
