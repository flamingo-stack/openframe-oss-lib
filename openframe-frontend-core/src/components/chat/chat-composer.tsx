'use client';

import { type ComponentProps, type ReactNode, type Ref, useCallback, useMemo } from 'react';
import { cn } from '../../utils/cn';
import { BoxArchiveIcon, Ellipsis01Icon } from '../icons-v2-generated';
import { ActionsMenuDropdown, type ActionsMenuItem } from '../ui/actions-menu';
import { ChatAttachmentAddButton } from './chat-attachment-bar';
import { ChatFooter } from './chat-container';
import { ChatContextMemoryBar } from './chat-context-memory-bar';
import { ChatComposerPlusMenu, ChatContextChipStrip, ChatContextPicker } from './chat-context-picker';
import { ChatInput } from './chat-input';
import { useOpenFrameDropZone, useOpenFrameFilePicker } from './hooks/use-openframe-file-intake';
import { MingoEdgeLight } from './mingo-edge-light';
import { ModelDisplay } from './model-display';
import { OpenFrameDropOverlay } from './openframe-drop-overlay';
import type {
  ChatInputProps,
  ChatInputRef,
  ModelDisplayProps,
  OpenFrameComposerAttachments,
} from './types/component.types';
import type { ChatContextItem, ChatContextPickerConfig } from './types/context-item.types';

/**
 * The top strip's corners: the card's radius (`rounded-md`, `--radius` - 2px) less the card's 1px border, so the strip
 * meets the border's inner curve. At the card's own radius it sits 1px inside that curve and leaves a sliver of the
 * card's fill at each corner. The card cannot clip it instead: the picker and the memory popover float out of it.
 */
const TOP_STRIP_ROUNDING_CLASS = 'rounded-t-[calc(var(--radius)_-_3px)]';

/** Why the composer takes no input, in the user's words — shown where the prompt would be. */
export interface ChatComposerLock {
  placeholder: string;
}

export interface ChatComposerProps {
  /** Read-only archived chat → render the unarchive placeholder instead of the
   *  input (Figma node 7361:426949). */
  archived?: boolean;
  /** The host cannot take a message right now — e.g. the AI balance is spent
   *  and the agents are paused (Figma 954:28455). The composer keeps its place
   *  but takes no input: the editor is disabled with the lock's copy in the
   *  prompt's place, and the `+` menu, the chips and Send are inert. */
  lock?: ChatComposerLock | null;
  inputRef: Ref<ChatInputRef>;
  /** `false` (or a Promise of it) means the send failed: the input puts the draft back (`ChatInputProps.onSend`). */
  onSend: NonNullable<ChatInputProps['onSend']>;
  /** The most characters a message may have (`ChatInputProps.maxLength`). Omit for no limit. */
  maxLength?: number;
  /** Omit while there is nothing to stop: `sending` then only holds Send. */
  onStop?: () => void;
  sending: boolean;
  placeholder: string;
  autoFocus?: boolean;
  slashCommands?: ComponentProps<typeof ChatInput>['slashCommands'];
  /** Show the (Guide-only) attachment add button to the left of the model row. */
  showAttachmentButton?: boolean;
  attachmentsCount?: number;
  onAddFiles?: (files: FileList | File[]) => void;
  attachmentsDisabled?: boolean;
  /** Model + usage row props, forwarded to `<ModelDisplay>`. Omitted → no
   *  model row (e.g. a composer docked on a home page, before any chat). */
  model?: ModelDisplayProps;
  /** The composer's own ⋯ menu, at the end of the input row before Send
   *  (e.g. "Compact Chat Memory"). Empty or omitted → no menu. Not shown on an
   *  archived chat (there is no input), inert while `lock` is set. */
  menuItems?: ActionsMenuItem[];
  /** Controls at the end of the row under the input, after the model and its
   *  usage (e.g. "Compact chat memory"). Draws that row on its own if there is
   *  no model. */
  footerActions?: ReactNode;

