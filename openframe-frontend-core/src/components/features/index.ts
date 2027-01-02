'use client';

// Feature Components exports
export { DynamicThemeProvider, useDynamicTheme } from '../providers/dynamic-theme-provider';
// Canonical ODS theme system — thin wrapper over `next-themes`
// (manual light/dark, default dark, no-flash handled by next-themes).
// The switch itself is `ThemeToggleButton` (components/navigation); a control
// with another shape is built on `useThemeToggle()`.
export {
  ThemeProvider,
  useTheme,
  useThemeToggle,
  THEME_STORAGE_KEY,
  DEFAULT_THEME,
  type Theme,
  type ThemeProviderProps,
  type UseThemeToggleResult,
} from '../providers/theme-provider';
export { THEME_ATTRIBUTE } from '../../utils/theme-attribute';
export * from './array-entry-manager';
export * from './auth';
export * from './auth-providers-list';
export * from './changelog-manager';
export * from './changelog-sections-manager';
export * from './clickup-tasks-manager';
export * from './command-box';
export * from './entity-tag-badges';
export * from './error-boundary';
export * from './figma-prototype-viewer';
export * from './filters-dropdown';
export * from './github-releases-manager';
export * from './knowledge-base-links-manager';
export * from './loading-provider';
export * from './media-gallery-manager';
export * from './model-token-rates';
export * from './more-about-button';
export * from './os-type-badge';
export * from './os-type-badge-group';
export * from './parallax-image-showcase';
export * from './paths-display';
export * from './platform-badge';
export * from './platform-filter';
export * from './provider-button';
export * from './push-button-selector';
export * from './section-selector';
export * from './select-button';
export * from './seo-editor-preview';
export * from './share-bar';
export * from './link-share-preview';
export * from './social-links-manager';
export * from './start-with-openframe-button';
export * from './status-filter-component';
export * from './tags-selector';
export * from './warning-block';
// Unified video primitives — single source of truth across all platforms.
// `<Video>` replaces the deleted `<VideoPlayer>` + `<YouTubeEmbed>` pair;
// `<CardsStrip>` is THE horizontal card-strip engine (render-prop mode for
// bites, organic `children` mode for any card component);
// `<EntityVideoSection>` + `<VideoBitesStrip>` are the public detail-page
// wrappers (`<VideoBitesDisplay>` is a deprecated shim over the strip);
// `video-ratio-tabs` keeps the aspect-ratio primitives (tabs/grid = admin-only);
// `video-bites-shared` is the SERVER-SAFE leaf (also its own published subpath).
export * from './cards-strip';
export * from './video';
export * from './video-center-badge';
export * from './video-ratio-tabs';
export * from './video-bites-shared';
export * from './video-bites-strip';
export * from './video-bites-display';
export * from './card-hit-layer';
export * from './video-hover-preview';
export * from './entity-video-section';
export * from './walkthrough-video';
export * from './use-walkthrough-video';
export * from './use-video-warmup';
export * from './captions-url';
export * from './use-captions';
export * from './video-source-selector';
export * from './transcript-summary-editor';
export * from './subtitles-editor';
export * from './highlight-video-section';
export * from './highlight-config-section';
export * from './entity-summary-editor';
export * from './transcribe-summarize-section';
export * from './video-clips-section';
export * from './highlight-generation-section';
export * from './highlight-video-preview';
export * from './transcribe-and-summarize-combined-section';
export * from './highlight-video-combined-section';
export * from './view-toggle';
// AI Enrich components
export * from './ai-enrich';
export * from './approval-level';
export * from './policy-configuration-panel';
export * from './policies';
// What a host's own grid table shares with the feature tables: the bare action button, the two-lines-on-one cell.
export * from './feature-table-grid-cells';
export * from './cloud-tenants';
export * from './waitlist-form';
export * from './notifications';
export * from './time-tracker';
export * from './remote-session';
export * from './board';
export * from './devices';
export * from './software';
export * from './logs';
export * from './scripts';
export * from './knowledge-base';
export * from './sortable-list';
export * from './ticket-status-config-list';

// A request and its outcome as two turns and a "your part" footer
export * from './conversation-card';

// The jobs a product does, one at a time with its real screen (marketing pages)
export * from './capability-explorer';
export { VIDEO_PLAYBACK_FAILED_EVENT } from './video-shared';
export type {
  VideoCaption,
  VideoFailureKind,
  VideoFailureReason,
  VideoLayout,
  VideoMutedFallbackState,
  VideoPlaybackFailureDetail,
  VideoPlayerHandle,
  VideoProps,
} from './video-shared';
export { MUX_STREAM_ORIGIN, MUX_IMAGE_ORIGIN } from './mux-origins';
