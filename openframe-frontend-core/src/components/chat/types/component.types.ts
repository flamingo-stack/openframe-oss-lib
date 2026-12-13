/**
 * Component prop types
 */

import type { ComponentType, HTMLAttributes, ReactNode, TextareaHTMLAttributes } from 'react';
import type {
  OpenFrameAttachmentItem,
  OpenFrameAttachmentProfile,
  OpenFrameMessageAttachment,
} from '../../../chat-protocol/attachment-profiles';
import type {
  ChatMessage,
  ChatMessageMetadata,
  ChatPart,
  OpenFrameTicketFilesReceipt,
} from '../../../chat-protocol/chat-message';
import type { ChatPlaybookOption } from '../../../chat-protocol/playbook';
import type { ActionsMenuGroup } from '../../ui/actions-menu';
import type { AvatarStackPerson } from '../../ui/avatar-stack';
import type { ChatRef } from '../chat-ref.types';
import type { MspOrganizationCardProps } from '../msp-organization-card';
import type { ChatUsagePanelData } from '../usage/chat-usage';
import type { ApprovalBlockVariant, AssistantType, AuthorType, ChatAppearance, ConnectionStatus } from './chat.types';
import type { ChatContextItem } from './context-item.types';
import type { AskOptionData, ChatMessageActions, ToolExecutionData } from './message.types';

/**
 * Anchor component supplied by the host (or the lib's
 * `NavLinkAnchorViaRuntime`) for markdown links. Receives at minimum
 * `href` / `className` / `children` — what react-markdown's anchor
 * passes. The lib's call site spreads its `rest` via `any`, so
 * implementations are free to declare additional optional routing
 * props (e.g. `path`, `targetPlatform`) without TS forcing the host's
 * NavLinkAnchor prop type to know about them.
 */
export type NavLinkAnchorComponent = ComponentType<{
  href: string;
  className?: string;
  children?: ReactNode;
}>;

// ========== Chat Container Props ==========

export interface ChatContainerProps extends HTMLAttributes<HTMLDivElement> {
  children?: ReactNode;
}

// ========== Chat Header Props ==========

export interface ChatHeaderTicketInfo {
  title: ReactNode;
  meta?: ReactNode;
  status?: string;
  /** Lifecycle (custom-status) display name. */
  statusName?: string;
  /** Lifecycle (custom-status) hex color, used when the kind isn't canonical. */
  statusColor?: string;
  /** Lifecycle (custom-status) kind — drives canonical-vs-color styling. */
  statusKind?: string;
}

export interface ChatHeaderProps extends HTMLAttributes<HTMLDivElement> {
  userName?: string;
  /** Accepted for API compatibility but NOT rendered today — the header shows
   *  the name and the connection line only. Wiring it in adds a second line to
   *  every consumer's header, so it is a deliberate design decision, not a
   *  cleanup. */
  userTitle?: string;
  userAvatar?: string;
  userIcon?: ReactNode;
  onSettingsClick?: () => void;
  onNewChat?: () => void;
  onClose?: () => void;
  onBack?: () => void;
  showNewChat?: boolean;
  connectionStatus?: ConnectionStatus;
  serverUrl?: string | null;
  headerActions?: ReactNode;
  ticketInfo?: ChatHeaderTicketInfo;
  /**
   * Drop the default `max-w-ods-content-narrow` (= 600px) constraint so
   * the header fills the entire parent width. Use for chat dialogs
   * embedded in narrow side panels (e.g. the multi-platform-hub
   * `<GlobalAskAI>` panel) where the 600px column would float in the
   * middle of a 720px panel and look misaligned vs the full-width
   * input + content area.
   *
   * Default `false` — preserves the existing centered-narrow layout
   * for legacy consumers.
   */
  fullWidth?: boolean;
  /**
   * Drop the default card chrome (bg, border, shadow, ring, rounded) so
   * the header blends with its container. Use when the host shell is
   * already a floating card and the header would otherwise look
   * card-in-card (e.g. inside a `Drawer` with `flush`).
   *
   * Default `false` — preserves the existing card look.
   */
  bare?: boolean;
  /**
   * Render a skeleton placeholder in place of the user identity row
   * (avatar/icon + name + server line) while the host is still
   * resolving the assistant/connection data. The skeleton blocks match
   * the real layout's dimensions (64px round avatar, `text-h3` name,
   * `text-h4` server line) so there is no layout shift when the content
   * swaps in.
   *
   * Default `false` — renders the resolved identity row.
   */
  isLoading?: boolean;
  /**
   * MSP organization branding section (logo + "Your IT is managed by {name}"
   * + website link) rendered beneath the identity row, inside the header
   * card. Intended for the home chat screen; `ticketInfo` takes precedence
   * over it — on open-chat screens that slot shows the ticket details row.
   */
  mspOrganization?: MspOrganizationCardProps;
  /**
   * Render a skeleton in the MSP organization slot while the host is still
   * resolving tenant info, so the header doesn't shift when the section
   * appears. Like `mspOrganization`, ignored when `ticketInfo` is set.
   */
  isMspLoading?: boolean;
}

// ========== Connection Indicator Props ==========

export interface ConnectionIndicatorProps {
  status: ConnectionStatus;
}

// ========== Chat Message Enhanced Props ==========

