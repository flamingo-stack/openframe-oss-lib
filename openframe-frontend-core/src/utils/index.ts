// Utils exports - client-side only
export { cn } from './cn';
// Platform→domain SSOT lives in `../platform-domains` (single definition). Re-exported
// here so existing `/utils` callers keep working; the new resolver/helpers
// (getPlatformByHostname/hostOf/expandWwwApex/…) are exposed via the `/platform-domains`
// subpath ONLY (one import surface for the new API).
export {
  getPlatformUrl,
  getPlatformProductionUrl,
  getAllPlatformBaseDomains,
  getDeploymentUrl,
  getRequestOrigin,
  isLocalUrl,
  resolveRedirectTarget,
} from '../platform-domains';
// Number / currency / byte / date formatters live in `./format` (single
// source of truth). Re-exported here so existing callers that pull from
// the barrel keep working without changing imports.
export { formatDate, formatNumber, formatPrice, formatBytes, formatUrlForDisplay, lowerFirst } from './format';
export * from './ai-providers';
export * from './model-token-rates';
export { TRIAL_TERMS, trialLabels, trialLengthLabel } from './trial';
export {
  VENDOR_CLASSIFICATION_COPY,
  vendorClassificationCopy,
  vendorClassificationGroup,
  compareVendorClassifications,
  isOpenFrameClassification,
  type VendorClassificationValue,
  type VendorClassificationGroup,
  type VendorClassificationCopy,
  type VendorClassificationIconConfig,
} from './vendor-classification';
// SVG path constants — re-exported here (server-safe) because icons-v2 has "use client"
export { PLAY_ICON_PATH } from '../components/icons-v2-generated/media-playback/play-icon';
export {
  getCurrentPlatform,
  getPlatformConfig,
  usePlatformColors,
  switchPlatformTheme,
  getSemanticColor,
  type ColorCategory,
  HEX_PATTERN,
  getReadableTextColor,
  hexToRgb,
  rgbToHex,
  deriveHoverColor,
  deriveActiveColor,
} from './ods-color-utils';
export { getPlatformAccentColor } from './platform-identity';
export {
  errorMessage,
  delay,
  generateRandomString,
  truncateString,
  deepClone,
  getSlackCommunityJoinUrl,
  serializeJsonLd,
  clamp,
  pick,
  NO_CLIENT_CACHE,
} from './common';
export { escapeRegExp } from './escape-regexp';
export { isOwnClick } from './own-click';
// SEO title length budget — server-safe constant (SSOT). Consumed by the hub
// (prompt guidance + DB check value) and by SEOEditorPreview (input maxLength).
export { SEO_TITLE_MAX_LENGTH } from './seo-title';
export { SEO_DESCRIPTION_MAX_LENGTH } from './seo-description';

// Brand silhouette SVG registry (CSS mask-image tinting) — centralized so
// consumers (e.g. company-hub deck) don't ship their own copies of the marks.
export * from './brand-marks';
export * from './design-doc-readiness';
export * from './clickup-drop-down';
export * from './platform-config';
export * from './os-platforms';
export * from './access-code-client';
// Validation utilities
export * from './validation-utils';
// Note: format and date-utils are imported via cn.ts to avoid duplicates
// AI confidence utilities
export * from './confidence-helpers';
// Release date formatting utilities
export * from './date-formatters';
// Product-release card helpers (lifted from the hub so every embedder gets the
// rich card metadata): badge-color mapping + cover-image fallback resolution.
export * from './release-badge';
export * from './release-cover';
// OG-placeholder fallback image — the lib-owned DEFAULT URL builder (replaces
// the old per-embedder `ChatRuntime.resolvePlaceholderUrl` callback). Driven by
// the runtime's base API URL; embedders override via `endpoints.ogPlaceholderUrl`.
export * from './og-placeholder';
// Dev-center URL param keys — the ONE source for the `?search=` / `?status=` / … keys the
// chrome registry writes and the list views read; re-exported so embedders (and the hub's
// dev-section-url helper) build deep-links with the same keys instead of a bare literal.
export {
  DEV_SECTION_PARAM_KEYS,
  devSectionAnchorId,
  type DevSectionAnchorKind,
  TICKET_OPEN_PARAM,
  buildTicketOpenHref,
} from './dev-sections/dev-section-param-keys';
// Icons by name, for `@flamingo-stack/openframe-frontend-core/utils` callers (hub admin distribution-channel screens).
// What a name draws is decided in components/chat/utils/icon-refs; icon-registry draws it.
export { getDynamicIcon, type DynamicIconSize, getIconComponent } from '../components/chat/utils/icon-registry';
export { ICON_REGISTRY, normalizeIconKey } from '../components/chat/utils/icon-refs';
export { getPlatformIconComponent as getPlatformLogo } from './platform-config';
// Tool type utilities
export * from './tool-utils';
// Shell type utilities
export * from './shell-utils';
// Video-bite element identity (id stamping + the ONE matching predicate) —
// isomorphic; used by the admin bites editor AND the hub's Mux sweep/writers.
export * from './video-bite-id';
export * from './youtube-poster';
// OS type utilities
export * from './os-utils';
export * from './visitor-os';
// Also exported via the granular subpath `./utils/mobile-app` (server and Edge consumers).
export * from './mobile-app';
// Phone utilities
export * from './country-phone-utils';
export * from './compliance-standards';
// Generic domain detection
export * from './generic-domain-utils';