  // ─── Entity-context picker (Figma 31:28708 / 1:5699) ──────────────────────
  // When `contextPicker` is set the composer renders the `+` "Assign Item"
  // menu, the `@`-mention trigger, the two-level picker, and the selected-item
  // chip strip. All selection STATE is owned by the parent (EmbeddableChat) and
  // flows through these props; this component is presentational.
  /** Host config (entity types + search resolver). Picker is inert when unset. */
  contextPicker?: ChatContextPickerConfig;
  /** Currently-selected context items (chips + ✓ state). */
  selectedContextItems?: ChatContextItem[];
  /** Toggle an item in/out of the selection (picker rows). */
  onToggleContextItem?: (item: ChatContextItem) => void;
  /** Remove an item (chip ×). */
  onRemoveContextItem?: (item: ChatContextItem) => void;
  /** Ambient CONTEXT MEMORY (Figma 271:38656) — the entities the host collected
   *  from the user's navigation history and sends with every message. Rendered
   *  as a summary strip at the top of the composer card, above the assigned-item
   *  chips. Empty/omitted → no strip. */
  contextMemoryItems?: ChatContextItem[];
  /** A host control at the start of the context memory strip (e.g. "Continue
   *  <chat>"); the strip shows for it alone when nothing is remembered. */
  contextLeading?: ReactNode;
  /** Drop one entity from the context memory (dropdown row ×). */
  onRemoveContextMemoryItem?: (item: ChatContextItem) => void;
  /** The host is reading a record it will add to the context memory: the empty strip draws its loading form. */
  contextMemoryPending?: boolean;
  /** Controlled picker open state. */
  contextPickerOpen?: boolean;
  /** Open the picker (the `+` menu's "Assign Item"). */
  onOpenContextPicker?: () => void;
  /** Close the picker (Escape / outside-click / pick-complete). */
  onCloseContextPicker?: () => void;
  /** Active `@`-mention query (filters the type list); null when inactive. */
  mentionQuery?: string | null;
  /** `@`-trigger callback forwarded to the input. */
  onMentionQueryChange?: (query: string | null) => void;
  /** Fires on every draft value change — threaded to `ChatInput.onValueChange`
   *  so the panel knows whether the composer is empty, and keeps record links in
   *  sync with context chips. */
  onValueChange?: (value: string) => void;
  /** Non-destructive ghost preview shown in the empty composer (e.g. a hovered
   *  quick-action's full prompt). Forwarded to `ChatInput.previewText`. */
  previewText?: string;
  /** Clear the bottom safe-area inset (the iOS home bar) under the composer.
   *  Default `true`. `false` for a composer docked inside a layout that already
   *  owns that inset (a native shell's root), where it would be doubled. */
  safeAreaBottom?: boolean;
  /** Mingo's AI edge light (`MingoEdgeLight`, the header launcher's) travelling
   *  around the input card. Not on an archived chat. Default `false`. */
  edgeLight?: boolean;
  /**
   * The side inset of the composer in its box: `'always'` (default) the 12–16px
   * `spacing-system-m`; `'wide'` only from the content area's md step (720px of
   * content) — in a narrow column the host's own padding is the composer's edge.
   */
  inset?: 'always' | 'wide';
  /**
   * OpenFrame (Mingo, Fae) attachments: the tray, drop, paste, the counter and the Send gate (see `ChatInput`). With a
   * `plus-menu` profile and the context picker, the `+` menu gains "Upload File", which opens the lib's file picker;
   * otherwise the input shows the one-click attach button. Absent → the composer is unchanged.
   */
  openframeAttachments?: OpenFrameComposerAttachments;
}

/**
 * Chat panel footer (Figma node 7363:205952): the message composer (live
 * `ChatInput` or the read-only archived placeholder) above the model/usage
 * row. No own background — inherits the panel surface so it blends seamlessly.
 *
 * With `contextPicker` set, the selected-context chip strip sits above the
 * input, the two-level picker popover anchors above the input, and the bottom
 * controls row swaps the bare attachment `+` for the `+` plus-menu.
 */