export interface ChatMessageEnhancedProps extends HTMLAttributes<HTMLDivElement> {
  role: ChatMessage['role'];
  /** The message: its ordered parts. The memo compares this array by reference. */
  parts: ChatPart[];
  name?: string;
  assistantType?: AssistantType;
  authorType?: AuthorType;
  /** Whose words are the viewer's own, for a thread where two kinds of people
   *  write (`ChatMessageList.selfAuthorType`). Omit and every `user` turn is
   *  the viewer's own. */
  selfAuthorType?: AuthorType;
  /** Write the speaker's name on the agent's turn and the viewer's own bubble
   *  too (`ChatMessageList.nameEveryTurn`). Default false. */
  nameEveryTurn?: boolean;
  /** Viewer variant for approval blocks in this message's parts.
   *  `'admin'` (default) = full command block; `'client'` = end-client
   *  (Fae desktop app) title-only card. Forwarded to
   *  the one approval card, ApprovalBatchMessage. */
  approvalVariant?: ApprovalBlockVariant;
  /** Visual generation of the row. Omit to inherit the thread's
   *  (`ChatMessageList.appearance`); `classic` outside a list. */
  appearance?: ChatAppearance;
  assistantIcon?: ReactNode;
  avatar?: string | null;
  timestamp?: Date;
  showAvatar?: boolean;
  isTyping?: boolean;
  /** What this message's controls do. Parts hold no callbacks. A stable object: the message memo compares it by
   *  reference. Omit to draw its cards read-only. */
  actions?: ChatMessageActions;
  /** The approval tiers drawn while pending (`approvalDisplaysInline`). `undefined` draws every tier. */
  displayApprovalTypes?: readonly string[];
  /** The stages of the turn (`metadata.progress`), drawn as one-line rows above its parts. */
  progress?: ChatMessageMetadata['progress'];
  /** The stream ended with no completion signal (`metadata.finishReason`): what it said stays, over a notice. */
  interrupted?: boolean;
  /**
   * Entity-context items attached to this (user) message. When present the
   * bubble renders a read-only chip strip beneath its text (Figma node
   * 31:28709). Resolved from `metadata.contextItems` by the host.
   */
  contextItems?: ChatContextItem[];
  /**
   * Lead-icon resolver for the context chips (maps an item to its entity-type
   * glyph). Optional — chips render label-only when omitted.
   */
  resolveContextIcon?: (item: ChatContextItem) => ReactNode;
  /**
   * Host renderer that REPLACES the default label-only context chip for an
   * attached item with a self-fetching entity chip — so a user's manually
   * attached context renders IDENTICALLY to an inline record link
   * (same live name resolution, same link). Mirror of `renderRecordChip`, but
   * for the `contextItems` strip instead of inline links. Return `null` for an
   * item the host can't render → the lib falls back to the label pill. Keep the
   * function identity stable (module const / `useCallback`) so the message memo
   * holds across streaming chunks.
   */
  renderContextItem?: (item: ChatContextItem) => ReactNode;
  /**
   * Host renderer for the chip of a record link in a message (`[Patch script](record://script/<id>)`,
   * `chat-protocol/record-link.ts`): given the record's type and id and `label`, the name the link shows, return the
   * host's chip for that type, typically a SELF-FETCHING one with a link to the record. The lib stays data-agnostic:
   * it knows nothing about entity types or how to fetch them. Return null/undefined for a type the host has no chip
   * for → the lib draws its own (`RecordChip`). SEPARATE from `contextItems` (the user's own attachments). Keep the
   * function identity stable (e.g. a module const or `useCallback`) so the message memo holds across streaming chunks.
   */
  renderRecordChip?: (record: { type: string; id: string; label: string }) => ReactNode;
  /**
   * Host-provided renderer for inline entity cards (v6.1 §B.2.7 — DRY
   * duplications #2). The OSS-lib delegates all entity-specific rendering
   * (type→icon mapping, hover-card chrome, action buttons, slash-command
   * gating) to the host so the library stays free of app-specific
   * knowledge.
   *
   * Return `null` for any ref the host can't render — the renderer falls
   * back to plain text title-only.
   */
  renderEntityCard?: (reference: ChatRef) => ReactNode;
  /**
   * Host-provided anchor component for markdown links. When supplied, the
   * `<a>` override in the markdown renderer delegates to this component
   * so the host's unified click rule (e.g. `useNavLinkViaRuntime`) owns routing
   * for every link in the message — same-origin → soft RSC nav,
   * cross-origin → new tab, modifier-clicks defer to the browser.
   *
   * Implemented as a component (not a callback) so the host can call its
   * own routing hooks (`useRouter`, doc-tree context, etc.) inside the
   * rendered link. When unset, the OSS-lib falls back to a built-in
   * cross-origin heuristic (same-tab same-origin + `target="_blank"`
   * cross-origin) — duplicated logic, kept for back-compat with hosts
   * that haven't migrated to the prop yet.
   *
   * record links are still intercepted by the override BEFORE this
   * component runs, so the host need not handle them.
   *
   * Implementations MAY declare additional optional props (e.g.
   * `path`, `targetPlatform` on `NavLinkAnchorViaRuntime`) — react-markdown
   * passes its anchor `rest` props via spread, so undeclared extras
   * simply default to undefined on the receiver.
   */
  NavLinkAnchor?: NavLinkAnchorComponent;
  /** The files an OpenFrame (Mingo, Fae) user message carries (`metadata.openframeAttachments`): file tiles, then an
   *  image grid, under the bubble. Hub file parts are separate (drawn inside the bubble). */
  openframeAttachments?: readonly OpenFrameMessageAttachment[];
  /** A sent OpenFrame file was clicked (any file that does not open in the lightbox). */
  onOpenAttachment?: (attachment: OpenFrameMessageAttachment) => void;
  /** The picture of a sent OpenFrame image that has none of its own (see `OpenFrameChatAttachments`). */
  resolveAttachmentPreview?: (attachment: OpenFrameMessageAttachment) => Promise<string>;
  /** The row is a ticket receipt (`metadata.openframeTicketFiles`): one centred chip, in both appearances. */
  openframeTicketFiles?: OpenFrameTicketFilesReceipt;
}