// Color analysis (canvas-based image color extraction)
export * from './color-analysis';
export * from './count-of';
export * from './campaign-url';
export * from './mailto';
export * from './openframe-app-link';
export * from './query-string';

// Announcement dismissal store (cookie SSOT; server-safe name/match helpers)
export * from './announcement-storage';
// Which surfaces (browser, desktop app, phone app) an announcement is shown on
export * from './announcement-surface';
// cookie id-match dismissal store (walkthrough video widget)
export * from './dismiss-cookie';
export * from './after-page-load';
export * from './dismissal-storage';
// walkthrough deep-link query param (widget default + host URL minters)
export * from './walkthrough-deep-link';

// Image-proxy URL builder (pure, runtime-configurable)
export {
  type GetProxiedImageUrlOptions,
  getProxiedImageUrl,
  urlPathLooksLikeSvg,
  shouldProxyImage,
  generateImageSizes,
  skipsImageOptimizer,
} from './image-proxy';

// Number / byte / duration / time / UTC date / initials / metric /
// trend / range / text helpers — single canonical home for every
// generic formatter consumed across the lib AND the hub. Hub keeps
// only vendor-specific helpers (formatClassification / formatPricingModel
// in `lib/utils/vendor-text.ts`).
export {
  formatLargeNumber,
  formatAbbreviatedNumber,
  nameInitials,
  personFirstName,
  personInitials,
  singleInitial,
  formatDurationMMSS,
  formatDurationCompact,
  formatTimeWithTimezone,
  formatDateWithTimezone,
  formatDateTimeYmd,
  VIEWER_TIMEZONE,
  viewerLocale,
  formatWebinarTimeMeta,
  formatProgramDate,
  formatProgramDateRange,
  formatProgramTimeRange,
  type ZonedDateStyle,
  formatDurationFromRange,
  isOrderedRange,
  type FormatDateUTCOptions,
  formatDateUTC,
  formatEntryMonthUTC,
  formatCurrency,
  formatPercent,
  formatWholeDollars,
  formatLegalDate,
  formatBytesShort,
  formatFileSize,
  formatDateTimeAt,
  formatDurationFromMs,
  type MetricFormat,
  type TrendPolarity,
  formatCompactMetric,
  getTrendColors,
  formatDateRange,
  formatDuration,
  formatUnderscoreText,
  titleCaseFromSlug,
  stripHtml,
  formatBioText,
  formatClassification,
  formatPricingModel,
} from './format';

// Date / time helpers (relative, absolute, range checks, UTC timestamp)
export {
  formatRelativeTime,
  formatAbsoluteDate,
  formatDateTime,
  getDetailedTimeDifference,
  getDetailedTimeDifferenceFrom,
  isToday,
  isWithinMinutes,
  createUTCTimestamp,
  formatTicketRelativeTime,
  formatTicketFullTimestamp,
} from './date-utils';

// Chat source-icons + labels (server-safe — lives here in src/utils/
// instead of src/components/chat/utils/ so server-side hub callers like
// doc-chat-utils can use them without tripping the 'use client' boundary)
export { SOURCE_ICON_NAMES, getSourceIconName, SOURCE_LABELS_BY_TABLE, getSourceLabel } from './source-icons';
// Grouped source chips: the one rule, for the hub (server) and the chat strip (client) alike.
export {
  DOC_TABLE_TYPES,
  groupsByTable,
  recordCountLabel,
  groupSourcesByTable,
  formatCitationIndices,
  type SourceGroup,
  type SourceRow,
} from './source-grouping';

