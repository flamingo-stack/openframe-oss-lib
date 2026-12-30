'use client';

// Components exports
export * from './chat';
export * from './docs';
export * from './embeds';
export * from './features';
export * from './navigation';
export * from './platform';
export * from './ui';

// Individual component exports
export * from './announcement-bar';
export * from './hover-card';
export * from './categories-cart';
export * from './category-card';
export * from './comment-card';
export * from './comment-composer';
export * from './body-markdown';
export * from './comment-thread';
export * from './content-loading-container';
export * from './empty-state';
export * from './list-empty-state';
export * from './faq-accordion';
// FaqSection sub-folder. Also exposed via the "./components/faq" subpath export
// in package.json — that subpath is ALSO `"use client"` (tsup banner), so it
// avoids dragging the rest of this root barrel but is NOT server-safe.
//
// Server Components that need the pure-fn JSON-LD builder MUST import from the
// dedicated server-safe subpath "./components/faq/json-ld" (built without the
// client banner under the server/universal block of tsup.config.ts).
export * from './faq';
export * from './related-content';
export * from './filter-chip';
export * from './unified-filter-logic';
export * from './unified-pagination';
export * from './hero-image-uploader';
export * from './image-cropper';
export * from './media-carousel';
// Explicit re-export disambiguates the star-export collision with the
// features barrel's gallery-manager MediaItem: from THIS barrel, `MediaItem`
// is the carousel item shape (the lib-wide SSOT the hub re-types against);
// the gallery-manager shape stays reachable via `./components/features`.
export type { MediaItem } from '../utils/media-carousel-utils-stub';
export * from './metric-value';
export * from './msp-display';
export * from './open-source-features';
export * from './pagination';
export * from './persistent-filter-controls';
export * from './persistent-pagination';
export * from './pricing-display';
export * from './agent-identity';
export * from './agent-mark';
export * from './mingo-link';
export * from './open-in-app-link';
export * from './page-topic-label';
export * from './results-count';
export * from './selection-source-badge';
export * from './social-icon-row';
export * from './user-display';
export * from './vendor-display-button';
export * from './vendor-icon';
export * from './vendor-tag';
export * from './why-it-matters';
export * from './yes-no-display';
// Removed duplicate PageContainer export - already exported from './ui/page-container'
export * from './made-with-love';

// Loading components
export * from './loading';

// Auth-related exports
export * from './auth-stub';

// Date/Time components
export * from './date-time-picker';

// Chat components
export * from './chat';

// Onboarding components
export * from './shared/onboarding';

// Search bar: the one search dropdown used by the data-room
// sidebar AND the onboarding-guide catalog. Pure presentation; hosts
// own the `useRecordSearch` hook and pass results in as props.
export * from './shared/record-search';
export * from './shared/list-search';

// Product Release components
export * from './shared/product-release';
export * from './shared/fix-disruption';
export * from './shared/security-story';
export * from './shared/urgency';

// Dev-center shared components (Roadmap / Delivery / DevSectionView chrome)
export * from './shared/dev-section';
export * from './shared/roadmap';
export * from './shared/delivery';

// Legal-document shared component (privacy policy, terms of service)
export * from './shared/legal-document';

// Author byline card (end-of-article author description) — embeddable via
// embed-shims + optional-runtime avatar proxying; hosts pass their own
// fallbackBio copy (the hub uses defaultAuthorFallbackBio()).
export { ArticleAuthorByline, type ArticleAuthorBylineProps } from './shared/article-author-byline';

// Read-only media gallery strip (horizontal scroll; images → lightbox, clips →
// inline Video). Single source of truth for the detail-page media gallery —
// used by product-release + What I Shipped detail pages.
export {
  MediaGalleryStrip,
  MEDIA_GALLERY_STRIP_SKELETON_COUNT,
  type MediaGalleryStripItem,
  type MediaGalleryStripProps,
} from './shared/media-gallery-strip';

// Author detail-page body (identity + socials + bio + expertise, rail as
// children) — the one implementation behind /authors/[slug] and embedded
// author pages.
export { AuthorDetailView, type AuthorDetailViewProps } from './authors/author-detail-view';
export { EntityList, type EntityListProps } from './entity-list/entity-list';

// Priority UI components that exist in main components directory
// Note: These are re-exported from ./ui already, no need to duplicate

export { EntityIcon, type EntityIconValue } from './icon-display';
// An icon stated as DATA (its name, and a mark's own colours) and loaded when it is drawn: what a table keyed by a
// string (a platform, a provider, a job) holds in place of imported icon components.
export { NamedIcon, PlatformMark, type IconRef } from './chat/utils/icon-loading';
export { AGENT_IDENTITIES_API_PATH } from '../hooks/use-agent-identities';
export type { AgentIdentityIcon, AgentIdentityIcons } from '../hooks/use-agent-identities';
export type { SocialIconLink } from '../utils/social-platforms';