// ========== Chat Message List Props ==========

export interface ChatMessageListProps extends HTMLAttributes<HTMLDivElement> {
  messages: ChatMessage[];
  dialogId?: string;
  /** The thread is still loading: the list draws its own loading state. Inside a `LoadingScope` it does so whatever
   *  this says. */
  isLoading?: boolean;
  /** The reader's limit: how many messages the host reads for the thread, so the loading state draws exactly that
   *  many rows. Default `CHAT_MESSAGE_LIST_SKELETON_MESSAGES` (a typical thread, for a host that reads with no limit). */
  pageSize?: number;
  /** The loading state top-anchors its rows and clips them, so a fixed-height host box reads as "the whole panel is
   *  loading" and never grows a scrollbar. Default `false` (rows bottom-anchored like the loaded thread). */
  fill?: boolean;
  isTyping?: boolean;
  /** The message `isTyping` is about, when the transport names it: a card's answer continues the card's message, which a
   *  newer answer may have followed. Unset or null, the last message. */
  writingMessageId?: string | null;
  /** The line shown beside the pending-turn loader: what the turn is doing right
   *  now ("Searching 28 sources"). Omitted, the loader cycles its generic phrases. */
  typingMessage?: string;
  smoothScroll?: boolean;
  autoScroll?: boolean;
  /** `overscroll-behavior: contain` on the scroller (default true) — stops
   *  wheel/touch scroll from chaining to the page at the thread's edges (the
   *  deck / drawer need this). Passive in-page demo chats set `false` so the
   *  page keeps scrolling normally over the non-interactive thread. */
  overscrollContain?: boolean;
  /** Deterministic stick-to-bottom for PASSIVE scripted replays (the in-page
   *  Fae/Mingo demos). Whenever the scroll HEIGHT changes — a streamed token
   *  grows the thread, or a new conversation replaces it — the scroller is
   *  hard-snapped to its full height, so the newest streamed line is always
   *  visible even though no human is at the keyboard. Unlike `autoScroll` (the
   *  library's smart follow, which only tracks while the viewer is "at bottom"
   *  and is unreliable for an assistant-only stream from a cold, non-bottom
   *  mount), this pins on real growth without that gate. A same-height idle
   *  re-render does NOT re-pin, so once the stream settles the viewer can freely
   *  scroll up. Pair with `autoScroll={false}` so the library's spring doesn't
   *  run in parallel. */
  pinBottom?: boolean;
  showAvatars?: boolean;
  /** Same `fullWidth` semantics as `ChatHeaderProps.fullWidth` — drops
   *  the inner content wrapper's `max-w-ods-content-narrow` so messages
   *  fill the entire scroller width. Preferred over `contentClassName=
   *  "!max-w-none"` for new consumers (clearer intent, no
   *  `!important` specificity wrestling). */
  fullWidth?: boolean;
  /** @deprecated Prefer `fullWidth` for the full-panel-width use case.
   *  This prop remains supported for callers that need a NON-binary
   *  override (custom max-w value, etc.). */
  contentClassName?: string;
  /**
   * The thread fades out over the scroller's last {@link CHAT_THREAD_FADE_PX} px, into
   * what stands under it (a composer), as a page fades under a floating dock; the end
   * of the content is padded by as much, so the last message clears the fade when
   * scrolled to the end. Default `false`.
   */
  fadeEnd?: boolean;
  assistantType?: AssistantType;
  /** Viewer variant for approval blocks in every rendered message (incl. the
   *  sticky pending-approvals footer). `'admin'` (default) = full command
   *  block; `'client'` = end-client (Fae desktop app) title-only card. Set to
   *  `'client'` ONLY on true end-client surfaces — admin views of a Fae
   *  dialog (tickets dialog client tab) keep the default. */
  approvalVariant?: ApprovalBlockVariant;
  /** The `authorType` whose turns are the viewer's own: a bubble on the right.
   *  Every other person's turn (a `user` row of another author type) reads as
   *  an incoming reply, with their face and name. Omit where every `user` row
   *  is the viewer's (Mingo: the admin's own turns arrive as `admin`); the Fae
   *  client passes `'user'`, so a technician (`admin`) answers from the left. */
  selfAuthorType?: AuthorType;
  /** Write the speaker's name on every turn: the agent's and the viewer's own
   *  bubbles too, not only another person's. For a thread of several parties
   *  — a ticket, where the end user, the agent and any number of technicians
   *  (all `admin`) write — so who said what is information. Default false: a
   *  two-party thread (Mingo, the Fae client) is told apart by its faces. */
  nameEveryTurn?: boolean;
  /** Visual generation of the whole thread, blocks included. Default
   *  `classic`; the Fae client passes `v2`. See `ChatAppearance`. */
  appearance?: ChatAppearance;
  assistantIcon?: ReactNode;
  /** What the messages' controls do. Forwarded verbatim to every message's ChatMessageEnhanced. */
  actions?: ChatMessageActions;
  /** The approval tiers drawn while pending. Forwarded verbatim to every message's ChatMessageEnhanced. */
  displayApprovalTypes?: readonly string[];
  // Infinite scroll for loading older messages
  hasNextPage?: boolean;
  isFetchingNextPage?: boolean;
  onLoadMore?: () => void;
  /** Lead-icon resolver for per-message context chips (maps a context item to
   *  its entity-type glyph). Forwarded to every message's ChatMessageEnhanced. */
  resolveContextIcon?: (item: ChatContextItem) => ReactNode;
  /** Host renderer that REPLACES the default context chip with a self-fetching
   *  entity chip (so attached context renders like an inline mention).
   *  Forwarded verbatim to every message's ChatMessageEnhanced. */
  renderContextItem?: (item: ChatContextItem) => ReactNode;
  /** Host renderer for the chip of a record link. Forwarded verbatim to every
   *  message's ChatMessageEnhanced; returns a self-fetching chip per type. */
  renderRecordChip?: (record: { type: string; id: string; label: string }) => ReactNode;
  /** Host-provided renderer for inline entity cards. Forwarded verbatim
   *  to every message's ChatMessageEnhanced. v6.1 §B.2.7. */
  renderEntityCard?: (reference: ChatRef) => ReactNode;
  /**
   * Content owned by ONE message, rendered directly beneath it.
   *
   * For anything whose subject is that specific answer rather than the thread —
   * the source chips a Guide answer cites, today. Rendering such content once at
   * the bottom of the thread instead is a quiet lie in a multi-answer
   * conversation: it attributes the newest answer's sources to whichever answer
   * the reader is actually looking at.
   *
   * Return `null` for messages that own nothing. Hidden and pending-placeholder
   * messages never reach it — they do not render at all.
   */
  renderAfterMessage?: (message: ChatMessage, index: number) => ReactNode;
  /** Host-provided anchor for markdown links. Forwarded verbatim to every
   *  message's ChatMessageEnhanced. Owns the unified click rule
   *  (same-origin soft nav, cross-origin new tab). */
  NavLinkAnchor?: NavLinkAnchorComponent;
  /** A sent OpenFrame file was clicked: forwarded to every message (see `ChatMessageEnhancedProps`). */
  onOpenAttachment?: (attachment: OpenFrameMessageAttachment) => void;
  /** The picture of a sent OpenFrame image that has none of its own: forwarded to every message. */
  resolveAttachmentPreview?: (attachment: OpenFrameMessageAttachment) => Promise<string>;
}