// Embed-surface auth — generic across chat AND ticket center (and any
// future embedded React component that needs to identify as the proxied
// customer). The bearer is a PLATFORM API KEY (minted in the hub's
// /admin/api-keys; the old shared CHAT_PROXY_SECRET env is removed
// hub-side). Wire headers / storage key are unchanged (`X-Chat-*`,
// `chat.proxy-auth.v1`) — those are server / deployment contracts. The
// CLIENT-side rename frees non-chat surfaces from importing a
// chat-prefixed symbol; the old chat-prefixed aliases are DELETED —
// these Embed* exports are the only names.
export { embedAuthedFetch, setEmbedAuthAdapter, type EmbedAuthAdapter } from './embed-authed-fetch';
// THE common SSE client (fetch-based, standard `event:`/`data:` frames,
// silence-based liveness, never-terminating capped backoff). Consumed by
// the lib's `TicketLiveProvider` AND the hub's workflow/invocation stream
// hooks — the hub's old EventSource-based `sse-client.ts` was deleted in
// favor of this. Streams that END (terminal events) must `close()` from
// their event handler, or the never-terminating reconnect re-opens them.
export {
  createSseSubscription,
  type SseSubscription,
  type SseSubscriptionOptions,
  type SseTransportStatus,
} from './sse-subscription';
export {
  type EmbedProxyAuth,
  type EmbedProxyOptionalField,
  EMBED_PROXY_OPTIONAL_HEADERS,
  getEmbedProxyAuth,
  setEmbedProxyAuth,
  clearEmbedProxyAuth,
  getPersistedProxyEmail,
  applyProxyAuth,
} from './embed-proxy-auth-storage';

// Pure text/wire helpers that originated under components/chat/utils/
// but are needed by SERVER-SIDE hub callers (doc-chat-utils,
// hubspot-files-utils, rag-mappers). Re-exporting through utils/ keeps
// them out of the 'use client' bundle. The chat-side re-export chain
// stays intact for client consumers via components/chat barrel.
export {
  escapeMarkdownInline,
  CHAT_ATTACHMENT_VIEW_URL_PREFIX_REGEX_ESCAPED,
} from '../components/chat/utils/chat-attachment-markdown';
export {
  AUTO_CONTINUATION_DIRECTIVE_PREFIX,
  buildAutoContinuationDirective,
  type BuildAutoContinuationOptions,
} from '../components/chat/utils/auto-continuation-directive';
export { SCROLL_ANCHOR_WIRE_KEY } from '../components/chat/utils/scroll-anchor';
export { SCROLL_ANCHOR, type ScrollAnchor } from '../components/chat/types/message.types';
export {
  type WireCommandOverride,
  parseWireCommandOverride,
  sanitizeTitleForChat,
  formatSingularLookupInvocation,
  type CommandOverride,
  extractEntityIdFilter,
  buildDiscussAddendum,
} from '../components/chat/utils/slash-dispatch-utils';
export { DISPLAY_ACTION_ID, shownArgument } from '../components/chat/utils/command-argument';

// ClickUp taxonomy constants + label resolver — server-safe so the
// delivery aggregator + sync engine can read CUSTOM_ITEM_ID.BUG/.REQUEST
// without going through the 'use client' chat barrel (which erases the
// values to undefined when imported from server code).
export { CUSTOM_ITEM_ID, getTaskTypeLabel } from '../components/chat/utils/clickup-task-type-utils';

// Status color scheme + clickup URL helpers (pure, server-safe)
export { type ColorScheme, getStatusColorScheme } from '../components/chat/utils/agent-status-message';
export { clickupTaskUrl } from '../components/chat/utils/external-app-urls';

// Cross-origin URL detection (pure — used by server-side rag-mappers
// + content-url-builder for cross-origin same-tab decisions)
export { isCrossOriginUrl } from '../components/chat/utils/is-cross-origin-url';

// React-version-aware `fetchpriority` prop builder — spread into `<img>`
// / `<iframe>` so the rendered DOM attribute is correct under React 18
// (lowercase) AND React 19 (camelCase) without console warnings.
export { fetchPriorityProp, type FetchPriorityValue } from './fetch-priority';

