'use client';

/**
 * Lib-side entity-card dispatch — single switch over canonical chat cards.
 *
 * Lib-portable refactor of the hub's `components/shared/entity-card-dispatch.tsx`.
 * Drops the hub-only imports:
 *   - `useNavLinkViaRuntime`              → click routing flows through `<NavLinkAnchorViaRuntime>`
 *                                 (reads `useRequiredChatRuntime` internally) or
 *                                 the chat-runtime's `executeNavigation` helper.
 *   - `currentPlatform`         → runtime.source supplies the identifier.
 *   - `buildContentURL`         → URLs arrive pre-composed by the server's
 *                                 RAG mapper (`ref.url`); the card just renders.
 *   - `tableIdForDocumentType`  → only relevant for the hub-side ContentRef
 *                                 reverse-projection — not needed for chat
 *                                 inline cards.
 *   - hub `program-configs`     → host provides via `ChatCardRenderOptions.extras`.
 *   - `buildProductReleaseCardProps` → ditto, host provides via `extras`.
 *
 * Adding a new chat-inline card type:
 *   1. Implement the `size='sm'` branch + skeleton in `./<card>.tsx` (pure
 *      presentation, accepts `href` + `targetPlatform`).
 *   2. Add one entry to `CHAT_CARD_REGISTRY` below.
 *
 * Public entry points consumed by the chat shell:
 *   - `renderChatInlineEntityCard(ref, opts)` — top-level dispatch
 *     (block-card hoist for video refs, otherwise compact card).
 *   - `<ChatCardLoader />` — fetch + skeleton + render the compact card for
 *     fetch-mode entries.
 */

import type React from 'react';
import { type AnchorHTMLAttributes, type ReactNode, forwardRef } from 'react';
import { type ChatRuntime, useChatRuntime, useRequiredChatRuntime } from '../../../contexts/chat-runtime-context';
import Image from '../../../embed-shims/next-image';
import Link from '../../../embed-shims/next-link';
import { IMAGE_FIXED_PX } from '../../../styles/image-sizes';
import type { DesignDoc } from '../../../types/design-doc';
import type { DisruptionLevel } from '../../../types/fix-disruption';
import type { SecurityStoryUrgency } from '../../../types/security-story';
import {
  TRUST_CENTER_DOCUMENT_TYPE,
  TRUST_CENTER_TAGLINE,
  TRUST_CENTER_TITLE,
  trustFrameworkBadge,
  trustFrameworkMonitoringEntry,
  trustFrameworksSummary,
  type TrustCenterPublic,
  type TrustFrameworkMonitoringEntry,
} from '../../../types/trust-center';
import { blockedMediaUrl, isAppMediaUrl } from '../../../utils/app-origins';
import { formatDateShort } from '../../../utils/date-formatters';
import { designDocStatusDisplay, formatCompletionLabel } from '../../../utils/design-doc-readiness';
import { DISRUPTION_LABEL, DISRUPTION_LEVEL_LABELS } from '../../../utils/fix-disruption-copy';
import { formatDateUTC as formatDate } from '../../../utils/format';
import { markdownToPlainText } from '../../../utils/markdown-to-plain';
import { programMetaFormatters, programMetaLine } from '../../../utils/program-instant';
import { PROGRAM_META_RENDERERS } from '../../../utils/program-meta-renderers';
import { SECURITY_STORY_URGENCY_LABELS } from '../../../utils/security-story-copy';
import { defaultTableIdForDocumentType, getSourceLabel, SOURCE_ICON_NAMES } from '../../../utils/source-icons';
import { AgentMark } from '../../agent-mark';
import { EntityIcon } from '../../icon-display';
import { ArrowRightUpIcon } from '../../icons-v2-generated/arrows/arrow-right-up-icon';
import { ClickupLogoIcon } from '../../icons-v2-generated/brand-logos/clickup-logo-icon';
import { SlackLogoGreyIcon } from '../../icons-v2-generated/brand-logos/slack-logo-grey-icon';
import { PresentationBarIcon } from '../../icons-v2-generated/charts/presentation-bar-icon';
import { PresentationLineIcon } from '../../icons-v2-generated/charts/presentation-line-icon';
import { CodeIcon } from '../../icons-v2-generated/coding/code-icon';
import { CodingCommitIcon } from '../../icons-v2-generated/coding/coding-commit-icon';
import { CodingPullRequestIcon } from '../../icons-v2-generated/coding/coding-pull-request-icon';
import { CalendarIcon } from '../../icons-v2-generated/date-and-time/calendar-icon';
import { FileContentIcon } from '../../icons-v2-generated/documents/file-content-icon';
import { NewspaperIcon } from '../../icons-v2-generated/documents/newspaper-icon';
import { MicrophoneIcon } from '../../icons-v2-generated/household/microphone-icon';
import { AlertTriangleIcon } from '../../icons-v2-generated/interface/alert-triangle-icon';
import { Ellipsis01Icon } from '../../icons-v2-generated/interface/ellipsis-01-icon';
import { ExternalLinkIcon } from '../../icons-v2-generated/interface/external-link-icon';
import { EyeIcon } from '../../icons-v2-generated/interface/eye-icon';
import { CompassIcon } from '../../icons-v2-generated/map-and-travel/compass-icon';
import { MapIcon } from '../../icons-v2-generated/map-and-travel/map-icon';
import { ShieldCheckIcon } from '../../icons-v2-generated/security/shield-check-icon';
import { ShieldExclamationIcon } from '../../icons-v2-generated/security/shield-exclamation-icon';
import { Megaphone01Icon } from '../../icons-v2-generated/shopping/megaphone-01-icon';
import { TagIcon } from '../../icons-v2-generated/shopping/tag-icon';
import { CheckSquareIcon } from '../../icons-v2-generated/signs-and-symbols/check-square-icon';
import { QuestionCircleIcon } from '../../icons-v2-generated/signs-and-symbols/question-circle-icon';
import { TrophyIcon } from '../../icons-v2-generated/sport/trophy-icon';
import { Rocket02Icon } from '../../icons-v2-generated/vehicles-and-delivery/rocket-02-icon';
import { TruckFastIcon } from '../../icons-v2-generated/vehicles-and-delivery/truck-fast-icon';
import type { LoadedProductReleaseCardProps } from '../../shared/product-release/product-release-card';
import { ProductReleaseCard } from '../../shared/product-release/product-release-card';
import { ActionsMenuDropdown, type ActionsMenuGroup } from '../../ui/actions-menu';
import { Button } from '../../ui/button';
import { FloatingTooltip } from '../../ui/floating-tooltip';
import { useLoadingScope } from '../../ui/loading-scope';
import { ExternalMediaNotice } from '../../ui/markdown/external-media-notice';
import { useMediaOrigins } from '../../ui/markdown/use-media-origins';
import { tagVariantForBadgeColor } from '../../ui/tag';
import { Span } from '../../ui/typography';
import { VendorIcon } from '../../vendor-icon';
import { useChatPanel } from '../chat-panel-context';
import type { ChatRef } from '../chat-ref.types';
import { useChatCardItem } from '../hooks/use-chat-card-item';
import { InlineChip, type InlineChipAnchor } from '../inline-chip';
import { useMessageSourceOf } from '../message-citations';
import { MingoInfoCard, type MingoInfoCardStatus } from '../mingo-info-card';
import { NavLinkAnchorViaRuntime } from '../nav-link-anchor-via-runtime';
import {
  MessageRecordLinkProvider,
  type RecordActionHandlers,
  useInMessageRecordLink,
  useRecordActions,
} from '../record-actions';
import { type CardDiscussAction, SourceActionButton } from '../source-action-button';
import type { PrReviewState, GitHubActivityKind } from '../types/entities/github-activity';
import { formatInvestorUpdatePeriod } from '../types/entities/investor-update';
import type { BaseProgramItem, ProgramConfig } from '../types/entities/program-types';
import { getStatusColorScheme } from '../utils/agent-status-message';
import {
  readFetchedCardTitle,
  type RecordLinkTarget,
  recordLinkTargetOf,
  recordRowOf,
  resolveRecordDestination,
} from '../utils/card-destination';
import { sourceRowInputOf } from '../utils/cited-sources';
import { executeNavigation } from '../utils/execute-navigation';
import { buildAnchorProps, linkAddress, navLinkTarget, newTabAnchorAttrs } from '../utils/nav-anchor-props';
import { isRelativeHref } from '../utils/new-tab-rel';
import { resolveSourceIcon } from '../utils/source-row-cta';
import { BlockCard } from './block-card';
import { BlogCard } from './blog-card';
import { CaseStudyCard } from './case-study-card';
import {
  CHAT_CARD_DISCLOSURE,
  CHAT_CARD_DISCLOSURES,
  ChatCardDisclosureButton,
  type ChatCardDisclosureKind,
  ChatCardDisclosureRow,
  chatCardDisclosureOf,
  useChatCardDisclosure,
} from './chat-card-disclosure';
import { CustomerInterviewCard } from './customer-interview-card';
import { DeletedDataCard } from './deleted-data-card';
import { designDocMetaLine } from './design-doc-card';
import {
  parseGithubTitle,
  formatActivityId,
  kindLabel as githubKindLabel,
  reviewStateLabel,
} from './github-activity-card';
import { InvestorUpdateCard } from './investor-update-card';
import { OnboardingGuideCard } from './onboarding-guide-card';
import { defaultBuildProductReleaseCardProps } from './product-release-card-defaults';
import { ProgramCard } from './program-card';
import { RoadmapCard } from './roadmap-card';
import { TaskTypeIcon } from './task-type-icon';

// =============================================================================
// Public option / extras shape
// =============================================================================

/**
 * A hydrated entity row as returned by `useChatCardItem` (the per-type list /
 * `?ids=` card routes). Row shapes differ per document type, so this declares
 * every column the dispatch actually reads — all optional, since each card
 * wrapper touches only the subset its own type carries. Unknown extra columns
 * ride along untyped via the index signature (the row is passed whole to the
 * host's `buildProductReleaseCardProps` / `composeContentUrl` seams).
 */
export interface ChatCardItem {
  [key: string]: unknown;
  id?: string | number | null;
  title?: string | null;
  name?: string | null;
  summary?: string | null;
  description?: string | null;
  content?: string | null;
  url?: string | null;
  status?: string | null;
  /** Server-provided integration logo URL (ClickUp, …) on roadmap rows. */
  icon?: string | null;
  date?: string | null;
  version?: string | number | null;
  /** Blog rows: joined category records. */
  categories?: Array<{ name?: string | null } | null> | null;
  featured_image?: string | null;
  og_image_url?: string | null;
  /** Marketing-campaign rows. */
  goals?: unknown[] | null;
  start_date?: string | null;
  /** Case-study / customer-interview joins. */
  msp?: { name?: string | null } | null;
  user?: { full_name?: string | null } | null;
  video_summary?: string | null;
  /** Investor-update rows. */
  update_number?: string | number | null;
  strategic_update?: string | null;
  period_start?: string | null;
  period_end?: string | null;
  /** Program (podcast / webinar / event) rows. */
  cover_url?: string | null;
  duration_seconds?: number | null;
  location_name?: string | null;
  start_at?: string | null;
  end_at?: string | null;
  timezone?: string | null;
  /** Roadmap / task rows — ClickUp custom item type id. */
  customItemId?: number | null;
  /** ChatRef-shaped rows carry the SSOT video keys under `metadata`. */
  metadata?: Record<string, unknown> | null;
  /** Content rows carry the canonical video columns instead. */
  custom_video_url?: string | null;
  main_video_url?: string | null;
  main_video_thumbnail?: string | null;
  youtube_url?: string | null;
  testimonial_video_url?: string | null;
  highlight_video_url?: string | null;
  highlight_video_thumbnail?: string | null;
}

/**
 * A `ProgramConfig` for an unspecified program item shape.
 *
 * `ProgramConfig<T>` uses `T` only for `dateField: keyof T`, and neither the
 * dispatch nor the related-content rail reads `dateField` — they thread the
 * config straight into `<ProgramCard>`. Widening the item type to
 * "BaseProgramItem plus arbitrary extra columns" makes `keyof T` collapse to
 * `string`, so every concrete host config (`ProgramConfig<PodcastItem>`,
 * `<WebinarItem>`, `<EventItem>`) still assigns — without `any`.
 */
export type AnyProgramConfig = ProgramConfig<BaseProgramItem & Record<string, unknown>>;

/** Optional host-side extras threaded through to render functions whose
 *  derived props can't be computed in lib alone (program configs and the
 *  product-release prop builder live in hub land). When omitted, the
 *  affected card types render `null` from the dispatch — the chat shell's
 *  fallback path takes over. */