export interface ChatMessageListRef {
  scrollToBottom: (smooth?: boolean) => void;
  getScrollPosition: () => { scrollTop: number; scrollHeight: number; clientHeight: number };
  setScrollPosition: (position: { scrollTop: number }) => void;
}

// ========== Chat Input Props ==========

/** Action ids — the dispatch BEHAVIORS exposed by a slash command's UI
 *  affordances. The host (e.g. multi-platform-hub) owns the mapping
 *  from id → input-buffer mutation:
 *
 *   - `browse`  : submit `/<id>` bare → top-N items / canonical doc.
 *   - `search`  : prefill `/<id> ` → user types FTS query.
 *   - `find`    : prefill `/<id> ""` (cursor between quotes) → singular
 *                 lookup (ILIKE).
 *   - `display` : prefill `/<id> display ""` (cursor between quotes) →
 *                 server-side intercept reads the matched row's raw
 *                 markdown body verbatim into the chat (no LLM turn).
 *
 *  Mirrors the server-side `SlashCommandActionId` union; kept as a
 *  string-literal union (not enum) so JSON wire shape is stable. */
export type SlashCommandActionId = 'browse' | 'search' | 'find' | 'display';

/** Resolved action affordance — `label` is ALWAYS populated by the
 *  server (override OR default). The OSS-lib renders directly without
 *  label-resolution branching — single source of truth lives in the
 *  hub's `slash-commands-config.ts`. */
export interface SlashCommandSummaryAction {
  id: SlashCommandActionId;
  label: string;
}

export interface SlashCommandSummary {
  id: string;
  description: string;
  /** Optional `[arg-name]` hint shown after the command id in autocomplete,
   *  e.g. `/podcasts [title or id]`. Per 2026 best practice (Codex CLI /
   *  Claude Code SDK argument-hint frontmatter). */
  argumentHint?: string;
  /** Opaque source id (e.g. `'podcasts'`, `'clickup-roadmap'`) — resolved
   *  by the consumer-provided `resolveSourceIcon` callback into an icon
   *  so the autocomplete row carries the same visual identity as the
   *  empty-state chip. When the resolver returns undefined OR this
   *  field is missing, the row renders without an icon (fallback). */
  primarySourceId?: string;
  /** Human-readable command label (e.g. "My Tickets", "Product Releases").
   *  When set, the dropdown row renders this as the bold heading instead
   *  of the raw `primarySourceId` slug. Single source of truth: same
   *  field that backs the empty-state chip's title. Falls back to the
   *  `primarySourceId` slug when undefined. */
  label?: string;
  /** Action affordances declared by the server-side registry. The
   *  dropdown row renders one button per entry, in array order. Empty
   *  array = no buttons (degenerate; servers should always declare
   *  ≥1 action). Single source of truth — same array drives the
   *  empty-state chip on the host side via the synchronous registry. */
  actions: SlashCommandSummaryAction[];
  /** Icon-registry key — drives both the empty-state chip glyph AND the
   *  autocomplete dropdown row glyph. Optional; falls back to the
   *  `primarySourceId`-based resolution when missing. */
  iconName?: string;
  /** Admin-UI bucket id. */
  category?: string;
  /** Empty-state chip-grid sort key. Undefined = NOT a chip (utility /
   *  thematic command — autocomplete dropdown only). Lower = earlier. */
  displayOrder?: number;
  /** The playbook's address (`/release-email`). */
  ref?: string;
  /** The kind of record the command takes after it, in words ("release"). A space after such a command searches them. */
  recordType?: string;
  /** Where that record comes from: a content source of the hub, or an OpenFrame record type (`device`). */
  recordSource?: string;
}

