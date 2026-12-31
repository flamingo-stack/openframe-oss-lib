/**
 * Message processing utilities
 * Export all utilities for processing chat messages
 */

// Where an approval card renders: one rule, for the thread and for hosts that sort cards between their own footer and the
// flow.
export { approvalDisplaysInline } from './approval-display';

// Historical message processing
export { processHistoricalMessages, type ProcessHistoricalMessagesResult } from './process-historical-messages';

// Incomplete message state extraction
export { extractIncompleteTailState, isCompactingTail } from './extract-incomplete-message-state';
export {
  awaitsDecision,
  awaitsOtherTier,
  findLatestPendingId,
  isForeignReply,
  pendingApprovalIdOf,
  pendingOfferIdOf,
  threadForDisplay,
  withThreadAuthor,
  type ThreadAuthorNames,
} from './thread-display';
export {
  isTechnicianCreated,
  TICKET_CREATION_SOURCE,
  ticketHasReceipt,
  ticketReceiptMessage,
  ticketReceiptText,
  type ChatTicketReceipt,
} from './ticket-receipt';

// History <-> realtime reconciliation
export {
  mergeHistoryWithRealtime,
  computeHistoryPrepend,
  flattenMessagePagesChronological,
  maxPersistedStreamSeq,
  SYNTHETIC_REALTIME_ID_PREFIXES,
  type HistoryMergeInput,
  type HistoryPrependResult,
} from './history-merge';

// An email's live chunk has no envelope: its stored id, and the history read that holds it.
export { emailMessageIdOf, readHoldingEmails } from './email-chunk';

// Conversation-list wire client (`ChatRuntime.endpoints.chatConversationsUrl`)
export {
  createChatConversationsApi,
  type ChatConversationsApi,
  type ChatConversationStatus,
} from './chat-conversations-api';

// Tool call helpers
export { getCommandText } from './tool-call-helpers';

// Chat-side click + navigation helpers
export { CHIP_ACTION_BUTTON_CLASS } from './chip-action-class';
export { chatChipClass, type ChipClassOptions } from './chip-styles';
export {
  isModifierClick,
  stripSameOriginToPath,
  resolveExternalNavigation,
  type ExternalNavResolution,
} from './chat-nav-resolution';
// The unified navigation-execution primitive — single source of truth for
// new-tab/same-tab + internal/external + embed/host, through the host's
// `runtime.navigation.navigate`. Every surface routes through it.
export {
  executeNavigation,
  executeNavigationImperative,
  executeNewTabNavigation,
  type ExecuteNavigationClickArgs,
  type ExecuteNavigationImperativeArgs,
  type NavClickEvent,
} from './execute-navigation';
export {
  computeIsNewTab,
  navLinkTarget,
  type NavLinkTarget,
  type NavOpenIn,
  newTabAnchorAttrs,
  buildAnchorProps,
} from './nav-anchor-props';
export { isCrossOriginUrl } from './is-cross-origin-url';
export { isRelativeHref, newTabFeatures, newTabRel, type NewTabRel } from './new-tab-rel';
export { decideNewTab, type DecideNewTabInput } from './decide-new-tab';

// Embed-surface auth moved to `utils/` (embed-proxy-auth-storage /
// embed-authed-fetch) — import the Embed* names from
// `@flamingo-stack/openframe-frontend-core/utils`.

// Pure content helpers
export { SCROLL_ANCHOR_WIRE_KEY } from './scroll-anchor';
export { SCROLL_ANCHOR, type ScrollAnchor } from '../types/message.types';
export {
  AUTO_CONTINUATION_DIRECTIVE_PREFIX,
  buildAutoContinuationDirective,
  type BuildAutoContinuationOptions,
} from './auto-continuation-directive';

// Slash-command + dispatch (lib-portable subset)
export {
  type WireCommandOverride,
  parseWireCommandOverride,
  sanitizeTitleForChat,
  formatSingularLookupInvocation,
  type CommandOverride,
  extractEntityIdFilter,
  buildDiscussAddendum,
} from './slash-dispatch-utils';

// Chat-attachment markdown: the bubble's form of a `file` part, and the escape for a file name (the attachment
// itself is chat-protocol/attachment.ts).
export { escapeMarkdownInline, CHAT_ATTACHMENT_VIEW_URL_PREFIX_REGEX_ESCAPED } from './chat-attachment-markdown';

// External app deep-links (chat surfaces)
export { clickupTaskUrl } from './external-app-urls';

// Agent status → color scheme
export { type ColorScheme, getStatusColorScheme } from './agent-status-message';

// ClickUp task-type label + canonical custom_item_id map
export { getTaskTypeLabel, CUSTOM_ITEM_ID } from './clickup-task-type-utils';

// Compact-card class constants + safe-href guard
export {
  COMPACT_CARD_OUTER,
  COMPACT_CARD_OUTER_STATIC,
  COMPACT_CARD_SKELETON_OUTER,
  COMPACT_CARD_IMAGE_SLOT,
  COMPACT_CARD_SKELETON_IMAGE_SLOT,
  COMPACT_CARD_ICON_SLOT,
  COMPACT_CARD_TEXT_COL,
  COMPACT_CARD_TITLE_ROW,
  COMPACT_CARD_META_ROW_BOX,
  COMPACT_CARD_TITLE,
  COMPACT_CARD_SUBTITLE,
  COMPACT_CARD_SUMMARY,
  COMPACT_CARD_META_ROW,
  COMPACT_CARD_ROW_FILLER,
} from './compact-card-classes';
export { safeHref } from '../../../utils/url-safety';

// Icons: what a name draws is decided ONLY in `icon-refs` (`iconRefFor`); `icon-library` and `icon-registry` draw it.
export { getIconComponent, getDynamicIcon, type DynamicIconSize } from './icon-registry';
// Library icon resolver — `icons-v2-generated`-backed, shared by the chat
// empty-state chips, the slash-command autocomplete, AND the admin icon picker
// (`ICON_OPTIONS`), so picked icons always display.
export { resolveIcon, findIcon, ICON_OPTIONS, type IconOption } from './icon-library';
export {
  ICON_ALIASES,
  ICON_REGISTRY,
  normalizeIconKey,
  iconRefFor,
  brandLogoRefForName,
  type IconVariant,
} from './icon-refs';
export { type IconComponent } from './icon-loading';
export {
  SOURCE_ICON_NAMES,
  getSourceIconName,
  SOURCE_LABELS_BY_TABLE,
  getSourceLabel,
  DEFAULT_DOCUMENT_TYPE_TO_TABLE_ID,
  defaultTableIdForDocumentType,
} from '../../../utils/source-icons';
export {
  type SourceRowInput,
  type SourceRowContext,
  type SourceRowCTA,
  resolveSourceRowCTA,
  resolveSourceIcon,
} from './source-row-cta';

// Where a card opens.
export { resolveCardDestination, type CardDestination, type CardDestinationInput } from './card-destination';

// The ONE "Ask Mingo" prompt builder — shared by the SSE adapter, the NATS
// adapter, and hosts that inject their own Mingo state (openframe-frontend).
export { buildDiscussPrompt, type DiscussPromptRef, type BuildDiscussPromptOptions } from './discuss-ref-prompt';

export * from './scripted-stream';

// OpenFrame (Mingo, Fae) attachments: the client's checks, and what the tiles and tray say (copy, counter, Send gate).
export * from './openframe-attachment-validation';
export * from './openframe-attachment-view';