export interface ChatCardDispatchExtras {
  /** Per-program-type config map. Keyed by chat documentType
   *  (`podcast` / `webinar` / `event`). Each entry is the canonical
   *  `<ProgramConfig>` the `<ProgramCard>` expects. */
  programConfigs?: {
    podcast?: AnyProgramConfig;
    webinar?: AnyProgramConfig;
    event?: AnyProgramConfig;
  };
  /** Derive the `<ProductReleaseCard>` prop bundle from a hydrated
   *  release row. Hub callers wire `buildProductReleaseCardProps` from
   *  `lib/utils/product-release-card-props.ts`. */
  buildProductReleaseCardProps?: (
    release: unknown,
  ) => Omit<LoadedProductReleaseCardProps, 'size' | 'title' | 'summary' | 'version' | 'anchorProps'>;
  /** Build a branded OG placeholder URL from an entity title. Compact chat-
   *  inline cards (`size='sm'` for blog/case-study/customer-interview/
   *  investor-update/onboarding-guide) pass the result as `placeholderUrl`
   *  so the card's image slot renders the OG fallback instead of an empty
   *  span when the entity has no `featured_image`. Hub callers wire
   *  `buildOgPlaceholderUrl` from `lib/utils/entity-image.ts`. Optional —
   *  when omitted, the compact cards keep the existing empty-slot
   *  behavior. */
  buildOgPlaceholderUrl?: (title: string) => string | null;
}

/** Per-card render options threaded through from the chat shell. */
export interface ChatCardRenderOptions {
  /** Host-supplied builders for cards whose derived props live in hub
   *  land (programs + product_release). When omitted, these card types
   *  render `null` and the shell falls back to title text. */
  extras?: ChatCardDispatchExtras;
  /** Pre-computed new-tab decision for the inner anchor's `target`
   *  attribute. Required — always computed by `ChatCardLoader` via the
   *  same rule source chips use, so the rendered `<a target>` matches
   *  whatever `RecordNavWrap` + `executeNavigation` decide at click
   *  time. */
  isNewTab: boolean;
  /** Host-provided "Ask Mingo"/"Display" affordance for this card, resolved
   *  once by `ChatCardLoader`. Each wrapper threads it into its "⋯" menu via
   *  `recordMenuGroups`. Undefined when the host supplied no `onDiscuss`/
   *  `onDisplay` (then the menu shows only "Open in new tab"). */
  actions: RecordMenuActions;
}

// =============================================================================
// Per-type "no-fetch" wrapper components (ChatRef carries everything).
// Each wrapper receives `isNewTab` as a prop — `ChatCardLoader` computes
// it ONCE via `navLinkTarget` against the resolved `chatRef.url` and
// threads it through `renderOpts`. Wrappers must NOT decide
// themselves; the parent's decision is the single
// source of truth for the rendered `<a target>` AND `RecordNavWrap`'s
// close-on-nav gate.
// =============================================================================

/** Leading glyph per GitHub activity kind. */
function githubKindIcon(kind: GitHubActivityKind) {
  switch (kind) {
    case 'pull_request':
      return <CodingPullRequestIcon size={24} />;
    case 'pr_review':
      return <CodeIcon size={24} />;
    case 'commit':
    default:
      return <CodingCommitIcon size={24} />;
  }
}

/** PR review state → status-pill colour. */
function reviewStateToVariant(state: PrReviewState): MingoInfoCardStatus['variant'] {
  switch (state) {
    case 'APPROVED':
      return 'success';
    case 'CHANGES_REQUESTED':
      return 'error';
    case 'PENDING':
      return 'warning';
    case 'COMMENTED':
    case 'DISMISSED':
    default:
      return 'grey';
  }
}

function GitHubChatCard({
  chatRef,
  kind,
  isNewTab,
  actions,
}: {
  chatRef: ChatRef;
  kind: GitHubActivityKind;
  isNewTab: boolean;
  actions: RecordMenuActions;
}) {
  // Reuse the card's own title parser so the display title + review state
  // read identically here and in the (legacy) GitHubActivityCard.
  const { display, reviewState } = parseGithubTitle(chatRef.title, kind);
  const title = kind === 'pr_review' ? display.replace(/^by\s+/i, '').trim() || 'Reviewer' : display;

  // Review state pill for reviews; otherwise the neutral activity-type pill.
  const status: MingoInfoCardStatus =
    kind === 'pr_review' && reviewState
      ? { label: reviewStateLabel(reviewState), variant: reviewStateToVariant(reviewState) }
      : { label: githubKindLabel(kind), variant: 'grey' };

  // Description: "<id> · <date>" (short SHA / #num, then updated date).
  const idLabel = formatActivityId(chatRef.id, kind);
  const dateText = formatDate(chatRef.date ?? null, { fallback: '', timezone: 'local' });
  const description = [idLabel, dateText].filter(Boolean).join(' · ') || undefined;

  return (
    <MingoInfoCard
      title={title}
      description={description}
      icon={githubKindIcon(kind)}
      status={status}
      anchorProps={buildAnchorProps(chatRef.url, isNewTab, chatRef.targetPlatform)}
      menuGroups={recordMenuGroups(chatRef, actions)}
      menuAriaLabel="Activity actions"
    />
  );
}

/** What a record's menu can do in this chat, the SAME for its card and its chip (`recordMenuActions`): the "Ask
 *  Mingo"/"Display" row, and whether this window opens tabs (the runtime's `navigation.opensTabs`). */
export interface RecordMenuActions {
  discuss?: CardDiscussAction;
  newTab: boolean;
}

/** External-app deep-link row for a card's "⋯" menu (e.g. "Open in ClickUp").
 *  Always opens in a new tab — the destination is a third-party app, never a
 *  hub route. */
export interface CardExternalLink {
  label: string;
  icon: React.ReactNode;
  href: string;
}

/** The ClickUp row of a record that IS a ClickUp task. */
const OPEN_IN_CLICKUP = { label: 'Open in ClickUp', icon: <ClickupLogoIcon size={20} /> };

/**
 * What a record's "⋯" menu says in its own terms, by type: the "Open Details" row's label and icon, and the deep link
 * into the record's own app. ONE table for every surface that offers the menu, the record's card and its chip in a
 * sentence (`recordMenuGroups`), so the two can never offer different actions.
 */
function recordMenuTerms(ref: Pick<ChatRef, 'type' | 'clickupUrl'>): {
  openDetails?: { label: string; icon: React.ReactNode };
  externalLink?: CardExternalLink;
} {
  switch (ref.type) {
    case 'hubspot_ticket':
    case 'hubspot_ticket_anon':
    case 'hubspot_ticket_self':
      return { openDetails: { label: 'Open Ticket Details', icon: <TagIcon size={20} /> } };
    case TRUST_CENTER_DOCUMENT_TYPE:
      return { openDetails: { label: 'View trust center', icon: <ShieldCheckIcon size={20} /> } };
    // A task's own url IS its ClickUp deep link (its mapper resolves no public page): the details row is the ClickUp row.
    case 'internal_task':
      return { openDetails: OPEN_IN_CLICKUP };
    // A mirrored ClickUp task: its page, then the task in ClickUp, at the address its row answers. Before the row is read,
    // and for a row that fails, there is no such row in the menu: the lib composes no address.
    case 'roadmap_item':
    case 'delivery_item':
      return ref.clickupUrl ? { externalLink: { ...OPEN_IN_CLICKUP, href: ref.clickupUrl } } : {};
    default:
      return {};
  }
}

/**
 * A record's "⋯" menu (Figma `7740:55075`), THE one list of its actions, for its card and for its chip in a sentence:
 * the "Ask Mingo"/"Display" row (when the host supplied a handler), then "Open Details", whose row opens the record in
 * the same tab and whose trailing ↗ button opens it in a new tab (left out where `actions.newTab` is false: a window
 * that opens no tabs), then the deep link into the record's own app (ClickUp), always in a new tab. Rows are in the
 * record's own terms (`recordMenuTerms`). `undefined` when nothing applies, so no "⋯" is drawn. `ref.url` is the
 * resolved destination (`useRecordDestination`).
 */
export function recordMenuGroups(
  ref: Pick<ChatRef, 'type' | 'url' | 'clickupUrl'>,
  { discuss, newTab }: RecordMenuActions,
): ActionsMenuGroup[] | undefined {
  const { openDetails, externalLink } = recordMenuTerms(ref);
  const items: ActionsMenuGroup['items'] = [];
  if (discuss) {
    items.push({
      id: 'discuss',
      label: discuss.label,
      icon: discuss.icon,
      onClick: discuss.run,
      disabled: discuss.disabled,
    });
  }
  if (ref.url) {
    items.push({
      id: 'open-details',
      label: openDetails?.label ?? 'Open Details',
      icon: openDetails?.icon ?? <EyeIcon size={20} />,
      // Main row → open the entity (same tab, soft Link nav).
      href: ref.url,
      // Trailing 40px ↗ side-button → open in a new tab.
      ...(newTab
        ? {
            iconAction: {
              icon: <ArrowRightUpIcon size={20} />,
              'aria-label': 'Open in new tab',
              href: ref.url,
              openInNewTab: true,
            },
          }
        : {}),
    });
  }
  if (externalLink) {
    items.push({
      id: 'open-external',
      label: externalLink.label,
      icon: externalLink.icon,
      href: externalLink.href,
      openInNewTab: true,
    });
  }
  return items.length ? [{ items }] : undefined;
}

/** Title-case a status/priority token ("WAITING_ON_US" → "Waiting on us"). */
function formatStatusToken(token: string | undefined): string | undefined {
  if (!token) return undefined;
  const lower = token.toLowerCase().replace(/_/g, ' ');
  return lower.charAt(0).toUpperCase() + lower.slice(1);
}

/** HubSpot ticket status → `MingoInfoCard` status pill (Closed→green,
 *  Open→amber, anything else→neutral grey). */
function hubspotStatusToVariant(status: string | undefined): MingoInfoCardStatus['variant'] {
  const s = (status || '').toUpperCase();
  if (s === 'CLOSED') return 'success';
  if (s === 'OPEN') return 'warning';
  return 'grey';
}

/**
 * Decode a SELF-DESCRIBING record link (`record://video/<id>`) id into playable
 * video metadata — the paired decoder for the hub's
 * `DERIVE_HANDLES_BY_KIND` id minting (keep in lockstep). Embedded
 * videos have no backing table row, so the record id IS the payload;
 * this is what makes video cards transport-independent (no fetch, no
 * server-shipped metadata).
 *   - bare 11-char id → YouTube (lite-youtube facade takes the bare id)
 *   - `mux-<playbackId>` → `https://stream.mux.com/<playbackId>.m3u8`
 *   - `mp4-<base64url(url)>` → decoded https URL
 * Anything undecodable returns null: the caller falls through to the loader,
 * which renders the record as plain text (same anti-hallucination
 * posture as every other card type).
 */