/** Icon + label pair returned by the consumer's `resolveSourceIcon`. The
 *  Icon is a React component (lucide-react or UI-Kit shape); the label
 *  is the human-readable source name (e.g. "Podcasts", "ClickUp Roadmap"). */
export interface SlashCommandSourceMeta {
  Icon: ComponentType<{ className?: string }>;
  label: string;
}

export interface SlashCommandsProp {
  /** Server-side fetch — typically wraps `GET /api/docs/commands`. The hub
   *  provides this; the OSS-lib has no knowledge of hub route paths. The
   *  chat source is resolved server-side from the calling deployment, so
   *  this callback does NOT take a `source` parameter — passing one would
   *  let a tampered client request a different platform's commands. */
  fetchCommands: (prefix: string, signal?: AbortSignal) => Promise<SlashCommandSummary[]>;
  /** Optional: resolve a `primarySourceId` to an icon + label pair so the
   *  autocomplete row carries the same visual identity as the empty-state
   *  chip for that source. The host provides this by looking up the
   *  table's icon name and resolving to a React component. Returns
   *  undefined for unknown ids; the row falls back to no-icon rendering. */
  resolveSourceIcon?: (sourceId: string) => SlashCommandSourceMeta | undefined;
  /** Generic action handler — fires when the user clicks any of the
   *  command's declared action buttons (Recent / Search / Find / …).
   *  The host owns the mapping from `actionId` to the chat-input-ref
   *  mutation:
   *    - 'browse' → `chatInputRef.current.submit(`/${cmd.id}`)`
   *    - 'search' → `chatInputRef.current.setValue(`/${cmd.id} `)`
   *    - 'find'   → `chatInputRef.current.setValueAndCursor(...)`
   *  When undefined, no action buttons are rendered (the row is still
   *  clickable for the default select behavior). */
  onAction?: (cmd: SlashCommandSummary, actionId: SlashCommandActionId) => void;
  /** Find the record typed after a command that takes one. Absent: what is typed after it is only text. */
  searchRecords?: (
    cmd: SlashCommandSummary,
    query: string,
    signal?: AbortSignal,
  ) => Promise<readonly ChatPlaybookOption[]>;
  /** A record was picked for a command. True: the host wrote it in the message itself, as a record attached to it. */
  onPickRecord?: (cmd: SlashCommandSummary, record: ChatPlaybookOption) => boolean;
}

/**
 * OpenFrame (Mingo, Fae) attachments in a composer: ONE opt-in prop on `ChatInput`, `ChatComposer` and
 * `EmbeddableChat`. Absent, the composer draws and behaves exactly as without the feature (the hub's Guide mode keeps
 * its own attachment props). Present, it adds the tray, the entry point of the profile, drop and paste, the counter and
 * the Send gate. The host owns the items: the lib hands it the files people add and the ids they remove.
 */
export interface OpenFrameComposerAttachments {
  /** Mingo's or Fae's (`OPENFRAME_MINGO_ATTACHMENT_PROFILE`, `OPENFRAME_FAE_ATTACHMENT_PROFILE`). */
  profile: OpenFrameAttachmentProfile;
  /** The files staged for this message, in tray order. */
  items: readonly OpenFrameAttachmentItem[];
  /** Files the chat already holds (sent before), for the counter and the chat limit. */
  chatFileCount: number;
  /**
   * The model's tokens left in the chat's context: Send waits while the staged files' estimates need more. Unknown:
   * no gate. `EmbeddableChat` fills it from the chat's usage and budget when the host does not.
   */
  contextTokensLeft?: number;
  /**
   * Why the server refused the last send when no tile says it (a chat or message limit, the context left, a file it
   * could not read this time), drawn first under the tray: the refused message left no row in the thread to say it.
   * `useOpenFrameAttachmentUploads().notice`.
   */
  notice?: string;
  /** Files picked, dropped or pasted, unchecked: run `validateOpenFrameAttachments` and stage the results. */
  onAddFiles: (files: File[]) => void;
  /** Remove a ready file, cancel an upload, or dismiss a refused file. */
  onRemove: (id: string) => void;
}