export function ChatComposer({
  archived = false,
  lock = null,
  inputRef,
  onSend,
  maxLength,
  onStop,
  sending,
  placeholder,
  autoFocus,
  slashCommands,
  showAttachmentButton = false,
  attachmentsCount = 0,
  onAddFiles,
  attachmentsDisabled = false,
  model,
  contextPicker,
  selectedContextItems,
  onToggleContextItem,
  onRemoveContextItem,
  contextMemoryItems,
  contextLeading,
  onRemoveContextMemoryItem,
  contextMemoryPending,
  contextPickerOpen = false,
  onOpenContextPicker,
  onCloseContextPicker,
  mentionQuery = null,
  onMentionQueryChange,
  onValueChange,
  previewText,
  menuItems,
  footerActions,
  safeAreaBottom = true,
  edgeLight = false,
  inset = 'always',
  openframeAttachments,
}: ChatComposerProps) {
  const contextEnabled = !!contextPicker && !archived;
  const locked = lock != null;
  const selected = selectedContextItems ?? [];
  const memory = contextMemoryItems ?? [];

  // type → icon lookup so the chips (composer + bubble) lead with their
  // entity-type glyph without the parent threading an extra resolver. Keyed on
  // `entityTypes` (not the whole `contextPicker`) so an inline host config
  // doesn't rebuild the map — and the derived `resolveContextIcon` — every render.
  const entityTypes = contextPicker?.entityTypes;
  const iconByType = useMemo(() => {
    const map = new Map<string, ReactNode>();
    for (const t of entityTypes ?? []) map.set(t.type, t.icon);
    return map;
  }, [entityTypes]);
  const resolveContextIcon = useCallback((item: ChatContextItem) => iconByType.get(item.type), [iconByType]);

  // Mingo's entry point: "Upload File" in the `+` menu, opening the lib's own file input. Only with the OpenFrame prop,
  // a `plus-menu` profile and the picker on; the host's config is passed through untouched otherwise.
  const uploadFromMenu = contextEnabled && openframeAttachments?.profile.entryPoint === 'plus-menu';
  const menuFilePicker = useOpenFrameFilePicker(
    uploadFromMenu ? openframeAttachments.profile : undefined,
    openframeAttachments?.onAddFiles,
  );
  const openMenuFilePicker = menuFilePicker.open;
  // The context card (strips + input) is the drop zone when it is drawn, so a file dropped on a chip strip lands too;
  // the input then draws no zone of its own. Without the card the input is the zone (and so in a host that renders
  // `ChatInput` alone).
  const cardOwnsDrop = contextEnabled && !!openframeAttachments;
  const cardDropZone = useOpenFrameDropZone(cardOwnsDrop && !locked ? openframeAttachments.onAddFiles : undefined);
  const pickerConfig = useMemo<ChatContextPickerConfig | undefined>(
    () =>
      uploadFromMenu && contextPicker
        ? {
            ...contextPicker,
            onUploadFile: () => {
              onCloseContextPicker?.();
              openMenuFilePicker();
            },
          }
        : contextPicker,
    [uploadFromMenu, contextPicker, onCloseContextPicker, openMenuFilePicker],
  );

  const menu =
    menuItems && menuItems.length > 0 ? (
      <ActionsMenuDropdown
        triggerAriaLabel="Composer actions"
        side="top"
        align="end"
        onCloseAutoFocus={e => e.preventDefault()}
        groups={[{ items: menuItems }]}
        customTrigger={
          <button
            type="button"
            aria-label="Composer actions"
            disabled={locked}
            className={cn(
              'flex h-6 shrink-0 items-center text-ods-text-secondary transition-colors duration-200',
              'cursor-pointer hover:text-ods-text-primary focus-visible:text-ods-accent focus-visible:outline-none',
              'disabled:cursor-not-allowed disabled:opacity-40 disabled:hover:text-ods-text-secondary',
            )}
          >
            <Ellipsis01Icon size={20} />
          </button>
        }
      />
    ) : undefined;
  // The row under the input: the legacy attachment `+` and the model. Neither →
  // no row at all, rather than an empty one under the input.
  const showLegacyAttach = !contextEnabled && showAttachmentButton && !!onAddFiles;
  const showFooterRow = showLegacyAttach || !!model || !!footerActions;

  // The input is identical in both layouts; only `hideBorder` (context mode
  // lets the outer card own the chrome) and the `+` adornment differ.
  const inputNode = (
    <ChatInput
      ref={inputRef}
      onSend={onSend}
      maxLength={maxLength}
      onStop={onStop}
      sending={sending}
      placeholder={placeholder}
      // Locked: the editor is disabled and the lock's copy stands where the
      // prompt would; there is nothing to focus, so autofocus stands down too.
      disabled={locked}
      disabledPlaceholder={lock?.placeholder}
      previewText={previewText}
      fullWidth
      className="px-0"
      reserveAvatarOffset={false}
      autoFocus={locked ? false : autoFocus}
      slashCommands={slashCommands}
      onMentionQueryChange={contextEnabled ? onMentionQueryChange : undefined}
      // A `+` menu a tap opened leaves focus here, so its Esc arrives here: it closes the menu and the caret stays
      // (the on-screen keyboard stays up). Only the first level can be open with focus here: a row that opens a level
      // moves focus into the menu, whose own Esc then goes back a level. An `@`-opened menu is the input's own Esc.
      onEscape={
        contextEnabled
          ? () => {
              if (!contextPickerOpen) return false;
              onCloseContextPicker?.();
              return true;
            }
          : undefined
      }
      onValueChange={onValueChange}
      hideBorder={contextEnabled}
      endIcon={menu}
      openframeAttachments={openframeAttachments}
      openframeDropZone={!cardOwnsDrop}
      // `+` lives INSIDE the input (start adornment, Figma 31:28275) and opens
      // the single context dropdown directly. The picker is passed as the
      // button's `dropdown` so it anchors to the `+`, not the input row.
      startIcon={
        contextEnabled ? (
          <ChatComposerPlusMenu
            onToggle={() => (contextPickerOpen ? onCloseContextPicker?.() : onOpenContextPicker?.())}
            open={contextPickerOpen}
            disabled={attachmentsDisabled || locked}
            dropdown={
              pickerConfig ? (
                <ChatContextPicker
                  open={contextPickerOpen}
                  config={pickerConfig}
                  selectedItems={selected}
                  onToggleItem={item => onToggleContextItem?.(item)}
                  onClose={() => onCloseContextPicker?.()}
                  mentionQuery={mentionQuery}
                />
              ) : undefined
            }
          />
        ) : undefined
      }
    />
  );

  const liveCard = contextEnabled ? (
    // Unified card (Figma 1:6073 / 271:38656): the context-memory
    // summary strip and the assigned-chip strip (both `bg-ods-bg`,
    // `border-b`) stack flush above the input; the card owns the border
    // / radius / focus ring. No `overflow-hidden` so the picker and the
    // memory popover can float above the input (whichever strip comes
    // first gets `TOP_STRIP_ROUNDING_CLASS`).
    // `has-[[data-editor]:focus]` (not `focus-within`) so the accent
    // border reacts ONLY to the composer editor — not the picker's search
    // input or item buttons, which also live inside this card. The editor
    // is a `contentEditable` div (`data-editor`), not a `<textarea>`, so we
    // target its data attribute rather than the element name.
    <div
      className={cn(
        'rounded-md border border-ods-border bg-ods-card transition-colors has-[[data-editor]:focus]:border-ods-accent',
        // The drop overlay's box. The strips' popovers anchor to their own `relative` elements, not to this card.
        cardOwnsDrop && 'relative',
      )}
      {...cardDropZone.handlers}
    >
      {cardOwnsDrop && <OpenFrameDropOverlay visible={cardDropZone.dragging} />}
      {/* Ambient navigation-history context — always the same items, so
         it sits furthest from the textarea. Self-hides when empty. */}
      <ChatContextMemoryBar
        items={memory}
        onRemove={onRemoveContextMemoryItem}
        pending={contextMemoryPending}
        resolveIcon={resolveContextIcon}
        disabled={sending || locked}
        leading={contextLeading}
        className={TOP_STRIP_ROUNDING_CLASS}
      />
      {selected.length > 0 && (
        <ChatContextChipStrip
          items={selected}
          onRemove={onRemoveContextItem}
          resolveIcon={resolveContextIcon}
          disabled={sending || locked}
          className={cn(
            'border-b border-ods-border bg-ods-bg p-2',
            // Only the TOP strip rounds into the card corner.
            memory.length === 0 && !contextLeading && TOP_STRIP_ROUNDING_CLASS,
          )}
        />
      )}
      {/* Picker is rendered inside the `+` button (its `dropdown` prop)
         so it anchors to the button, not this card. */}
      {menuFilePicker.input}
      {inputNode}
    </div>
  ) : (
    inputNode
  );

  return (
    <div
      className={cn(
        'flex flex-shrink-0 flex-col gap-[var(--spacing-system-xxs)] pb-[var(--spacing-system-xxs)]',
        inset === 'wide' ? 'px-0 content-md:px-[var(--spacing-system-m)]' : 'px-[var(--spacing-system-m)]',
      )}
      // Tight `xxs` bottom padding (the model/usage row already sits just below
      // the input); `max(…, safe-area-inset)` still clears the iOS home bar —
      // unless the host's layout already does (`safeAreaBottom={false}`).
      style={
        safeAreaBottom ? { paddingBottom: 'max(var(--spacing-system-xxs), env(safe-area-inset-bottom))' } : undefined
      }
    >
      <div>
        <ChatFooter className="!p-0" fullWidth>
          {archived ? (
            <div className="flex w-full items-center justify-center gap-[var(--spacing-system-xs)] rounded-md border border-ods-border bg-ods-card p-[var(--spacing-system-sf)]">
              <BoxArchiveIcon size={24} className="shrink-0 text-ods-text-secondary" />
              <p className="truncate text-ods-text-secondary text-h4">Unarchive the chat to continue</p>
            </div>
          ) : edgeLight ? (
            // On the card's border box: a wrapper the card fills, so the ring
            // lies over the card's border.
            <div className="relative">
              {liveCard}
              <MingoEdgeLight className="rounded-md" />
            </div>
          ) : (
            liveCard
          )}
        </ChatFooter>
      </div>

      {showFooterRow && (
        <div className="flex w-full items-center gap-2">
          {/* Legacy (Guide-mode, no context picker) inline attachment `+`. With the
              context picker on, uploads live in the in-input `+` menu instead. */}
          {showLegacyAttach && onAddFiles && (
            <ChatAttachmentAddButton
              attachmentsEnabled
              attachmentsCount={attachmentsCount}
              onAddFiles={onAddFiles}
              disabled={attachmentsDisabled || locked}
            />
          )}
          <div className="min-w-0 flex-1">{model && <ModelDisplay {...model} />}</div>
          {footerActions && <div className="flex shrink-0 items-center">{footerActions}</div>}
        </div>
      )}
    </div>
  );
}