function decodeVideoMarkerId(id: string): { videoUrl?: string; youtubeUrl?: string } | null {
  // Prefix checks FIRST: an id like `mux-1234567` (11 chars) would also
  // satisfy the bare-YouTube-id pattern below.
  const mux = id.match(/^mux-([A-Za-z0-9_-]+)$/);
  if (mux) return { videoUrl: `https://stream.mux.com/${mux[1]}.m3u8` };
  const mp4 = id.match(/^mp4-([A-Za-z0-9_-]+)$/);
  if (mp4) {
    try {
      const b64 = mp4[1].replace(/-/g, '+').replace(/_/g, '/');
      const url = atob(b64);
      // https-only — the id is model-emitted text; never let a record
      // smuggle a non-https src into a player.
      if (!/^https:\/\//.test(url)) return null;
      return { videoUrl: url };
    } catch {
      return null;
    }
  }
  if (/^[A-Za-z0-9_-]{11}$/.test(id)) return { youtubeUrl: id };
  return null;
}

/** LOUD hydration-failure card — a card that fails to load renders a
 *  VISIBLE error state instead of silently disappearing (explicit
 *  product decision 2026-08-13: broken must look broken, both for
 *  transient fetch failures and for ids the API doesn't recognize). */
function CardLoadFailure({ label, id, detail }: { label: string; id: string; detail: string }) {
  return (
    <MingoInfoCard
      title={label}
      description={`${detail} · id: ${id}`}
      icon={<AlertTriangleIcon size={24} />}
      status={{ label: 'FAILED', variant: 'error' }}
      menuAriaLabel="Card failed to load"
    />
  );
}

/** Build the display ref for a hydrated card PURELY from the fetched API
 *  item — the item IS a ChatRef (minted server-side by the per-object
 *  ref-building SSOTs), so the API is the single display-data
 *  layer. The record's ref contributes ONLY the loader-resolved
 *  `url`/`targetPlatform` (what the host's composer made of the item's
 *  own url) — never titles/previews/metadata. */
function fetchedItemDisplayRef(item: unknown, chatRef: ChatRef): ChatRef {
  const it = item as ChatRef;
  return {
    ...it,
    // A row names no table: the ref derived it from the record's type, and a document's badge reads it.
    sourceRepo: it.sourceRepo ?? chatRef.sourceRepo,
    url: chatRef.url ?? it.url ?? null,
    targetPlatform: chatRef.targetPlatform ?? it.targetPlatform ?? null,
  };
}

/** FAQ variant — `/api/faqs?ids=` returns faq-shaped rows
 *  (`question`/`answer`/`section`), not ChatRefs. Same single-layer rule:
 *  display data comes from the API row only. */
function fetchedFaqDisplayRef(item: unknown, chatRef: ChatRef): ChatRef {
  const it = item as { question?: unknown; answer?: unknown; section?: unknown };
  const answer = typeof it?.answer === 'string' ? markdownToPlainText(it.answer, { mode: 'preview' }) : null;
  return {
    type: 'faq',
    id: chatRef.id,
    sourceRepo: chatRef.sourceRepo,
    title: typeof it?.question === 'string' && it.question ? it.question : chatRef.id,
    url: chatRef.url ?? null,
    ...(answer ? { preview: answer.length > 400 ? `${answer.slice(0, 397)}…` : answer } : {}),
    metadata: typeof it?.section === 'string' && it.section ? { section: it.section } : {},
  };
}

function HubspotTicketChatCard({
  chatRef,
  isNewTab,
  actions,
}: {
  chatRef: ChatRef;
  isNewTab: boolean;
  actions: RecordMenuActions;
}) {
  const status = typeof chatRef.metadata?.status === 'string' ? chatRef.metadata.status : undefined;
  const statusLabel = typeof chatRef.metadata?.statusLabel === 'string' ? chatRef.metadata.statusLabel : undefined;
  const statusText = statusLabel ?? formatStatusToken(status);
  return (
    <MingoInfoCard
      title={chatRef.title}
      description={chatRef.preview ?? undefined}
      icon={<TagIcon size={24} />}
      status={statusText ? { label: statusText, variant: hubspotStatusToVariant(status) } : undefined}
      anchorProps={buildAnchorProps(chatRef.url, isNewTab, chatRef.targetPlatform)}
      menuGroups={recordMenuGroups(chatRef, actions)}
      menuAriaLabel="Ticket actions"
    />
  );
}

/** FAQ Q&A — title=question, body=answer preview, optional section pill.
 *  No-fetch card: every field the renderer needs already lives on the
 *  ChatRef (hub's `FAQ_MAPPER.toRetrievedRecord` populates `title` /
 *  `preview` / `url` / `targetPlatform`, and the section name is threaded
 *  through `metadata.section` for the badge). The card itself stays pure
 *  presentation — same shape as `SlackChatCard` / `HubspotTicketChatCard`. */
function FaqChatCard({
  chatRef,
  isNewTab,
  actions,
}: {
  chatRef: ChatRef;
  isNewTab: boolean;
  actions: RecordMenuActions;
}) {
  const section = typeof chatRef.metadata?.section === 'string' ? chatRef.metadata.section.trim() : undefined;
  const statusLabel = section && section.length > 0 ? section : 'FAQ';
  return (
    <MingoInfoCard
      title={chatRef.title}
      description={chatRef.preview ?? undefined}
      icon={<QuestionCircleIcon size={24} />}
      status={{ label: statusLabel, variant: 'grey' }}
      anchorProps={buildAnchorProps(chatRef.url, isNewTab, chatRef.targetPlatform)}
      menuGroups={recordMenuGroups(chatRef, actions)}
      menuAriaLabel="FAQ actions"
    />
  );
}

function SlackChatCard({
  chatRef,
  isNewTab,
  actions,
}: {
  chatRef: ChatRef;
  isNewTab: boolean;
  actions: RecordMenuActions;
}) {
  const channelName =
    typeof chatRef.metadata?.channelName === 'string' ? chatRef.metadata.channelName.trim() : undefined;
  // Prefix the channel (with a leading "#") onto the author title, e.g.
  // "Pavlo Shylo · #general".
  const channelPretty = channelName ? (channelName.startsWith('#') ? channelName : `#${channelName}`) : undefined;
  const title = channelPretty ? `${chatRef.title} · ${channelPretty}` : chatRef.title;
  return (
    <MingoInfoCard
      title={title}
      description={chatRef.preview ?? undefined}
      icon={<SlackLogoGreyIcon size={24} />}
      anchorProps={buildAnchorProps(chatRef.url, isNewTab, chatRef.targetPlatform)}
      menuGroups={recordMenuGroups(chatRef, actions)}
      menuAriaLabel="Message actions"
    />
  );
}

/**
 * Generic glyph card for ChatRef-shaped items (title / preview / url) whose
 * only per-type variation is the leading icon — used by the ref-hydrated
 * product-hub objects (design docs, tenants) and the people-hub feeds.
 */
function GlyphChatCard({
  chatRef,
  icon,
  isNewTab,
  actions,
}: {
  chatRef: ChatRef;
  icon: React.ReactNode;
  isNewTab: boolean;
  actions: RecordMenuActions;
}) {
  return (
    <MingoInfoCard
      title={chatRef.title}
      description={chatRef.preview ?? undefined}
      icon={icon}
      anchorProps={buildAnchorProps(chatRef.url, isNewTab, chatRef.targetPlatform)}
      menuGroups={recordMenuGroups(chatRef, actions)}
      menuAriaLabel="Card actions"
    />
  );
}

/** Framework status colour (a `StatusBadge` scheme) → the card pill's `Tag` variant. */
const TRUST_STATUS_TAG_VARIANT: Record<TrustFrameworkMonitoringEntry['color'], MingoInfoCardStatus['variant']> = {
  cyan: 'selectedCyan',
  pinkSoft: 'selected',
};

/** Trust center (single record: the whole public projection). Title + the
 *  frameworks with their monitoring badges; the lead framework's badge is the pill;
 *  "View trust center" opens the page. Defensive reads — the row is unvalidated. */
function TrustCenterChatCard({
  item,
  chatRef,
  isNewTab,
  actions,
}: {
  item: unknown;
  chatRef: ChatRef;
  isNewTab: boolean;
  actions: RecordMenuActions;
}) {
  const raw = (item as { frameworks?: unknown } | undefined)?.frameworks;
  const frameworks: TrustCenterPublic['frameworks'] = Array.isArray(raw)
    ? (raw as TrustCenterPublic['frameworks'])
    : [];
  const summary = trustFrameworksSummary(frameworks);
  const leadFramework = frameworks[0];
  const lead = leadFramework
    ? {
        label: trustFrameworkBadge(leadFramework),
        color: trustFrameworkMonitoringEntry(leadFramework.monitoring).color,
      }
    : undefined;
  return (
    <MingoInfoCard
      title={TRUST_CENTER_TITLE}
      description={summary || TRUST_CENTER_TAGLINE}
      icon={<ShieldCheckIcon size={24} />}
      status={lead ? { label: lead.label, variant: TRUST_STATUS_TAG_VARIANT[lead.color] } : undefined}
      anchorProps={buildAnchorProps(chatRef.url, isNewTab, chatRef.targetPlatform)}
      menuGroups={recordMenuGroups(chatRef, actions)}
      menuAriaLabel="Trust center actions"
    />
  );
}

function DataRoomDocChatCard({
  chatRef,
  isNewTab,
  actions,
}: {
  chatRef: ChatRef;
  isNewTab: boolean;
  actions: RecordMenuActions;
}) {
  // Provenance label. NEVER fall back to "Data room" — that would
  // falsely label non-data-room content (openframe-docs, etc.) as
  // private investor material when `sourceRepo` is missing or
  // unrecognized. Generic "Document" is intentionally neutral so users
  // can't be misled about sensitivity / scope.
  const badgeText = chatRef.sourceRepo ? getSourceLabel(chatRef.sourceRepo) : 'Document';
  return (
    <MingoInfoCard
      title={chatRef.title}
      description={chatRef.preview ?? undefined}
      icon={<FileContentIcon size={24} />}
      status={{ label: badgeText, variant: 'grey' }}
      anchorProps={buildAnchorProps(chatRef.url, isNewTab, chatRef.targetPlatform)}
      menuGroups={recordMenuGroups(chatRef, actions)}
      menuAriaLabel="Document actions"
    />
  );
}

function GenericFinancialChatCard({
  chatRef,
  icon,
  isNewTab,
  actions,
}: {
  chatRef: ChatRef;
  icon: React.ReactNode;
  isNewTab: boolean;
  actions: RecordMenuActions;
}) {
  const subtitle = typeof chatRef.metadata?.subtitle === 'string' ? chatRef.metadata.subtitle : undefined;
  return (
    <MingoInfoCard
      title={chatRef.title}
      description={subtitle}
      icon={icon}
      anchorProps={buildAnchorProps(chatRef.url, isNewTab, chatRef.targetPlatform)}
      menuGroups={recordMenuGroups(chatRef, actions)}
      menuAriaLabel="Document actions"
    />
  );
}

function ChatInlineVideoPill({ chatRef }: { chatRef: ChatRef }) {
  const title = chatRef.title || 'Video';
  return (
    <Span
      size="inherit"
      className="inline-flex items-center gap-1 rounded border border-ods-border bg-ods-card px-1.5 py-0.5 align-middle text-xs"
    >
      <Span aria-hidden="true" size="inherit" tone="secondary">
        ▶
      </Span>
      <span className="max-w-[220px] truncate">{title}</span>
    </Span>
  );
}

/** Wrap a chat-inline card with the "Ask"/"Display" affordance + source
 *  tracking strip. Mirrors the hub's `ChatCardWithDiscuss` layout exactly
 *  — the visual contract here drove the lib refactor in the first place. */
function ChatCardWithDiscuss({
  chatRef,
  action,
  footerAction,
  loading,
  children,
}: {
  chatRef: ChatRef;
  /** The record's "Ask Mingo"/"Display" (`recordDiscussAction`), the row its "⋯" menu offers too. */
  action?: CardDiscussAction;
  /** A further action in the footer row, beside Ask (the card's "Watch video"). */
  footerAction?: React.ReactNode;
  /** The card is still loading: the footer row is drawn too, its actions in their loading form. */
  loading?: boolean;
  children: React.ReactNode;
}) {
  const { Icon: SourceIcon, label: sourceLabel } = resolveSourceIcon({
    sourceRepo: chatRef.sourceRepo,
    documentType: chatRef.type,
  });
  const idDisplay = chatRef.id && (chatRef.id.length > 24 ? `${chatRef.id.slice(0, 24)}…` : chatRef.id);
  const cardBody = <span className="block [&>*]:!my-0">{children}</span>;
  return (
    <span className="mb-2 mt-1.5 block w-full">
      {cardBody}
      <span className="mt-1 flex items-center justify-between gap-2 pl-0.5">
        <span className="flex items-center gap-3">
          <SourceActionButton action={action} title={chatRef.title} density="card" loading={loading} />
          {footerAction}
        </span>
        {idDisplay ? (
          <Span
            size="code"
            tone="secondary"
            className="inline-flex shrink-0 items-center gap-1 opacity-60 transition-opacity hover:text-ods-text-primary hover:opacity-100"
            title={`${sourceLabel} · ${chatRef.id}`}
          >
            <SourceIcon className="h-3 w-3 shrink-0" />
            <span className="max-w-[180px] truncate">{idDisplay}</span>
          </Span>
        ) : null}
      </span>
    </span>
  );
}

// =============================================================================
// Per-type fetch-mode card body — composed by ChatCardLoader once item is in.
// =============================================================================

/** Anchor-wrapped product-release card. */
function ProductReleaseChatCard({
  item,
  chatRef,
  buildProps,
  isNewTab,
  actions,
}: {
  item: ChatCardItem | undefined;
  chatRef: ChatRef;
  buildProps: NonNullable<ChatCardDispatchExtras['buildProductReleaseCardProps']>;
  isNewTab: boolean;
  actions: RecordMenuActions;
}) {
  const releaseProps = buildProps(item);
  const status: MingoInfoCardStatus = item?.version
    ? { label: String(item.version), variant: 'grey' }
    : { label: 'Release', variant: 'grey' };
  return (
    <EntityMingoCard
      title={item?.title ?? ''}
      description={item?.summary || releaseProps.formattedDate || undefined}
      cover={releaseProps.coverImage || undefined}
      fallbackIcon={<Rocket02Icon size={24} />}
      status={status}
      chatRef={chatRef}
      isNewTab={isNewTab}
      actions={actions}
      menuAriaLabel="Release actions"
    />
  );
}

/** Anchor-wrapped marketing-campaign card. Its destination is the url its
 *  row answers (`resolveCardDestination`), and the parent's `isNewTab`
 *  reflects it. */
function CampaignChatCard({
  item,
  chatRef,
  isNewTab,
  actions,
}: {
  item: ChatCardItem | undefined;
  chatRef: ChatRef;
  isNewTab: boolean;
  actions: RecordMenuActions;
}) {
  // Mirror CampaignCardAdmin's compact meta — "date · N goals · Marketing
  // campaign" — instead of a status pill (the original showed no status badge).
  const goalsCount = Array.isArray(item?.goals) ? item.goals.length : 0;
  const meta = [
    item?.start_date ? formatDateShort(item.start_date) : null,
    goalsCount > 0 ? `${goalsCount} goal${goalsCount !== 1 ? 's' : ''}` : null,
    'Marketing campaign',
  ]
    .filter(Boolean)
    .join(' · ');
  return (
    <EntityMingoCard
      title={item?.name ?? ''}
      description={meta || item?.description || undefined}
      fallbackIcon={<Megaphone01Icon size={24} />}
      chatRef={chatRef}
      isNewTab={isNewTab}
      actions={actions}
      menuAriaLabel="Campaign actions"
    />
  );
}

/**
 * Shared `MingoInfoCard` shell for fetch-mode entity cards. `cover` renders as
 * the 40px image when present; otherwise `fallbackIcon` shows. Anchor + menu +
 * alt are wired uniformly so each registry render only computes the per-type
 * title / description / cover / icon / status.
 */
function EntityMingoCard({
  title,
  description,
  cover,
  fallbackIcon,
  status,
  chatRef,
  isNewTab,
  menuAriaLabel,
  actions,
}: {
  title: React.ReactNode;
  description?: React.ReactNode;
  cover?: string;
  fallbackIcon: React.ReactNode;
  status?: MingoInfoCardStatus;
  chatRef: ChatRef;
  isNewTab: boolean;
  menuAriaLabel: string;
  actions: RecordMenuActions;
}) {
  return (
    <MingoInfoCard
      title={title}
      description={description}
      imageSrc={cover}
      imageAlt={typeof title === 'string' ? title : undefined}
      icon={fallbackIcon}
      status={status}
      anchorProps={buildAnchorProps(chatRef.url, isNewTab, chatRef.targetPlatform)}
      menuGroups={recordMenuGroups(chatRef, actions)}
      menuAriaLabel={menuAriaLabel}
    />
  );
}

/** First non-empty cover URL: entity image → OG placeholder → none. */
function entityCover(image: unknown, ogPlaceholder?: string | null): string | undefined {
  return (typeof image === 'string' && image) || ogPlaceholder || undefined;
}

/** Free-text status string → coloured status pill, reusing the shared
 *  `getStatusColorScheme` mapping (cyan/default collapse to neutral grey). */
function statusPill(status: unknown): MingoInfoCardStatus | undefined {
  const s = typeof status === 'string' ? status.trim() : '';
  if (!s) return undefined;
  const scheme = getStatusColorScheme(s);
  const variant: MingoInfoCardStatus['variant'] =
    scheme === 'success' || scheme === 'error' || scheme === 'warning' ? scheme : 'grey';
  return { label: s, variant };
}

/** Blog post → image card. Cover is `featured_image`, falling back to the
 *  host's OG placeholder, then to a newspaper glyph when neither exists. */
function BlogChatCard({
  item,
  chatRef,
  isNewTab,
  ogPlaceholder,
  hasEmbeddedVideo,
  actions,
}: {
  item: ChatCardItem | undefined;
  chatRef: ChatRef;
  isNewTab: boolean;
  ogPlaceholder?: string | null;
  hasEmbeddedVideo?: boolean;
  actions: RecordMenuActions;
}) {
  const category = Array.isArray(item?.categories)
    ? (item.categories.find(c => c?.name)?.name ?? undefined)
    : undefined;
  // A post with embedded video surfaces a yellow "Video" pill (mirrors the
  // original BlogCard's compact video badge + the Figma `7741:26583` sample);
  // otherwise the first category.
  const status: MingoInfoCardStatus | undefined = hasEmbeddedVideo
    ? { label: 'Video', variant: 'primary' }
    : category
      ? { label: category, variant: 'grey' }
      : undefined;
  return (
    <EntityMingoCard
      title={item?.title ?? ''}
      description={item?.summary ?? undefined}
      cover={entityCover(item?.featured_image, ogPlaceholder)}
      fallbackIcon={<NewspaperIcon size={24} />}
      status={status}
      chatRef={chatRef}
      isNewTab={isNewTab}
      actions={actions}
      menuAriaLabel="Article actions"
    />
  );
}

/** Case study → trophy icon + "Case study" pill. */
function CaseStudyChatCard({
  item,
  chatRef,
  isNewTab,
  ogPlaceholder,
  actions,
}: {
  item: ChatCardItem | undefined;
  chatRef: ChatRef;
  isNewTab: boolean;
  ogPlaceholder?: string | null;
  actions: RecordMenuActions;
}) {
  const meta = [item?.msp?.name, item?.user?.full_name].filter(Boolean).join(' · ');
  return (
    <EntityMingoCard
      title={item?.title ?? ''}
      description={item?.summary || meta || undefined}
      cover={entityCover(item?.featured_image, ogPlaceholder)}
      fallbackIcon={<TrophyIcon size={24} />}
      status={{ label: 'Case study', variant: 'grey' }}
      chatRef={chatRef}
      isNewTab={isNewTab}
      actions={actions}
      menuAriaLabel="Case study actions"
    />
  );
}

/** Customer interview → microphone icon + "Interview" pill. */
function CustomerInterviewChatCard({
  item,
  chatRef,
  isNewTab,
  ogPlaceholder,
  actions,
}: {
  item: ChatCardItem | undefined;
  chatRef: ChatRef;
  isNewTab: boolean;
  ogPlaceholder?: string | null;
  actions: RecordMenuActions;
}) {
  const meta = [item?.user?.full_name, item?.msp?.name].filter(Boolean).join(' · ');
  return (
    <EntityMingoCard
      title={item?.title ?? ''}
      // Original compact body reads `video_summary` (NOT `summary`); fall back
      // to the "user · msp" meta line when absent.
      description={item?.video_summary || meta || undefined}
      cover={entityCover(item?.featured_image, ogPlaceholder)}
      fallbackIcon={<MicrophoneIcon size={24} />}
      status={{ label: 'Interview', variant: 'grey' }}
      chatRef={chatRef}
      isNewTab={isNewTab}
      actions={actions}
      menuAriaLabel="Interview actions"
    />
  );
}

/**
 * Design doc → the doc glyph, its status as the pill (the status a person set, else its readiness, both vocabulary rows the hub resolves onto the
 * doc: `designDocStatusDisplay`) and "DRI · updated · n/m signed off" under the title, all read from the doc's list row, which the hub's card
 * route attaches as `item.doc`. A row without it is a card that did not load.
 */
function DesignDocChatCard({
  item,
  chatRef,
  isNewTab,
  actions,
}: {
  item: (ChatCardItem & { doc?: DesignDoc }) | undefined;
  chatRef: ChatRef;
  isNewTab: boolean;
  actions: RecordMenuActions;
}) {
  const doc = item?.doc;
  if (!doc) return <CardLoadFailure label="Design doc" id={chatRef.id} detail="The design doc did not load" />;
  const displayRef = fetchedItemDisplayRef(item, chatRef);
  const status = designDocStatusDisplay(doc);
  return (
    <MingoInfoCard
      title={doc.title}
      description={[designDocMetaLine(doc), formatCompletionLabel(doc.completion)].join(' · ')}
      icon={<FileContentIcon size={24} />}
      status={
        status
          ? { label: status.label, variant: tagVariantForBadgeColor(status.color_scheme) }
          : { label: 'Design doc', variant: 'grey' }
      }
      anchorProps={buildAnchorProps(displayRef.url, isNewTab, displayRef.targetPlatform)}
      menuGroups={recordMenuGroups(displayRef, actions)}
      menuAriaLabel="Design doc actions"
    />
  );
}

/** Investor update → presentation icon + "Investor update" pill. Title falls
 *  back to "Update #N" when the row has no explicit title. */
function InvestorUpdateChatCard({
  item,
  chatRef,
  isNewTab,
  ogPlaceholder,
  actions,
}: {
  item: ChatCardItem | undefined;
  chatRef: ChatRef;
  isNewTab: boolean;
  ogPlaceholder?: string | null;
  actions: RecordMenuActions;
}) {
  const title = item?.title || `Update #${item?.update_number ?? '?'}`;
  return (
    <EntityMingoCard
      title={title}
      // Original compact body reads `strategic_update || content` (NOT
      // `summary`); fall back to the period text.
      description={
        item?.strategic_update ||
        item?.content ||
        formatInvestorUpdatePeriod(item?.period_start ?? null, item?.period_end ?? null) ||
        undefined
      }
      cover={entityCover(item?.featured_image, ogPlaceholder)}
      fallbackIcon={<PresentationLineIcon size={24} />}
      status={{ label: 'Investor update', variant: 'grey' }}
      chatRef={chatRef}
      isNewTab={isNewTab}
      actions={actions}
      menuAriaLabel="Update actions"
    />
  );
}

/** Onboarding guide → compass icon + "Guide" pill. Cover prefers the featured
 *  image, then the video thumbnail / OG image. */
function OnboardingGuideChatCard({
  item,
  chatRef,
  isNewTab,
  ogPlaceholder,
  actions,
}: {
  item: ChatCardItem | undefined;
  chatRef: ChatRef;
  isNewTab: boolean;
  ogPlaceholder?: string | null;
  actions: RecordMenuActions;
}) {
  const cover =
    entityCover(item?.featured_image) ??
    entityCover(item?.main_video_thumbnail) ??
    entityCover(item?.og_image_url, ogPlaceholder);
  return (
    <EntityMingoCard
      title={item?.title ?? ''}
      description={item?.summary ?? item?.description ?? undefined}
      cover={cover}
      fallbackIcon={<CompassIcon size={24} />}
      status={{ label: 'Guide', variant: 'grey' }}
      chatRef={chatRef}
      isNewTab={isNewTab}
      actions={actions}
      menuAriaLabel="Guide actions"
    />
  );
}

/** OpenSec security story → shield glyph, its urgency as the pill (red only for "Act today"), what fixing it may
 *  disrupt and "For you" under the title. The row is the list API's `SecurityStorySummary`. */
function SecurityStoryChatCard({
  item,
  chatRef,
  isNewTab,
  actions,
}: {
  item: ChatCardItem | undefined;
  chatRef: ChatRef;
  isNewTab: boolean;
  actions: RecordMenuActions;
}) {
  const urgency = item?.urgency as SecurityStoryUrgency | undefined;
  const label = urgency ? SECURITY_STORY_URGENCY_LABELS[urgency] : undefined;
  const displayRef = fetchedItemDisplayRef(item, chatRef);
  const level = item?.disruptionLevel as DisruptionLevel | null | undefined;
  const forYou = (item?.forYou as string | null | undefined) ?? (item?.subtitle as string | null | undefined) ?? null;
  // What fixing it may disrupt leads, in the words the story page says it ("Disruption: Medium").
  const description = [level ? `${DISRUPTION_LABEL}: ${DISRUPTION_LEVEL_LABELS[level]}.` : null, forYou]
    .filter(Boolean)
    .join(' ');
  return (
    <EntityMingoCard
      title={item?.title ?? ''}
      description={description || undefined}
      fallbackIcon={<ShieldExclamationIcon size={24} />}
      status={label ? { label, variant: urgency === 'act_today' ? 'error' : 'grey' } : undefined}
      chatRef={displayRef}
      isNewTab={isNewTab}
      actions={actions}
      menuAriaLabel="Story actions"
    />
  );
}

/** Program (podcast / webinar / event) → per-type icon + type pill. Cover is
 *  the program `cover_url`. */
function ProgramChatCard({
  item,
  chatRef,
  isNewTab,
  configKey,
  label,
  ogPlaceholder,
  actions,
}: {
  item: ChatCardItem | undefined;
  chatRef: ChatRef;
  isNewTab: boolean;
  configKey: 'podcast' | 'webinar' | 'event';
  label: string;
  ogPlaceholder?: string | null;
  actions: RecordMenuActions;
}) {
  const icon =
    configKey === 'webinar' ? (
      <PresentationBarIcon size={24} />
    ) : configKey === 'event' ? (
      <CalendarIcon size={24} />
    ) : (
      <MicrophoneIcon size={24} />
    );

  // The compact meta line, built by the SAME function the public card uses.
  // This block used to mirror that one in prose — and drifted twice: it rendered
  // the DATE in the VIEWER's zone (`timezone: 'local'`) beside a time in the
  // EVENT's zone, and it labelled the zone on a different condition. The type
  // label itself lives in the status pill, so it is omitted here.
  const { line: meta } = programMetaLine(item ?? {}, configKey, programMetaFormatters(PROGRAM_META_RENDERERS));

  return (
    <EntityMingoCard
      title={item?.title ?? ''}
      description={meta || item?.description || undefined}
      cover={entityCover(item?.cover_url, ogPlaceholder)}
      fallbackIcon={icon}
      status={{ label, variant: 'grey' }}
      chatRef={chatRef}
      isNewTab={isNewTab}
      actions={actions}
      menuAriaLabel={`${label} actions`}
    />
  );
}

/**
 * Roadmap / delivery / task → coloured status pill, no cover image. Icon
 * priority mirrors `RoadmapCard`:
 *   1. task-type glyph for internal tasks (and logo-less typed items)
 *   2. the server-provided integration logo (`item.icon`, ClickUp, …),
 *      shown contained inside the icon box
 *   3. a per-type default glyph
 */
function RoadmapChatCard({
  item,
  chatRef,
  isNewTab,
  cardType,
  actions,
}: {
  item: ChatCardItem | undefined;
  chatRef: ChatRef;
  isNewTab: boolean;
  cardType: 'roadmap_item' | 'delivery_item' | 'internal_task';
  actions: RecordMenuActions;
}) {
  const logoUrl = typeof item?.icon === 'string' && item.icon.startsWith('http') ? item.icon : undefined;
  const useTypeIcon = cardType === 'internal_task' || (!logoUrl && item?.customItemId != null);
  const defaultIcon =
    cardType === 'delivery_item' ? (
      <TruckFastIcon size={24} />
    ) : cardType === 'internal_task' ? (
      <CheckSquareIcon size={24} />
    ) : (
      <MapIcon size={24} />
    );
  const icon = useTypeIcon ? (
    <TaskTypeIcon customItemId={item?.customItemId} className="size-6" />
  ) : logoUrl ? (
    // Contained (not full-bleed) so the integration logo keeps its aspect
    // ratio inside the bordered icon box — matches RoadmapCard.
    <Image
      src={logoUrl}
      alt=""
      className="size-6 object-contain"
      width={IMAGE_FIXED_PX.glyph}
      height={IMAGE_FIXED_PX.glyph}
      unoptimized
    />
  ) : (
    defaultIcon
  );
  return (
    <EntityMingoCard
      title={item?.title ?? ''}
      description={item?.description ?? undefined}
      fallbackIcon={icon}
      status={statusPill(item?.status)}
      chatRef={chatRef}
      isNewTab={isNewTab}
      actions={actions}
      menuAriaLabel="Roadmap actions"
    />
  );
}

// =============================================================================
// CHAT_CARD_REGISTRY — single source of truth.
// =============================================================================

/**
 * ONE entry shape — no fetch/no-fetch mode split. Every card type fetches
 * its data by id ("send ids → get full objects"); the ONLY entries without
 * a `contentRefType` are the two types that have nothing server-side to
 * fetch: `deleted_data` (a tombstone for a row that no longer exists) and
 * `video` (body-embed content-hash ids with no backing table row) — those
 * render straight from the server-built ref.
 */
interface ChatCardRegistryEntry {
  label: string;
  /** Render the card alone — skip the `ChatCardWithDiscuss` "Ask" +
   *  provenance source row. */
  bareInline?: boolean;
  displayAction?: boolean;
  /** Hydration type for `useChatCardItem` → `buildListUrl`. Content types
   *  resolve to their public list APIs; ref-shaped types resolve to the
   *  hub's card route of that type (`?ids=`). ABSENT only for
   *  `deleted_data` + `video` (see above). */
  contentRefType?: string;
  /** Required whenever `contentRefType` is set. */
  skeleton?: () => React.ReactNode;
  /** The kind of content this type's records can open below the card (`CHAT_CARD_DISCLOSURE.VIDEO`): the card's
   *  footer row keeps that action's slot loading and loaded, with or without the content on a record, so the row
   *  never changes height. */
  disclosure?: ChatCardDisclosureKind;
  /** `item` is the fetched row (`undefined` only on the ref-only render
   *  path — `deleted_data` / `video`). */
  render: (item: ChatCardItem | undefined, chatRef: ChatRef, opts: ChatCardRenderOptions) => React.ReactNode;
}

/**
 * Entry preset for types hydrated by their per-object card route
 * (`/api/github/commits`, `/api/slack-community/messages`, …;
 * `hubspot_ticket_self` via `/api/tickets`) — the fetched item IS a
 * `ChatRef`, and the API is the SINGLE display-data layer
 * (`fetchedItemDisplayRef`): `item.url` is the canonical destination,
 * through the host's composer like every card (`resolveCardDestination`).
 * Loading shows the skeleton, exactly like every other fetch card.
 */
function refHydratedEntry(
  docType: string,
  label: string,
  renderRef: (displayRef: ChatRef, opts: ChatCardRenderOptions) => React.ReactNode,
): ChatCardRegistryEntry {
  return {
    label,
    bareInline: true,
    contentRefType: docType,
    skeleton: () => <MingoInfoCard loading title="" />,
    render: (item, chatRef, opts) => renderRef(fetchedItemDisplayRef(item, chatRef), opts),
  };
}

/** The leading glyph carries the type signal (the badge pill is dropped); it is the SOURCE's icon (`sourceGlyph`). */
interface FinancialCardConfig {
  label: string;
}
const FINANCIAL_CARD_CONFIGS: Record<string, FinancialCardConfig> = {
  financial_kpi: { label: 'Financial KPI' },
  cap_table: { label: 'Cap table entry' },
  profit_loss: { label: 'P&L period' },
  balance_sheet: { label: 'Balance sheet' },
  cash_flow: { label: 'Cash flow' },
};
/** Expand a per-family config map into registry entries — ONE loop shell
 *  for every card family (financial, github, program, roadmap); adding a
 *  family is a config map + one `registryEntries(...)` call. */
function registryEntries<C>(
  configs: Record<string, C>,
  build: (cfg: C, docType: string) => ChatCardRegistryEntry,
): Record<string, ChatCardRegistryEntry> {
  const out: Record<string, ChatCardRegistryEntry> = {};
  for (const [docType, cfg] of Object.entries(configs)) out[docType] = build(cfg, docType);
  return out;
}

function financialRegistryEntries(): Record<string, ChatCardRegistryEntry> {
  return registryEntries(FINANCIAL_CARD_CONFIGS, (cfg, docType) =>
    refHydratedEntry(docType, cfg.label, (displayRef, opts) => (
      <GenericFinancialChatCard
        chatRef={displayRef}
        icon={sourceGlyph(docType)}
        isNewTab={opts.isNewTab}
        actions={opts.actions}
      />
    )),
  );
}

/** A string field the card route attached to a hydrated ref beside the `ChatRef` ones (`logo_url`, `icon_name`). */
function refText(ref: ChatRef | undefined, key: string): string | null {
  const value = (ref as Record<string, unknown> | undefined)?.[key];
  return typeof value === 'string' && value.length > 0 ? value : null;
}

/** A vendor's own logo, through the shared `VendorIcon` (its logo rule and proxying); the directory's source icon without one. */
function VendorGlyph({ title, logoUrl }: { title: string; logoUrl: string | null }) {
  if (!logoUrl) return <EntityIcon icon={{ name: SOURCE_ICON_NAMES.vendors }} size={24} />;
  return <VendorIcon vendor={{ title, logo_url: logoUrl }} size="xs" showBackground={false} />;
}

/** A website page's menu icon (the one its navigation entry draws), through `EntityIcon`; the site's own mark for a page without one. */
function SitePageGlyph({ iconName }: { iconName: string | null }) {
  return <EntityIcon icon={{ name: iconName ?? SOURCE_ICON_NAMES['website-pages'] }} size={24} />;
}

interface GitHubCardConfig {
  label: string;
  kind: GitHubActivityKind;
}
const GITHUB_CARD_CONFIGS: Record<string, GitHubCardConfig> = {
  github_commit: { label: 'GitHub commit', kind: 'commit' },
  github_commit_public: { label: 'GitHub commit (public)', kind: 'commit' },
  github_pull_request: { label: 'GitHub PR', kind: 'pull_request' },
  github_pull_request_public: { label: 'GitHub PR (public)', kind: 'pull_request' },
  github_pr_review: { label: 'GitHub review', kind: 'pr_review' },
  github_pr_review_public: { label: 'GitHub review (public)', kind: 'pr_review' },
};
interface GlyphCardConfig {
  label: string;
  /**
   * ONLY for a type whose records carry their own mark (a vendor's logo, a
   * page's menu icon): it is handed the hydrated ref and draws that mark.
   * Every other type leaves it out and gets its SOURCE's icon
   * (`sourceGlyph`), the one `SOURCE_ICON_NAMES` entry for its type.
   */
  icon?: (ref?: ChatRef) => React.ReactNode;
  /**
   * Video-bearing ref types: render the media card (cover from the ref's
   * `metadata.videoPoster`, else the host's OG placeholder; the type label as the
   * status pill; the glyph only when neither cover exists) instead of the plain
   * glyph card. The player itself is promoted below the card by
   * `ChatCardLoader` from the same metadata, exactly as for customer interviews.
   */
  media?: boolean;
}
/** Product-hub internal objects hydrated by their per-object card routes
 *  (`/api/design-docs`, `/api/openframe-tenants`, `/api/recorded-calls` — ChatRef-shaped items,
 *  same preset as github / slack). Adding one = one line here + the
 *  `list-url.ts` builder + the `source-icons.ts` label / icon / type entries. */
const REF_GLYPH_CARD_CONFIGS: Record<string, GlyphCardConfig> = {
  openframe_tenant: { label: 'OpenFrame tenant' },
  // One feature customers asked for (the GTM and product shared base): a glyph card, opening its drawer.
  product_feature: { label: 'Feature' },
  // What a customer said in one record, backing a feature: a glyph card, opening the proof's drawer.
  market_proof: { label: 'Proof' },
  // A production problem the recording bug watch found (Bug Hunter): a glyph card, opening the issue's drawer.
  bug_hunter_issue: { label: 'Issue' },
  // A GTM Lab segment (a buying profile in one place): a glyph card, opening the segment on GTM Lab.
  market_segment: { label: 'Segment' },
  // A HubSpot company (an account): a glyph card, opening the company in HubSpot.
  hubspot_company: { label: 'HubSpot company' },
  recorded_call: { label: 'Call', media: true },
  // One story of the AI daily digest: a glyph card (a story has no cover), opening the digest screen.
  ai_digest_story: { label: 'AI digest story' },
  // Code intelligence (product-hub internal): the review rules a repository is
  // held to, the repositories themselves, and one row per deployment
  // environment. Glyph cards like their siblings — none of the three has a
  // cover image, and a rule is read in the admin screen it links to.
  code_rule: { label: 'Code rule' },
  code_repo: { label: 'Repository' },
  code_deployment: { label: 'Deployment' },
  // The graph's own objects: one source file's public surface, one public
  // symbol, a near-duplicate cluster, and a pull request's blast radius.
  // Glyph cards for the same reason as their three siblings — none carries a
  // cover image, and each links to the admin screen that renders it in full.
  code_file: { label: 'Code file' },
  code_symbol: { label: 'Code symbol' },
  code_duplicate: { label: 'Duplicate code' },
  code_impact: { label: 'Change impact' },
  // A change set: pull requests across repositories declared as one change, with the ClickUp tasks and design
  // docs its pull requests are attached to. ONE card for it wherever a set is shown (chat, a design doc's page).
  change_set: { label: 'Change set' },
  // A page of the public website (pricing, product, legal, and every page the navigation lists), read live
  // from the data the page shows. A glyph card: a page has no cover of its own, and the card opens the page.
  site_page: { label: 'Website page', icon: ref => <SitePageGlyph iconName={refText(ref, 'icon_name')} /> },
  // What OpenFrame charges, read live from its billing: the plan in force, or one AI model's token exchange
  // rate. A glyph card; it opens the pricing page.
  openframe_price: { label: 'OpenFrame price' },
  // A vendor (product) of the OpenMSP directory. A glyph card; it opens the vendor's page there.
  vendor: { label: 'Vendor', icon: ref => <VendorGlyph title={ref?.title ?? ''} logoUrl={refText(ref, 'logo_url')} /> },
};
/**
 * A card type's icon: its SOURCE's, resolved exactly as the source's chip
 * resolves it (`resolveSourceIcon` over `SOURCE_ICON_NAMES`). One name per
 * source, one resolver, so a card and its chip always match.
 */
function sourceGlyph(docType: string): React.ReactNode {
  const { Icon } = resolveSourceIcon({ sourceRepo: defaultTableIdForDocumentType(docType), documentType: docType });
  return <Icon className="size-6" />;
}

function refGlyphRegistryEntries(): Record<string, ChatCardRegistryEntry> {
  return registryEntries(REF_GLYPH_CARD_CONFIGS, (config, docType) => {
    const glyph = config.icon ?? (() => sourceGlyph(docType));
    const cfg = config;
    return refHydratedEntry(docType, cfg.label, (displayRef, opts) =>
      cfg.media ? (
        <EntityMingoCard
          title={displayRef.title}
          description={displayRef.preview ?? undefined}
          cover={entityCover(
            displayRef.metadata?.videoPoster,
            opts.extras?.buildOgPlaceholderUrl?.(displayRef.title ?? '') ?? null,
          )}
          fallbackIcon={glyph(displayRef)}
          status={{ label: cfg.label, variant: 'grey' }}
          chatRef={displayRef}
          isNewTab={opts.isNewTab}
          actions={opts.actions}
          menuAriaLabel={`${cfg.label} actions`}
        />
      ) : (
        <GlyphChatCard chatRef={displayRef} icon={glyph(displayRef)} isNewTab={opts.isNewTab} actions={opts.actions} />
      ),
    );
  });
}

/** People-hub employee feeds hydrate from their EXISTING list APIs
 *  (`/api/what-i-shipped?ids=`, `/api/how-i-work?ids=`, `/api/prompts?ids=`) — entry-shaped rows
 *  (title / summary / author), not ChatRefs, hence the bespoke row→display
 *  mapping (the FAQ precedent). The destination comes from the ref (the
 *  server-resolved entry url) or, on a bare record, the host's
 *  `composeContentUrl` seam for the type. */
function fetchedEmployeeEntryDisplayRef(item: unknown, chatRef: ChatRef): ChatRef {
  const it = item as { title?: unknown; summary?: unknown; author?: { full_name?: unknown } | null };
  const title = typeof it?.title === 'string' && it.title.trim().length > 0 ? it.title.trim() : chatRef.title;
  const author = typeof it?.author?.full_name === 'string' ? it.author.full_name.trim() : '';
  const summary = typeof it?.summary === 'string' ? it.summary.trim() : '';
  const preview = [author, summary].filter(x => x.length > 0).join(' · ');
  return { ...chatRef, title, preview: preview.length > 0 ? preview : chatRef.preview };
}
const EMPLOYEE_ENTRY_CARD_CONFIGS: Record<string, GlyphCardConfig> = {
  what_i_shipped: { label: 'What I Shipped' },
  how_i_work: { label: 'How I Work' },
  ai_prompt: { label: 'Squawkbox' },
};
function employeeEntryRegistryEntries(): Record<string, ChatCardRegistryEntry> {
  return registryEntries(EMPLOYEE_ENTRY_CARD_CONFIGS, (cfg, docType) => ({
    label: cfg.label,
    bareInline: true,
    contentRefType: docType,
    skeleton: () => <MingoInfoCard loading title="" />,
    render: (item, chatRef, opts) => (
      <GlyphChatCard
        chatRef={fetchedEmployeeEntryDisplayRef(item, chatRef)}
        icon={sourceGlyph(docType)}
        isNewTab={opts.isNewTab}
        actions={opts.actions}
      />
    ),
  }));
}

function githubRegistryEntries(): Record<string, ChatCardRegistryEntry> {
  return registryEntries(GITHUB_CARD_CONFIGS, (cfg, docType) =>
    refHydratedEntry(docType, cfg.label, (displayRef, opts) => (
      <GitHubChatCard chatRef={displayRef} kind={cfg.kind} isNewTab={opts.isNewTab} actions={opts.actions} />
    )),
  );
}

type ProgramConfigKey = 'podcast' | 'webinar' | 'event';
interface ProgramCardConfig {
  label: string;
  configKey: ProgramConfigKey;
  contentRefType: string;
  /** Episodes and webinars have recordings; events do not. */
  disclosure?: ChatCardDisclosureKind;
}
const PROGRAM_CARD_CONFIGS: Record<string, ProgramCardConfig> = {
  podcast: {
    label: 'Podcast episode',
    configKey: 'podcast',
    contentRefType: 'podcast',
    disclosure: CHAT_CARD_DISCLOSURE.VIDEO,
  },
  webinar: {
    label: 'Webinar',
    configKey: 'webinar',
    contentRefType: 'webinar',
    disclosure: CHAT_CARD_DISCLOSURE.VIDEO,
  },
  event: { label: 'Event', configKey: 'event', contentRefType: 'event' },
};
function programRegistryEntries(): Record<string, ChatCardRegistryEntry> {
  return registryEntries(PROGRAM_CARD_CONFIGS, cfg => ({
    label: cfg.label,
    contentRefType: cfg.contentRefType,
    bareInline: true,
    disclosure: cfg.disclosure,
    skeleton: () => <ProgramCard loading size="sm" />,
    render: (item, chatRef, opts) => (
      <ProgramChatCard
        item={item}
        chatRef={chatRef}
        isNewTab={opts.isNewTab}
        actions={opts.actions}
        configKey={cfg.configKey}
        label={cfg.configKey.charAt(0).toUpperCase() + cfg.configKey.slice(1)}
        ogPlaceholder={opts?.extras?.buildOgPlaceholderUrl?.(item?.title ?? '') ?? null}
      />
    ),
  }));
}

type RoadmapCardType = 'roadmap_item' | 'delivery_item' | 'internal_task';
interface RoadmapEntryConfig {
  label: string;
  cardType: RoadmapCardType;
  contentRefType: string;
}
const ROADMAP_CARD_CONFIGS: Record<string, RoadmapEntryConfig> = {
  roadmap_item: { label: 'Roadmap item', cardType: 'roadmap_item', contentRefType: 'roadmap_item' },
  delivery_item: {
    label: 'Delivery item',
    cardType: 'delivery_item',
    contentRefType: 'delivery_item',
  },
  internal_task: {
    label: 'Internal task',
    cardType: 'internal_task',
    contentRefType: 'internal_task',
  },
};
function roadmapRegistryEntries(): Record<string, ChatCardRegistryEntry> {
  return registryEntries(ROADMAP_CARD_CONFIGS, cfg => ({
    label: cfg.label,
    contentRefType: cfg.contentRefType,
    bareInline: true,
    skeleton: () => <RoadmapCard loading size="sm" />,
    render: (item, chatRef, opts) => (
      <RoadmapChatCard
        item={item}
        chatRef={chatRef}
        isNewTab={opts.isNewTab}
        actions={opts.actions}
        cardType={cfg.cardType}
      />
    ),
  }));
}

/** Exported for the destination test, which walks every registered type. */
export const CHAT_CARD_REGISTRY: Record<string, ChatCardRegistryEntry> = {
  // ───────── ref-shaped types: hydrated via the type's `?ids=` card route ─────────
  ...githubRegistryEntries(),
  // Generic TOMBSTONE for entities a chat action deleted (ClickUp task
  // today; any deletable entity tomorrow). No fetch (nothing exists
  // server-side anymore), no navigation — the placeholder keeps the
  // thread's integrity (Teams/Slack "This message was deleted" pattern).
  deleted_data: {
    label: 'Deleted',
    bareInline: true,
    // A bare record carries no metadata (cards hydrate by id, and a
    // deleted entity has nothing to hydrate from), so every prop degrades to
    // null and the card renders its generic "Deleted item" tombstone. The
    // descriptor's `title` defaults to the raw cardId — suppress it so the
    // strikethrough line never shows an opaque id.
    render: (_item, chatRef) => (
      <DeletedDataCard
        title={chatRef.title && chatRef.title !== chatRef.id ? chatRef.title : null}
        entityLabel={(chatRef.metadata?.entity_label as string | undefined) ?? null}
        recoveryNote={(chatRef.metadata?.recovery_note as string | undefined) ?? null}
      />
    ),
  },
  // ───────── ref-only types (no list endpoint; the ChatRef IS the card) ─────────
  ...refGlyphRegistryEntries(),
  ...employeeEntryRegistryEntries(),
  slack_message: refHydratedEntry('slack_message', 'Slack message', (displayRef, opts) => (
    <SlackChatCard chatRef={displayRef} isNewTab={opts.isNewTab} actions={opts.actions} />
  )),
  // FAQ hydrates from its EXISTING public list API (`/api/faqs?ids=` —
  // also feeding related-content rails, so its base path must not move).
  // Rows are faq-shaped, not ChatRef-shaped, hence the bespoke row→display
  // mapping instead of `refHydratedEntry`.
  faq: {
    label: 'FAQ',
    bareInline: true,
    contentRefType: 'faq',
    skeleton: () => <MingoInfoCard loading title="" />,
    render: (item, chatRef, opts) => (
      <FaqChatCard chatRef={fetchedFaqDisplayRef(item, chatRef)} isNewTab={opts.isNewTab} actions={opts.actions} />
    ),
  },
  // Trust center — ONE record (`record://trust_center/main`) from the public
  // projection route; `extractCardItems` turns its object payload into the
  // single matched row. Destination is the public page unless the host
  // re-homes the type (`composeContentUrl` override).
  [TRUST_CENTER_DOCUMENT_TYPE]: {
    label: 'Trust center',
    bareInline: true,
    contentRefType: TRUST_CENTER_DOCUMENT_TYPE,
    skeleton: () => <MingoInfoCard loading title="" />,
    render: (item, chatRef, opts) => (
      <TrustCenterChatCard item={item} chatRef={chatRef} isNewTab={opts.isNewTab} actions={opts.actions} />
    ),
  },
  hubspot_ticket: refHydratedEntry('hubspot_ticket', 'HubSpot ticket', (displayRef, opts) => (
    <HubspotTicketChatCard chatRef={displayRef} isNewTab={opts.isNewTab} actions={opts.actions} />
  )),
  hubspot_ticket_anon: refHydratedEntry('hubspot_ticket_anon', 'HubSpot ticket (anon)', (displayRef, opts) => (
    <HubspotTicketChatCard chatRef={displayRef} isNewTab={opts.isNewTab} actions={opts.actions} />
  )),
  // Self tickets hydrate via the session-scoped `GET /api/tickets?ids=`
  // (`selfScopeFilter` ACL) instead of the generic endpoint — the self
  // config's searchFilter is deliberately fail-closed there. Same
  // ChatRef item shape (`buildHubspotTicketSelfRef` SSOT), same preset.
  hubspot_ticket_self: refHydratedEntry('hubspot_ticket_self', 'HubSpot ticket (self)', (displayRef, opts) => (
    <HubspotTicketChatCard chatRef={displayRef} isNewTab={opts.isNewTab} actions={opts.actions} />
  )),
  data_room_doc: refHydratedEntry('data_room_doc', 'Data-room doc', (displayRef, opts) => (
    <DataRoomDocChatCard chatRef={displayRef} isNewTab={opts.isNewTab} actions={opts.actions} />
  )),
  policy_doc: refHydratedEntry('policy_doc', 'Company policy', (displayRef, opts) => (
    <DataRoomDocChatCard chatRef={displayRef} isNewTab={opts.isNewTab} actions={opts.actions} />
  )),
  markdown: refHydratedEntry('markdown', 'Doc page (markdown)', (displayRef, opts) => (
    <DataRoomDocChatCard chatRef={displayRef} isNewTab={opts.isNewTab} actions={opts.actions} />
  )),
  // Body-synthesized video ids (`shortVideoId` content hashes / YouTube
  // ids) have no backing table row to fetch — ref-only by nature.
  video: {
    label: 'Video',
    bareInline: true,
    render: (_item, chatRef) => <ChatInlineVideoPill chatRef={chatRef} />,
  },
  ...financialRegistryEntries(),

  // ───────── content types: full rows from their public list APIs ─────────
  blog_post: {
    label: 'Blog post',
    contentRefType: 'blog_post_existing',
    bareInline: true,
    skeleton: () => <BlogCard loading size="sm" />,
    render: (item, chatRef, opts) => (
      <BlogChatCard
        item={item}
        chatRef={chatRef}
        isNewTab={opts.isNewTab}
        actions={opts.actions}
        ogPlaceholder={opts?.extras?.buildOgPlaceholderUrl?.(item?.title ?? '') ?? null}
        hasEmbeddedVideo={chatRef.metadata?.hasEmbeddedVideo === true}
      />
    ),
  },
  case_study: {
    disclosure: CHAT_CARD_DISCLOSURE.VIDEO,
    label: 'Case study',
    contentRefType: 'case_study',
    bareInline: true,
    skeleton: () => <CaseStudyCard loading size="sm" />,
    render: (item, chatRef, opts) => (
      <CaseStudyChatCard
        item={item}
        chatRef={chatRef}
        isNewTab={opts.isNewTab}
        actions={opts.actions}
        ogPlaceholder={opts?.extras?.buildOgPlaceholderUrl?.(item?.title ?? '') ?? null}
      />
    ),
  },
  design_doc: {
    label: 'Design doc',
    contentRefType: 'design_doc',
    bareInline: true,
    skeleton: () => <MingoInfoCard loading title="" />,
    render: (item, chatRef, opts) => (
      <DesignDocChatCard item={item} chatRef={chatRef} isNewTab={opts.isNewTab} actions={opts.actions} />
    ),
  },
  customer_interview: {
    disclosure: CHAT_CARD_DISCLOSURE.VIDEO,
    label: 'Customer interview',
    contentRefType: 'customer_interview',
    bareInline: true,
    skeleton: () => <CustomerInterviewCard loading size="sm" />,
    render: (item, chatRef, opts) => (
      <CustomerInterviewChatCard
        item={item}
        chatRef={chatRef}
        isNewTab={opts.isNewTab}
        actions={opts.actions}
        ogPlaceholder={opts?.extras?.buildOgPlaceholderUrl?.(item?.title ?? '') ?? null}
      />
    ),
  },
  product_release: {
    disclosure: CHAT_CARD_DISCLOSURE.VIDEO,
    label: 'Product release',
    contentRefType: 'product_release',
    bareInline: true,
    skeleton: () => <ProductReleaseCard loading size="sm" />,
    render: (item, chatRef, opts) => {
      // Embedder-provided builder wins; lib default fills in otherwise
      // (covers `coverImage`, `hasVideoCover`, `formattedDate` — the
      // three fields the compact `size='sm'` card actually reads).
      // Hub-side embedders still pass their richer builder via
      // `extras.buildProductReleaseCardProps` to get lg-only metadata
      // (badge color, changelog counts, etc.).
      const builder = opts?.extras?.buildProductReleaseCardProps ?? defaultBuildProductReleaseCardProps;
      return (
        <ProductReleaseChatCard
          item={item}
          chatRef={chatRef}
          buildProps={builder}
          isNewTab={opts.isNewTab}
          actions={opts.actions}
        />
      );
    },
  },
  ...programRegistryEntries(),
  investor_update: {
    disclosure: CHAT_CARD_DISCLOSURE.VIDEO,
    label: 'Investor update',
    contentRefType: 'investor_update',
    bareInline: true,
    skeleton: () => <InvestorUpdateCard loading size="sm" />,
    render: (item, chatRef, opts) => (
      <InvestorUpdateChatCard
        item={item}
        chatRef={chatRef}
        isNewTab={opts.isNewTab}
        actions={opts.actions}
        ogPlaceholder={opts?.extras?.buildOgPlaceholderUrl?.(item?.title ?? '') ?? null}
      />
    ),
  },
  onboarding_guide: {
    disclosure: CHAT_CARD_DISCLOSURE.VIDEO,
    label: 'Onboarding guide',
    contentRefType: 'onboarding_guide',
    bareInline: true,
    // "Display" affordance (verbatim guide body) instead of "Ask".
    displayAction: true,
    skeleton: () => <OnboardingGuideCard loading size="sm" />,
    render: (item, chatRef, opts) => (
      <OnboardingGuideChatCard
        item={item}
        chatRef={chatRef}
        isNewTab={opts.isNewTab}
        actions={opts.actions}
        ogPlaceholder={opts?.extras?.buildOgPlaceholderUrl?.(item?.title ?? '') ?? null}
      />
    ),
  },
  security_advisory: {
    label: 'Security story',
    contentRefType: 'security_advisory',
    bareInline: true,
    skeleton: () => <MingoInfoCard loading title="" />,
    render: (item, chatRef, opts) => (
      <SecurityStoryChatCard item={item} chatRef={chatRef} isNewTab={opts.isNewTab} actions={opts.actions} />
    ),
  },
  marketing_campaign: {
    label: 'Marketing campaign',
    contentRefType: 'marketing_campaign',
    bareInline: true,
    skeleton: () => <MingoInfoCard loading title="" />,
    render: (item, chatRef, opts) => (
      <CampaignChatCard item={item} chatRef={chatRef} isNewTab={opts.isNewTab} actions={opts.actions} />
    ),
  },
  ...roadmapRegistryEntries(),
};

/**
 * The human label a chat card shows for a document type, or `undefined` for an
 * unregistered type. `CHAT_CARD_REGISTRY` stays module-private; this accessor is
 * how a host pins its own label constants to the lib's by value in a test.
 */
export function chatCardLabel(docType: string): string | undefined {
  return CHAT_CARD_REGISTRY[docType]?.label;
}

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
  const onClickCapture = (e: React.MouseEvent<HTMLElement>) => {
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
 * A record's "Ask Mingo" (or "Display", for a type whose card displays its document) action, the same for its card
 * and its chip: `onDisplay` where the type displays and the host can, else `onDiscuss`, else none.
 */
export function recordDiscussAction(ref: ChatRef, handlers: RecordActionHandlers): CardDiscussAction | undefined {
  const useDisplay = !!CHAT_CARD_REGISTRY[ref.type]?.displayAction && (!!handlers.onDisplay || !!handlers.held);
  const run = useDisplay ? handlers.onDisplay : handlers.onDiscuss;
  if (!run && !handlers.held) return undefined;
  return {
    label: useDisplay ? 'Display' : 'Ask Mingo',
    icon: useDisplay ? <FileContentIcon size={20} /> : <AgentMark agent="mingo" className="size-5" />,
    run: () => run?.(ref),
    disabled: !run,
  };
}

/**
 * A record's menu actions in this chat: its "Ask Mingo"/"Display" row and whether the window opens tabs. THE one
 * builder, for the record's card (`ChatCardLoader`) and its chip (`RecordChip`), so the two always offer the same rows.
 */
export function recordMenuActions(
  ref: ChatRef,
  handlers: RecordActionHandlers,
  runtime: Pick<ChatRuntime, 'navigation'>,
): RecordMenuActions {
  return { discuss: recordDiscussAction(ref, handlers), newTab: runtime.navigation.opensTabs !== false };
}

// =============================================================================
// RecordAnchor and RecordChip — a record's link, and its chip in a sentence.
// =============================================================================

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

/**
 * A record chip's "⋯": the button that opens the record's menu, set in the chip's `trailing` slot (`InlineChip`), so
 * the name and its actions are one box. `label` names the record for the button's accessible name.
 */
function RecordChipMenu({ menuGroups, label }: { menuGroups: ActionsMenuGroup[]; label: string }) {
  const ariaLabel = `Actions for ${label}`;
  return (
    <ActionsMenuDropdown
      groups={menuGroups}
      triggerAriaLabel={ariaLabel}
      onCloseAutoFocus={event => event.preventDefault()}
      customTrigger={
        <Button
          variant="transparent"
          type="button"
          aria-label={ariaLabel}
          className="!h-auto !min-h-0 !w-auto !min-w-0 !p-0 align-[-0.2em] text-ods-text-secondary hover:bg-transparent hover:text-ods-text-primary"
        >
          <Ellipsis01Icon className="size-4" />
        </Button>
      }
    />
  );
}

export interface RecordChipProps {
  type: string;
  id: string;
  label: string;
  /**
   * The host's own page for the record (a route of the host's: the product's device or script page). Absent, the chip
   * opens the record where its card does (`useRecordDestination`); `null`, the host has no page for it.
   */
  href?: string | null;
  /** The record's name is still being read: the chip's own skeleton. */
  loading?: boolean;
}

/**
 * THE chip of a record in a sentence, the lib's and a host's alike: the name in the chat's one inline box
 * (`InlineChip`), opening the record through `RecordAnchor`. Its action, inside the same box: in an answer
 * (`MessageRecordLinkProvider`), the record's "⋯" menu, the same rows as its card (`recordMenuGroups`); for an attached
 * context item, a new-tab link where this window opens tabs (`navigation.opensTabs`). Outside a chat runtime (nothing to
 * route through), and for a record no page shows, it is drawn without a link.
 */
export function RecordChip(props: RecordChipProps) {
  const runtime = useChatRuntime();
  if (props.loading) return <InlineChip label="" loading />;
  if (!runtime) return <InlineChip label={props.label} />;
  return props.href === undefined ? <ResolvedRecordChip {...props} /> : <HostRecordChip {...props} href={props.href} />;
}

/** The lib's chip: the record opens where its card opens (the card's row query, so a chip beside its card adds none). */
function ResolvedRecordChip({ type, id, label }: RecordChipProps) {
  const runtime = useRequiredChatRuntime();
  // The message's own source part says where the record lives, as it does for its card: a row this platform cannot
  // read leaves the chip its link.
  const source = useMessageSourceOf(type, id);
  const url = source ? (sourceRowInputOf(source).externalUrl ?? null) : null;
  const { finalChatRef, hostRoute, isNewTab, path } = useRecordDestination({ type, id, title: label, url });
  const href = finalChatRef.url ?? null;
  return (
    <RecordChipBox
      record={finalChatRef}
      label={label}
      destination={recordLinkTargetOf({
        url: href,
        targetPlatform: finalChatRef.targetPlatform ?? null,
        path,
        hostRoute,
        isNewTab,
      })}
      runtime={runtime}
    />
  );
}

/** A host's chip: the record opens on the host's own page for it. */
function HostRecordChip({ type, id, label, href }: RecordChipProps & { href: string | null }) {
  const runtime = useRequiredChatRuntime();
  const target = href ? navLinkTarget(runtime, href, null, { hostRoute: isRelativeHref(href) }) : null;
  const destination =
    href && target
      ? {
          url: linkAddress(target, href),
          targetPlatform: null,
          path: null,
          hostRoute: target.hostRoute,
          isNewTab: target.isNewTab,
        }
      : null;
  return (
    <RecordChipBox
      record={{ type, id, title: label, url: destination?.url ?? null }}
      label={label}
      destination={destination}
      runtime={runtime}
    />
  );
}

function RecordChipBox({
  record,
  label,
  destination,
  runtime,
}: {
  record: ChatRef;
  label: string;
  destination: RecordLinkTarget | null;
  runtime: ChatRuntime;
}) {
  const handlers = useRecordActions();
  const inMessage = useInMessageRecordLink();
  const menuGroups = inMessage ? recordMenuGroups(record, recordMenuActions(record, handlers, runtime)) : undefined;
  const trailing = menuGroups ? (
    <RecordChipMenu menuGroups={menuGroups} label={label} />
  ) : !inMessage && destination && runtime.navigation.opensTabs !== false ? (
    <FloatingTooltip content="Open in new tab" side="top" as="span">
      <NavLinkAnchorViaRuntime
        href={destination.url}
        targetPlatform={destination.targetPlatform}
        hostRoute={destination.hostRoute}
        openIn="new-tab"
        aria-label="Open in new tab"
        className="text-inherit no-underline hover:text-ods-text-primary [&_svg]:inline [&_svg]:size-4 [&_svg]:align-[-0.2em]"
      >
        <ExternalLinkIcon />
      </NavLinkAnchorViaRuntime>
    </FloatingTooltip>
  ) : undefined;
  return (
    <InlineChip
      label={label}
      link={
        destination
          ? (content: ReactNode, anchor: InlineChipAnchor) => (
              <RecordAnchor
                destination={destination}
                className="text-inherit no-underline"
                ariaLabel={anchor.label}
                ariaHidden={anchor.hidden}
                tabIndex={anchor.hidden ? -1 : undefined}
              >
                {content}
              </RecordAnchor>
            )
          : undefined
      }
      trailing={trailing}
    />
  );
}

// =============================================================================
// ChatCardLoader — fetch + skeleton + render for fetch-mode entries.
// =============================================================================

interface ChatCardLoaderProps extends RecordActionHandlers {
  chatRef: ChatRef;
  extras?: ChatCardDispatchExtras;
}

/**
 * A fetched card with something to open below it: the kind's action in the card's footer row ("Watch video"), the
 * content below once opened; with no content on this record, the action's slot is kept unseen.
 */
function CardWithDisclosure({
  kind,
  content,
  card,
}: {
  kind: ChatCardDisclosureKind;
  content: ChatRef | null;
  card: (action: ReactNode) => ReactNode;
}) {
  const { action, panel } = useChatCardDisclosure(kind, content, { reserve: true });
  return (
    // Same 12px rhythm as the message renderer's block-sibling wrapper
    // (`my-3` in chat-message-enhanced) so card→player spacing matches
    // the spacing between any two hoisted blocks.
    <div className="grid min-w-0 grid-cols-1 gap-3">
      {card(action)}
      {panel}
    </div>
  );
}

/**
 * Generic fetch-mode card loader. Looks up the registry entry by
 * `chatRef.type`, fetches the full item via `useChatCardItem`, and
 * routes through skeleton / null / card-render.
 *
 * SINGLE URL-RESOLUTION POINT — same code path source chips already
 * had. Before render dispatch:
 *   - Pass the ref through `resolveSourceRowCTA` to compute the
 *     canonical `{href, targetPlatform}` through the host's composer
 *     (`composeContentUrl`), the one address rule.
 *   - Re-attach the resolved values onto the ref so EVERY downstream
 *     card — whether it renders an inner `<a>` from `href` prop
 *     (BlogCard, ProgramCard, …) or pulls `anchorProps` from
 *     `navLinkTarget` — sees the SAME canonical URL the
 *     chip would render.
 *
 * Eliminates the entire "chip works, inline card doesn't" class of bug.
 */
/**
 * Where a record opens, THE one answer for every surface that shows it: the card (`ChatCardLoader`) and the chip of a
 * record link in a sentence (`RecordChip`). It reads the record's row through the card's own query (`useChatCardItem`,
 * one TanStack entry per record, so a chip beside its card adds no request) and resolves the destination the source
 * chip resolves (`resolveCardDestination`). `chatRef` is the ref as known; the answer carries the resolved url,
 * platform and doc path, the row's title when the ref had none, the new-tab decision and whether the url is a route
 * of the host's own.
 */
export function useRecordDestination(chatRef: ChatRef) {
  const runtime = useRequiredChatRuntime();
  const entry = CHAT_CARD_REGISTRY[chatRef.type];
  // Hook order MUST be stable across renders — call the data hook
  // unconditionally regardless of entry mode. For non-fetch types the
  // `contentRefType` is empty so the hook returns `isLoading=false` and
  // `item=undefined`, which we ignore.
  const fetchEntry = entry && entry.contentRefType ? entry : null;
  // In a loading scope (the host itself still being read) the card draws its loading form and reads nothing: the
  // record it will show is not known yet, so its id may be empty.
  const inLoadingScope = useLoadingScope();
  const {
    item,
    isLoading: fetching,
    isError,
    isFetched,
    notFound,
  } = useChatCardItem<ChatCardItem>(fetchEntry?.contentRefType ?? '', fetchEntry && !inLoadingScope ? chatRef.id : '');
  const isLoading = inLoadingScope || fetching;

  // THE destination, decided in one place (`resolveCardDestination`): the source chip's resolver with the url the
  // server answers, on the ref or on the fetched row. Computed BEFORE `isNewTab` so the click sees the page it visits.
  const destination = resolveRecordDestination(recordRowOf({ chatRef, item: fetchEntry ? item : undefined }), runtime);
  const sourceRepo = chatRef.sourceRepo ?? defaultTableIdForDocumentType(chatRef.type);
  const clickupUrl = fetchEntry && typeof item?.clickupUrl === 'string' ? item.clickupUrl : null;
  const hrefResolvedChatRef: ChatRef = {
    ...chatRef,
    ...(sourceRepo ? { sourceRepo } : {}),
    ...(clickupUrl ? { clickupUrl } : {}),
    url: destination.url,
    targetPlatform: destination.targetPlatform,
    // The nav wrapper reads the path off the ref for in-app doc navigation.
    ...(destination.path ? { metadata: { ...(chatRef.metadata ?? {}), path: destination.path } } : {}),
  };

  // Title enrichment, same synthetic-ref gap as the href above: a record link (`record://type/id`) produces
  // `title: <id>` because the transport ships no ref metadata. Downstream consumers that read `ref.title` (most
  // visibly the "Ask Mingo" prompt, which would otherwise send "Tell me more about 86ad3qvv5") get the row's real
  // title once it loads. A ref that already carries a distinct title (its source part's) is untouched.
  const fetchedTitle = fetchEntry && item ? readFetchedCardTitle(item) : null;
  const finalChatRef: ChatRef =
    fetchedTitle && (!hrefResolvedChatRef.title || hrefResolvedChatRef.title === hrefResolvedChatRef.id)
      ? { ...hrefResolvedChatRef, title: fetchedTitle }
      : hrefResolvedChatRef;

  // The new-tab decision, ONCE (`resolveRecordDestination`, the rule every record surface uses), so the rendered
  // `<a target>` agrees with the runtime nav decision in `RecordNavWrap` + `executeNavigation`.
  const { hostRoute, isNewTab } = destination;
  const path = typeof finalChatRef.metadata?.path === 'string' ? finalChatRef.metadata.path : null;
  return { entry, fetchEntry, item, isLoading, isError, isFetched, notFound, finalChatRef, hostRoute, isNewTab, path };
}

/**
 * A record card's loading form: its type's skeleton inside the same chrome the loaded card has (the footer row, its
 * actions in their loading form), so the card does not change height when it loads. The loader draws it while it
 * fetches; `renderChatInlineEntityCard(ref, { loading: true })` draws it for a card whose row is not known yet (a
 * page of cards still being read), with no request.
 */
function ChatCardLoading({ chatRef, action }: { chatRef: ChatRef; action?: CardDiscussAction }) {
  const entry = CHAT_CARD_REGISTRY[chatRef.type];
  if (!entry) return null;
  const node = entry.skeleton?.() ?? null;
  const footerAction = entry.disclosure ? <ChatCardDisclosureButton kind={entry.disclosure} loading /> : undefined;
  return entry.bareInline ? (
    <>
      {node}
      {footerAction ? <span className="mt-1 flex items-center pl-0.5">{footerAction}</span> : null}
    </>
  ) : (
    <ChatCardWithDiscuss chatRef={chatRef} action={action} footerAction={footerAction} loading>
      {node}
    </ChatCardWithDiscuss>
  );
}

export function ChatCardLoader({ chatRef, onDiscuss, onDisplay, held, extras }: ChatCardLoaderProps) {
  const entry = CHAT_CARD_REGISTRY[chatRef.type];
  const { fetchEntry, item, isLoading, isError, isFetched, notFound, finalChatRef, hostRoute, isNewTab, path } =
    useRecordDestination(chatRef);
  const runtime = useRequiredChatRuntime();
  const source = useMessageSourceOf(chatRef.type, chatRef.id);
  if (!entry) return null;

  // The "Ask Mingo"/"Display" row of the card's "⋯" menu, the same action its chip offers (`recordDiscussAction`).
  const actions = recordMenuActions(finalChatRef, { onDiscuss, onDisplay, held }, runtime);

  const renderOpts: ChatCardRenderOptions = {
    extras,
    isNewTab,
    actions,
  };

  // Wrap EVERY rendered card with RecordNavWrap so the inner anchor's
  // primary click routes through the chat runtime (same handler as the
  // source chip). The card's `<a href={absolute}>` provides the visible
  // href for hover-preview / copy-link / modifier-click; the wrapper
  // intercepts the primary click and applies runtime nav rules.
  const navWrap = (children: ReactNode) => (
    <RecordNavWrap
      href={finalChatRef.url ?? null}
      path={path}
      targetPlatform={finalChatRef.targetPlatform ?? null}
      isNewTab={isNewTab}
      hostRoute={hostRoute}
    >
      {children}
    </RecordNavWrap>
  );
  // ONE render tail for both modes — bare-inline cards skip the discuss
  // wrapper; everything else gets the ChatCardWithDiscuss chrome. Kept
  // here (not per-branch) so the two paths can never drift on the
  // discuss-menu wiring.
  const finish = (node: React.ReactNode, footerAction?: React.ReactNode) =>
    entry.bareInline ? (
      <>
        {navWrap(node)}
        {footerAction ? <span className="mt-1 flex items-center pl-0.5">{footerAction}</span> : null}
      </>
    ) : (
      <ChatCardWithDiscuss chatRef={finalChatRef} action={actions.discuss} footerAction={footerAction}>
        {navWrap(node)}
      </ChatCardWithDiscuss>
    );
  if (!fetchEntry) {
    // Ref-only types (`deleted_data`, `video` — nothing exists server-side
    // to fetch): render straight from the record's descriptor.
    return finish(entry.render(undefined, finalChatRef, renderOpts));
  }
  if (isLoading) return <ChatCardLoading chatRef={finalChatRef} action={actions.discuss} />;
  if (!item) {
    // A 404 with the message's own source part: this host cannot read the record (a conversation read on another platform,
    // whose card route knows no such type), and the message says what it is and where it lives. That one answer makes the
    // card the record's link, the chip's rule. Anything else that left no row is a failure, source part or not, below.
    if (notFound && source) {
      return (
        // The record's chip, from the destination this loader already resolved (no second request for the row).
        <MessageRecordLinkProvider>
          <RecordChipBox
            record={finalChatRef}
            label={source.title ?? `${entry.label} ${chatRef.id}`}
            destination={recordLinkTargetOf({
              url: finalChatRef.url ?? null,
              targetPlatform: finalChatRef.targetPlatform ?? null,
              path,
              hostRoute,
              isNewTab,
            })}
            runtime={runtime}
          />
        </MessageRecordLinkProvider>
      );
    }
    // FAIL LOUD (explicit product decision 2026-08-13): a card that
    // cannot hydrate renders a VISIBLE error card — silent removal made
    // broken answers look fine. Three distinguishable states:
    if (isError) {
      // Transient fetch failure (auth blip, 5xx, rate limit).
      return <CardLoadFailure label={entry.label} id={finalChatRef.id} detail="Failed to load" />;
    }
    if (!isFetched) {
      // Query never ran — no list URL registered for this type / empty id.
      return <CardLoadFailure label={entry.label} id={finalChatRef.id} detail="Not loadable" />;
    }
    // Successful fetch, id absent — entity gone or the LLM invented the id.
    return <CardLoadFailure label={entry.label} id={finalChatRef.id} detail="Not found" />;
  }
  // Hero-video promotion, API-driven: when the FETCHED item carries a
  // playable video (ChatRef-shaped items via `metadata.videoUrl` /
  // `youtubeUrl` / `highlightVideoUrl`; content rows via the canonical
  // `custom_video_url` / `main_video_url` columns), render the video
  // section as a SIBLING below the compact card. NOT `<BlockCard>` —
  // that is a render-null sentinel only message/use-record-cards' SYNC
  // pre-scan understands; returned from inside this loader (post-fetch,
  // async) it renders nothing (the missing-videos regression,
  // 2026-08-13). The loader's output already lives in a hoisted
  // block-level sibling (`b-<key>`), so block content is legal here.
  // The kind the type declares (its slot is reserved even when this record has no content), else the first kind
  // whose content the record carries. Collapsed: the footer row carries the action, and the content opens below the
  // card only when asked (`chat-card-disclosure.tsx`).
  const kind = entry.disclosure ?? chatCardDisclosureOf(item, finalChatRef)?.kind;
  if (kind) {
    const content = CHAT_CARD_DISCLOSURES[kind].fromItem(item, finalChatRef);
    return (
      <CardWithDisclosure
        kind={kind}
        content={content}
        card={action => finish(entry.render(item, finalChatRef, renderOpts), action)}
      />
    );
  }
  return finish(entry.render(item, finalChatRef, renderOpts));
}

// =============================================================================
// Public dispatch entry points
// =============================================================================

/**
 * A video a reply embeds by its id alone. The player fetches `externalUrl` on mount, so from outside the app and the
 * host's own storage it is not played: a notice stands in its place, like a markdown image.
 */
function EmbeddedVideo({ chatRef, externalUrl }: { chatRef: ChatRef; externalUrl: string | null }) {
  const origins = useMediaOrigins();
  if (externalUrl && !isAppMediaUrl(externalUrl, origins)) {
    return <ExternalMediaNotice url={blockedMediaUrl(externalUrl, origins)} kind="video" label={chatRef.title} />;
  }
  return <ChatCardDisclosureRow kind={CHAT_CARD_DISCLOSURE.VIDEO} chatRef={chatRef} />;
}

/**
 * Render the chat-inline card for a record link (`record://<type>/<id>`).
 *
 * Single dispatch through `CHAT_CARD_REGISTRY`. The function mirrors the
 * hub's `renderChatInlineEntityCard` behavior:
 *   - Video-bearing refs return a `<BlockCard>` sentinel so the
 *     `chat-message-enhanced` pre-scan hoists the player out of the
 *     assistant paragraph.
 *   - Other refs render the compact card, optionally wrapped in a
 *     close-on-anchor-click span when `onClose` is supplied.
 */
export function renderChatInlineEntityCard(
  chatRef: ChatRef,
  options: RecordActionHandlers & {
    extras?: ChatCardDispatchExtras;
    /** The card's row is still being read by its host: draw the card's loading form, with no request. */
    loading?: boolean;
  } = {},
): React.ReactNode {
  const { onDiscuss, onDisplay, held, extras } = options;
  if (options.loading) return <ChatCardLoading chatRef={chatRef} />;

  const loader = (
    <ChatCardLoader chatRef={chatRef} onDiscuss={onDiscuss} onDisplay={onDisplay} held={held} extras={extras} />
  );

  // Embedded videos are SELF-DESCRIBING: the record id alone recovers the
  // playable URL (`decodeVideoMarkerId`), so the player renders on ANY
  // transport with zero refs/fetch. Undecodable ids (hallucinations) fall through to the loader → plain-text degrade.
  // Hero videos on FETCHED entity types (webinars, releases, …) are
  // handled post-fetch inside ChatCardLoader (`chatCardDisclosureOf`) — the
  // record's ref plays no part in either path.
  if (chatRef.type === 'video') {
    const decoded = decodeVideoMarkerId(chatRef.id);
    if (decoded) {
      const displayRef: ChatRef = {
        ...chatRef,
        title: chatRef.title && chatRef.title !== chatRef.id ? chatRef.title : 'Video',
        url:
          chatRef.url ??
          decoded.videoUrl ??
          (decoded.youtubeUrl ? `https://www.youtube.com/watch?v=${decoded.youtubeUrl}` : null),
        metadata: { ...(chatRef.metadata ?? {}), ...decoded },
      };
      // An `mp4-` id carries any https URL the reply put in it; `mux-` and
      // YouTube ids only ever reach their own fixed hosts.
      const externalUrl = chatRef.id.startsWith('mp4-') && decoded.videoUrl;
      return (
        <BlockCard inline={<ChatInlineVideoPill chatRef={displayRef} />}>
          <EmbeddedVideo chatRef={displayRef} externalUrl={externalUrl || null} />
        </BlockCard>
      );
    }
    return loader;
  }

  return loader;
}