// Dev-center section registry (Roadmap / Delivery / Releases / Onboarding) —
// server-safe (no JSX, no contexts/* imports); imported by route-page
// `metadata` exports + the shared `<DevSectionView>` chrome.
export * from './dev-sections';

// Canonical "smooth scroll element into view with sticky-chrome
// offset" helper. Single source of truth across the lib + hub for
// pre-computed-target scrolling — see `scroll-into-view.ts` for the
// rationale (TL;DR: window.scrollTo({top, behavior:'smooth'}) with a
// pre-computed pixel value avoids the mid-animation jitter that
// `element.scrollIntoView()` produces when layout shifts during the
// scroll).
export { openInNewTab } from './open-in-new-tab';
export { type ScrollElementIntoViewOptions, scrollElementIntoView } from './scroll-into-view';

// Same-page hash navigation — owns pushState + synthetic hashchange +
// anchoring-proof scroll. Pair of `scrollElementIntoView`. Used by the
// `useNavigateViaRuntime` + chat-runtime `navigate`, AND by every
// embeddable surface that drives state off the URL hash.
export {
  ACTIVE_ANCHOR_ATTRIBUTE,
  isScrollSyncedHash,
  LOCATION_HASH_SYNC_EVENT,
  navigateSamePageHash,
  normalizeHashFragment,
  replaceLocationHash,
  STICKY_HEADER_OFFSET_PX,
  HUB_HEADER_OFFSET_PX,
  type NavigateSamePageHashOptions,
} from './same-page-hash-nav';

// GitHub-compatible anchor resolution. Doc TOCs are authored against
// GitHub's slugger (`## 📚 Table of Contents` → `#-table-of-contents`)
// while our heading ids trim the emoji's leftover hyphen — this bridges
// that without changing the id shape the "On this page" rail and every
// shared URL already depend on. Consumers resolving a hash want
// `getHashTargetElement` (above), which applies this as its last pass.
export { findAnchorElementByNormalizedId, normalizeAnchorId } from './anchor-id';

// Shared list-API URL builder — the single source for the per-type chat
// entity-card fetch shapes. The hub's 12 RAG mapper `listApi` closures
// delegate here (byte-parity test guards the migration); embedders wire
// `endpoints.buildListUrl = (t, ids) => buildListUrl(t, ids, '/content')`.
// Pure + server-safe (the hub imports it server-side from this barrel).
export { buildListUrl, canonicalContentRefType } from './list-url';

// FAQ anchor SSOTs — section (`faq-<slug>`) AND item (`faq-item-<id>`)
// formats plus the parser, all rendered by `FaqSection`/`FaqAccordion`
// and recognised by the hub's RAG mapper. One algo per kind, one parser,
// zero drift across page + chat + future consumers.
export { faqSectionSlug, faqItemAnchor, parseFaqHash } from './faq-anchor';
export type { FaqHashTarget } from './faq-anchor';
export {
  deepestTopic,
  isPagePathTopic,
  normalizeTopic,
  pageAddressFor,
  pageTopicFor,
  type PageTopicOptions,
  sectionTopicFor,
  splitTopic,
  topicCandidates,
  topicMatchesPath,
} from './page-topics';

// Content-ref group registry (labels/order/layout per rail type) + list-API
// response normalizers + the shared suggestion-fetch URL composer — all
// pure + server-safe; the hub re-exports these from its config/util shims.
export {
  CONTENT_REF_GROUPS,
  GROUP_PAGE_SIZE,
  getContentRefLabel,
  getContentRefLabelOrTitleCase,
  orderContentRefTypes,
  type ContentRefGroupConfig,
  type ContentRefLayout,
  type ContentRefGridSize,
} from './content-ref-groups';
export { extractItems, extractItemId, extractCardItems } from './extract-items';
export { FullscreenSwitchController, type FullscreenSwitchOptions } from './fullscreen-switch';
export { buildSuggestionUrl, type SuggestionUrlOptions } from './suggestion-url';

// The one embedder composer for the `runtime.composeContentUrl` seam: the host's own page for a record it has one
// for, the server's address for every other. Pure + server-safe.
export {
  makeEmbedderComposeContentUrl,
  type EmbedderContentRoutes,
  buildDefaultHref,
  type ComposeContentUrl,
  type ComposedContentUrl,
} from './content-href';