/** `EmbeddableChat`'s form of the prop: the composer's, plus the thread's and the send's hooks. */
export interface OpenFrameChatAttachments extends OpenFrameComposerAttachments {
  /** A sent file (not an image with a picture) was clicked: the host signs and opens it. */
  onOpenAttachment?: (attachment: OpenFrameMessageAttachment) => void;
  /**
   * The picture of a sent image that has none of its own (no `thumbnailUrl`, no `previewUrl`): the host answers an
   * address it signs (its preview link), drawn as the thumbnail and in the lightbox. Asked once per attachment id while
   * the answer is fresh (about 10 minutes, under a 15-minute link); a skeleton meanwhile, and the file tile when it
   * rejects. Asked again while the thread stays open: when the lightbox shows an image whose answer is older than that,
   * and when a picture does not load (each time for an old answer, once for a fresh one). So every call signs a new
   * address. Absent: such an image is drawn as a file.
   */
  resolveAttachmentPreview?: (attachment: OpenFrameMessageAttachment) => Promise<string>;
  /**
   * The composer is sending a message: the host moves its ready items into it and clears the tray. Called before the
   * send; the files it returns (each `id` the server's attachment id, e.g. `openFrameSentAttachmentOf` over
   * `takeForSend()`) ride on the send as `openframeAttachments`: the bubble draws them and the publish sends their ids.
   */
  onMessageSend?: (text: string) => readonly OpenFrameMessageAttachment[] | void;
  /**
   * The send failed on the composer it left (no conversation switch since), whatever the box holds now: these are the
   * files `onMessageSend` returned for it. The host puts them back in its tray (`useOpenFrameAttachmentUploads().restore`)
   * for the next send. `error`: why it failed, when the chat was told (`UnifiedSendMessageOptions.onSendFailed`), so the
   * host can show the files its server refused (`MingoUserError.errors`, each with its `attachmentId`).
   */
  onMessageSendFailed?: (files: readonly OpenFrameMessageAttachment[], error?: unknown) => void;
  /**
   * The conversation changed (another dialog, a new chat, the mode): the composer dropped its draft, and the host
   * empties its tray too (`useOpenFrameAttachmentUploads().clear`), so files staged for one chat never go out in
   * another. Not called while a new chat's first send names it.
   */
  onComposerReset?: () => void;
}

export interface ChatInputProps extends Omit<TextareaHTMLAttributes<HTMLTextAreaElement>, 'onSubmit'> {
  /** Source-compatible widening: returning `false` (or a Promise resolving to
   *  `false`) tells the input to KEEP the draft (e.g. a failed send). `void` /
   *  `true` clears as before — preserves every existing caller's behavior. */
  onSend?: (message: string) => void | boolean | Promise<boolean | void>;
  onStop?: () => void | Promise<void>;
  sending?: boolean;
  /** Replaces the editor with the hand-off bar: the conversation is with the
   *  technicians now, and the client waits for one of them to reply. */
  awaitingResponse?: boolean;
  /** Faces shown in the v2 hand-off bar (the tenant's technicians). Omit or
   *  pass an empty list for a text-only bar. */
  awaitingTeam?: AvatarStackPerson[];
  /** Size of the whole team when `awaitingTeam` is only a sample of it: the
   *  bar shows those faces and "+N" for the rest. */
  awaitingTeamCount?: number;
  /** `v2`: the fae chat v2 hand-off bar ("Handed off to your technical
   *  support team" + faces). `classic` (default): "Waiting for Technician
   *  Response". Only the awaiting state differs. */
  appearance?: ChatAppearance;
  /** Same `fullWidth` semantics as `ChatHeaderProps.fullWidth` — drops
   *  the default `max-w-ods-content-narrow` so the input fills the
   *  parent. */
  fullWidth?: boolean;
  /**
   * @deprecated The avatar-offset layout was removed; this prop is accepted
   * for back-compat but silently ignored. Safe to drop from call sites.
   */
  reserveAvatarOffset?: boolean;
  disabled?: boolean;
  /**
   * Placeholder shown while `disabled`, in the prompt's place — what the user
   * cannot do right now. Defaults to the connection-lost copy, which is what
   * `disabled` has meant so far (the ticket reply composer); a host that
   * disables the input for another reason says so here.
   */
  disabledPlaceholder?: string;
  maxRows?: number;
  showSendButton?: boolean;
  sendButtonLabel?: string;
  /** When provided, shows a slash-command autocomplete dropdown when the
   *  user's text starts with `/`. The dropdown uses UI-Kit `<Card>` + button
   *  primitives (no raw HTML elements) and ODS tokens for theming.
   *  Backward compat: omit to disable autocomplete entirely. */
  slashCommands?: SlashCommandsProp;
  /** When true, send is allowed with EMPTY text (e.g. an attachments-only
   *  reply); `onSend('')` fires. Default false → today's text-required gate.
   *  Used by the ticket reply composer so a file-only reply can send. */
  allowEmptySend?: boolean;
  /**
   * Enables the `@`-mention trigger for the context picker. Fires with the
   * query typed after a trailing `@token` (e.g. `@dev` → `'dev'`), or `null`
   * when no trigger is active. The composer maps a non-null value to "open
   * the context picker", seeding its type-list filter with the query.
   * Omit to disable the trigger.
   */
  onMentionQueryChange?: (query: string | null) => void;
  /**
   * Fires on EVERY draft value change (typing + imperative `setValue` /
   * `commitMention`). The composer uses it to keep `@<type>:<id>` mention
   * tokens in sync with the context chips — when the user deletes the token
   * text, the matching context item is dropped. Pure notification.
   */
  onValueChange?: (value: string) => void;
  /** Start adornment rendered inside the textarea's left edge (e.g. the
   *  composer `+` context-menu trigger). Forwarded to `Textarea.startIcon`. */
  startIcon?: ReactNode;
  /** End adornment between the editor and the Send / Stop button (e.g. the
   *  composer's ⋯ actions menu). */
  endIcon?: ReactNode;
  /** Suppress the textarea's own border/bg/radius — an outer card draws it
   *  instead (composer context-chip layout). Forwarded to `Textarea.hideBorder`. */
  hideBorder?: boolean;
  /** Ephemeral, non-destructive preview text shown over the editor — e.g.
   *  previewing a hovered quick-action's full prompt before the user commits it.
   *  Purely declarative: it NEVER touches the editor's real value. While set, it
   *  visually replaces the editor (even an in-progress draft); clearing it
   *  (undefined) restores whatever the user had — empty or typed — verbatim. */
  previewText?: string;
  /** OpenFrame attachments (tray, attach button or `+` menu entry, drop, paste, Send gate). Off when absent. */
  openframeAttachments?: OpenFrameComposerAttachments;
  /**
   * The most characters a message may have, counted as it is sent: the trimmed draft, a mention chip as its record
   * link. Past 90% of it the composer shows the count; over it, it says the limit and refuses to send (the button,
   * Enter and `submit`). Unlike a textarea's `maxLength` nothing is cut: typing and pasting go on, so a long paste is
   * never lost. Omit for no limit.
   */
  maxLength?: number;
  /**
   * With `openframeAttachments`: whether the input is its own drop zone (and draws the drop overlay). Default `true`.
   * `false` when a card around it owns the drop (`ChatComposer`'s context card), so only one overlay shows.
   */
  openframeDropZone?: boolean;
}