// Invisible bot-protection signals (honeypot + timing) — pure + server-safe so
// the hub's per-route `verifyHuman` gate imports the SAME `evaluateHumanitySignals`
// decision fn the lib forms feed. Also exported via the granular subpath
// `./utils/humanity-signals` for server-only consumers.
export * from './humanity-signals';

// Form rescue rules (allowlist, exclusions, caps, lifecycle) — pure + server-safe
// so the host's draft endpoint re-applies the same filter the browser hook runs.
// Also exported via the granular subpath `./utils/form-rescue`.
export * from './form-rescue';
// Also exported via the granular subpath `./utils/comment-limits` (server code reads the limits without the barrel).
export * from './comment-limits';
export * from './legal-documents';
export { sharedPageHref, SHARED_PAGE_PATHS, type SharedPageRoutes } from './shared-pages';

// Doc-source viewer utilities (path parsing, tree building, section extraction,
// embed-URL conversion) — single home for all doc-viewer pure helpers across
// hub + lib consumers (knowledge-base, data-room, and future sources).
export * from './doc-path-utils';
export * from './doc-page-title';
export * from './doc-tree-nav';
export * from './tree-builder';
export * from './markdown-heading-id';
export * from './markdown-link';
export * from './markdown-section-extractor';
export * from './markdown-to-plain';
export * from './embed-url-converters';

// HubSpot meeting-link naming convention — the executable SSOT (parser,
// validator, label + name-split helpers, MAX_MONTH_OFFSET). Pure + server-safe.
export * from './hubspot-meetings-convention';
export * from './hubspot-collected-forms';
export * from './page-header-constants';
export * from './first-touch-attribution';

// Media type SSOT — `media_type` discriminator predicates (leaf, zero imports)
export * from './media-type';

// ── JSX-free leaves (each also has its own `exports` subpath, so hub scripts
// and `server-only` modules can import them without pulling in React) ────────
// Platform identity + brand SSOT (strings, stems, brand record, surface).
export * from './platform-identity';
// URL parameter schema engine (the int grammar, page limits, parse/serialize).
export * from './search-params';
// ODS spacing tokens + the Tailwind-step conversion table.
export * from './ods-spacing';
// CSV quoting + formula neutralization.
export * from './csv';
// Social platform vocabulary, host table, link type, picker.
export * from './social-platforms';
// The ODS badge palette a row whose colour is data picks from (departments).
export { BADGE_PALETTE, isBadgePaletteKey, pickBadgePaletteColor, type BadgePaletteKey } from './badge-palette';

// "Which instant does a program render, in which zone, and does it have a
// clock" — THE resolver every webinar/event/podcast surface reads, in this
// package and in the hub. Exported because the hub re-derived it by hand while
// it was package-private, and the copies drifted.
export {
  programDateInstant,
  programMetaFormatters,
  programMetaLine,
  eventAudience,
  programStr,
  webinarTiming,
} from './program-instant';
// The concrete renderer bundle, so every surface in BOTH repos builds its meta
// line from one set rather than mirroring the triple.
export { PROGRAM_META_RENDERERS } from './program-meta-renderers';
export type { ProgramDateFields, ProgramInstant, ProgramMetaRenderers } from './program-instant';

// Footer copyright line (one owner; never a double period after "Inc.").
export { copyrightLine } from './copyright-line';
export * from './path-pattern';
export * from './random-id';
export * from './demo-clock';
// THE motion vocabulary (easings, durations, stagger, idle drift).
export * from './motion';
// The clock of a scripted scene with overlapping beats (pausable schedule + one registry of element animations).
export * from './motion-timeline';
export * from './identity-tint';
export { createFenceTracker, isBlankLine } from './markdown-fences';
export type { FenceTracker, FenceLineRole } from './markdown-fences';

// The work area's chat-column share before paint: server-safe, for a host's root-layout seed script.
export { WORK_AREA_SHARE_CSS_VAR, workAreaShareSeedScript } from './work-area-share';

// A security story's words, classes and addresses (its shape is types/security-story), server-safe.
// THE clipboard writer: every copy goes through it (or `useCopyToClipboard` on top of it).
export * from './clipboard';
export * from './fix-disruption-copy';
export * from './security-story-copy';
export * from './security-story-cve-copy';
export * from './security-story-url';
export * from './tag-filter-url';