export interface ChatInputRef {
  focus: () => void;
  blur: () => void;
  clear: () => void;
  setValue: (value: string) => void;
  getValue: () => string;
  /** Set the input value AND position the textarea caret at the given
   *  zero-based offset. Used by the empty-state quick-action "Find"
   *  button that pre-fills `/<cmd> ""` and lands the cursor between
   *  the quotes so the user can immediately start typing the title. */
  setValueAndCursor: (value: string, cursorOffset: number) => void;
  /** Set the input value and immediately fire `onSend` with the new
   *  value (subject to the same `sending`/`disabled` guards as a
   *  manual click). Used by the empty-state quick-action "Recent"
   *  button to dispatch `/<cmd>` in one click without forcing the
   *  user to press Enter. */
  submit: (value: string) => void;
  /** Strip the active trailing `@token` mention from the draft (preserving any
   *  leading whitespace). Called by the composer after the user picks a
   *  context item / closes the picker so the `@query` scaffolding doesn't get
   *  sent as literal text. No-op when no mention token is active. */
  removeMentionTrigger: () => void;
  /** Commit a mention: replace the trailing `@query` being typed with the
   *  literal `@<type>:<id>` token (`token` = `"<type>:<id>"`, plus a trailing
   *  space). MULTIPLE mentions coexist — prior committed tokens are left in
   *  place. The optional `meta` gives the inline chip its display name + icon
   *  (the contenteditable renders the token as a chip); without it the chip
   *  falls back to the id. Used by the composer's `@`-mention flow so the picked
   *  entity rides out in the context — deleting the chip removes it from context. */
  commitMention: (token: string, meta?: MentionMeta) => void;
}

/** Display metadata for an inline mention chip rendered inside the composer. */
export interface MentionMeta {
  /** Resolved entity name shown in the chip (e.g. `'ELK-PROD-07'`). */
  label: string;
  /** Optional lead icon (entity-type glyph). */
  icon?: ReactNode;
}

// ========== Chat Typing Indicator Props ==========

export interface ChatTypingIndicatorProps extends HTMLAttributes<HTMLDivElement> {
  size?: 'sm' | 'md' | 'lg';
  showText?: boolean;
  text?: string;
  name?: string;
  dotClassName?: string;
}

// ========== Tool Execution Display Props ==========

export interface ToolExecutionDisplayProps extends HTMLAttributes<HTMLDivElement> {
  message: ToolExecutionData;
  /** Chat identity. `'fae'` (client) hides the tool icon; `'mingo'`/undefined
   *  keep the admin layout. */
  assistantType?: AssistantType;
  /** Viewer variant — the consumer-declared render audience (NOT derived from
   *  `assistantType`, which only says which assistant the dialog belongs to).
   *  `'client'` (end-client Fae app) shows the human-readable `toolExplanation`;
   *  `'admin'` (default — every dashboard surface, incl. a ticket's Fae client
   *  tab) shows the concise `toolTitle`. */
  variant?: ApprovalBlockVariant;
}

// ========== Error Message Display Props ==========

export interface ErrorMessageDisplayProps extends HTMLAttributes<HTMLDivElement> {
  title: string;
  details?: string;
  /** Severity — drives the icon tint. Defaults to `error`. */
  type?: 'error' | 'warning' | 'info';
}

// ========== Context Compaction Display Props ==========

export interface ContextCompactionDisplayProps extends HTMLAttributes<HTMLDivElement> {
  status: 'started' | 'completed';
}

// ========== Thinking Display Props ==========

export interface ThinkingDisplayProps extends HTMLAttributes<HTMLDivElement> {
  text: string;
  isStreaming?: boolean;
}

// ========== Ask Display Props ==========

export interface AskDisplayProps extends Omit<HTMLAttributes<HTMLDivElement>, 'onSelect'> {
  /** The clarification cards to show. One entry per `data-ask` part; a run of
   *  consecutive parts is passed as ONE card with a pager, so a multi-question
   *  turn reads as a single block instead of a stack of near-identical cards. */
  cards: Array<{ question: string; options: AskOptionData[] }>;
  /** Picks an option. Receives the option's `label` VERBATIM — that string is
   *  sent as the user's next message and the backend's classifier resolves it
   *  against the labels it offered, so it must not be reworded. Omit to render
   *  the card read-only (replayed history, observer surfaces). */
  onSelect?: (label: string) => void;
}

// ========== Model Display Props ==========

export interface ModelDisplayProps extends HTMLAttributes<HTMLDivElement> {
  /** The model metadata is still loading: the row draws its own skeleton (with the "context budget" tail when
   *  `contextWindow` is known). Inside a `LoadingScope` it does so whatever this says. */
  loading?: boolean;
  provider?: string;
  modelName?: string;
  displayName?: string;
  /** The agent's context budget for the chat (its memory is compacted before it fills), not the model's window. */
  contextWindow?: number;
  usedTokens?: number;
  showIcon?: boolean;
  /**
   * Per-call token breakdown for the hover-tooltip (v6.1 §A.3). When
   * provided alongside non-empty fields, the entire ModelDisplay is
   * wrapped in a HoverCard trigger that surfaces "Answer model + each
   * helper" rows on hover. Use this for chat surfaces that aggregate a
   * Sonnet answer with Haiku helpers (query rewriter / classifier /
   * summarizer). Absent → renders the bare display unchanged
   * (backward-compatible — every existing caller keeps working).
   */
  breakdown?: ModelUsageBreakdown;
  /**
   * Cache-hit % across the answer call's input + cached + creation
   * tokens. Surfaced in the breakdown tooltip's footer. Drives a
   * "cache savings" summary line.
   */
  hitRatePct?: number;
  /**
   * Answer call's input tokens — surfaced in the breakdown tooltip's
   * "Answer model" row alongside outputTokens. `usedTokens` (sum) is
   * still the right prop for the inline "X / Y" display; this pair
   * powers the per-row split inside the tooltip.
   */
  inputTokens?: number;
  /** Answer call's output tokens — pairs with `inputTokens`. */
  outputTokens?: number;
  /** Makes the provider icon + model name a button (e.g. the host's AI
   *  settings, where the model is chosen). The token tail stays plain text. */
  onModelClick?: () => void;
  /** Tooltip over the model name (e.g. "Change in Settings → AI Settings"). */
  modelTooltip?: string;
  /** The model is picked here: the provider icon + model name open this menu above the row. */
  modelMenu?: ModelMenu;
  /**
   * The Usage panel's data (Mingo). When set, the token tail becomes a button with a ring in the chat context's colour
   * that opens the panel above it, and the hover-card breakdown is not drawn. Unset: the row is unchanged.
   */
  usagePanel?: ChatUsagePanelData;
}

/** `disabled`: the model cannot change now (e.g. while a reply streams); the name stays, the menu does not open. */
export interface ModelMenu {
  groups: ActionsMenuGroup[];
  disabled?: boolean;
  /** Enables the full-width provider and model views below the tablet breakpoint. */
  mobileDrillDown?: boolean;
}

/**
 * Cross-call token breakdown captured by the chat route across all
 * Claude calls in a turn (Sonnet answer + Haiku rewriter + Haiku
 * classifier + Haiku summarizer). Every field is optional — chats that
 * skip a helper (e.g., short-conversation summarizer-skipped path) omit
 * the field, and the tooltip just doesn't render that row.
 */
export interface ModelUsageBreakdown {
  haikuRewriter?: { input: number; output: number };
  haikuClassifier?: { input: number; output: number };
  haikuSummarizer?: { input: number; output: number };
}

// ========== Dialog Item Props ==========

export interface DialogItem {
  id: string;
  title: string;
  lastMessage?: string;
  timestamp?: Date | string;
  isActive?: boolean;
  unreadMessagesCount?: number;
  /** Dialog owner (creator) — drives the trailing avatar in the chat-history
   *  rows (Figma 113:63224). Omit to render the row without an avatar. */
  owner?: {
    /** The owner's user id. With the viewer's (`currentUserId` on the chat
     *  lists) a list tells someone else's chat from the viewer's own. */
    id?: string | null;
    /** Full display name — initials fallback + `title` tooltip. */
    name?: string | null;
    /** Absolute avatar URL; falls back to initials when absent or failing. */
    avatarUrl?: string | null;
  };
  /** The conversation is archived - read-only until restored. Read off
   *  `UnifiedChatState.activeDialog`, the host's own record of the open
   *  conversation; rows of the active list never carry it. */
  archived?: boolean;
  /** The backend has not generated its title yet and will soon: a chat that refreshes reads it again sooner. */
  awaitsTitle?: boolean;
  /** The files sent in the whole conversation, however little of its history is loaded. Like `archived`, read off
   *  `UnifiedChatState.activeDialog` (a record read with chat attachments on); rows of a list never carry it. */
  attachmentCount?: number;
}

// ========== Chat Sidebar Props ==========

export interface ChatSidebarProps extends HTMLAttributes<HTMLDivElement> {
  onNewChat?: () => void;
  onDialogSelect?: (dialogId: string) => void;
  dialogs?: DialogItem[];
  activeDialogId?: string;
  isLoading?: boolean;
  isCreatingDialog?: boolean;
  children?: ReactNode;
  // Infinite scroll props
  hasNextPage?: boolean;
  isFetchingNextPage?: boolean;
  onLoadMore?: () => void;
  /** The host's page size: how many skeleton rows the first load (and the next page) draws. Default
   *  `CHAT_HISTORY_PAGE_SIZE`. */
  pageSize?: number;
}

// ========== Dialog List Item Props ==========

export interface DialogListItemProps extends HTMLAttributes<HTMLDivElement> {
  dialog: DialogItem;
  isActive?: boolean;
  onDialogSelect?: (dialogId: string) => void;
  /** The dialog is still being read: the row draws its skeleton (as it does in a loading scope), carrying the row's
   *  `data-*` markers. */
  loading?: boolean;
}
