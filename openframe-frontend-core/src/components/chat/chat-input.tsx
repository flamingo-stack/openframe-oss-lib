'use client';

import {
  useState,
  useRef,
  useImperativeHandle,
  forwardRef,
  useCallback,
  useEffect,
  useMemo,
  type ReactNode,
  type FocusEvent,
  type KeyboardEvent,
  type ClipboardEvent,
  type MouseEvent,
} from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { PLAYBOOK_GROUP_SOURCE, PLAYBOOK_NAME_PATTERN } from '../../chat-protocol/playbook';
import { extractRecordLinks, parseRecordHref, recordHref, recordLinkMarkdown } from '../../chat-protocol/record-link';
import { arrangeSlashCommands } from '../../chat-protocol/slash-command-sections';
import { cn } from '../../utils/cn';
import { Send01Icon, StopCircleIcon } from '../icons-v2-generated';
import { AvatarStack } from '../ui/avatar-stack';
import { Button } from '../ui/button';
import { Tag } from '../ui/tag';
import { ChatInputLengthNote, showsLengthNote } from './chat-input-length-note';
import { ChatTypingIndicator } from './chat-typing-indicator';
import { useOpenFrameDropZone, useOpenFrameFilePicker } from './hooks/use-openframe-file-intake';
import { useRecordCommand } from './hooks/use-record-command';
import { OpenFrameAttachButton } from './openframe-attach-button';
import { OpenFrameAttachmentCounter } from './openframe-attachment-counter';
import { OpenFrameAttachmentNotes } from './openframe-attachment-notes';
import { OpenFrameAttachmentTray } from './openframe-attachment-tray';
import { OpenFrameDropOverlay } from './openframe-drop-overlay';
import { RecordPicker, useCanPickRecords } from './record-picker';
import { SlashCommandSuggestions } from './slash-command-suggestions';
import type { ChatInputProps, ChatInputRef, MentionMeta, SlashCommandSummary } from './types';
import type { PickedRecord } from './types/context-item.types';
import { summarizeOpenFrameTray } from './utils/openframe-attachment-view';

/** A command being typed: a slash and the start of a playbook's name (`PLAYBOOK_NAME_PATTERN`, the one rule). */
const SLASH_INPUT_TRIGGER = new RegExp(`^/(${PLAYBOOK_NAME_PATTERN})?$`);

/** A committed `@`-mention is a RECORD LINK in the draft text (`[MacBook Pro](record://device/<id>)`,
 *  `chat-protocol/record-link.ts`), the one grammar a record is named by: the user's message carries the same link an
 *  answer does. The editor renders each one as an inline chip; a chip's token is the record's href. */
const mentionTextOf = (href: string, label: string): string => {
  const record = parseRecordHref(href);
  return record ? recordLinkMarkdown(record, label) : label;
};

/** The IN-PROGRESS trigger being typed — `@` + search string at the END of the
 *  draft, preceded by start-of-text or whitespace (so emails never fire). */
const MENTION_TRIGGER_AT_END = /(^|\s)@([\w.-]*)$/;

type Segment = { kind: 'text'; text: string } | { kind: 'mention'; token: string; label: string; icon?: ReactNode };

function parseSegments(value: string, meta: Map<string, MentionMeta>): Segment[] {
  const segs: Segment[] = [];
  let last = 0;
  for (const link of extractRecordLinks(value)) {
    if (link.start > last) segs.push({ kind: 'text', text: value.slice(last, link.start) });
    const token = recordHref(link.type, link.id);
    const info = meta.get(token);
    segs.push({ kind: 'mention', token, label: info?.label ?? link.label, icon: info?.icon });
    last = link.end;
  }
  if (last < value.length) segs.push({ kind: 'text', text: value.slice(last) });
  return segs;
}

const isChip = (n: Node): n is HTMLElement => n.nodeType === 1 && (n as HTMLElement).dataset?.token !== undefined;

/** Serialize the editor DOM back to the draft string: text nodes verbatim,
 *  mention chips → their record link, `<br>` ignored (newlines live as literal `\n` text via
 *  `white-space: pre-wrap`; a `<br>` is the line placeholder or the browser's own). Chips are atomic
 *  (`contentEditable=false`) so we never descend into their inner markup. */
function serialize(el: HTMLElement): string {
  let out = '';
  for (const node of Array.from(el.childNodes)) {
    if (node.nodeType === Node.TEXT_NODE) out += node.textContent ?? '';
    else if (isChip(node)) out += mentionTextOf(node.dataset.token ?? '', node.dataset.label ?? '');
    else if ((node as HTMLElement).tagName === 'BR') continue;
    else out += node.textContent ?? '';
  }
  return out;
}

/** Build a mention chip as a plain (React-free) DOM node — the editor is an
 *  UNCONTROLLED contenteditable, so chips must be real DOM the browser owns
 *  (atomically deletable, never reconciled by React). We REUSE the lib `Tag`
 *  (`variant="badge"` + its built-in `onClose` ⊗) by rendering it to static
 *  markup; the outer wrapper carries `data-token`/`contenteditable=false`, and
 *  the close button is wired via a delegated click on the editor (events don't
 *  survive static markup). */
function buildChipEl(token: string, label: string, icon?: ReactNode): HTMLElement {
  const span = document.createElement('span');
  span.dataset.token = token;
  span.dataset.label = label;
  span.setAttribute('contenteditable', 'false');
  // Center the chip in its line box DETERMINISTICALLY (independent of font
  // metrics): `vertical-align: middle` references the text baseline + x-height,
  // not the geometric line-box center, so it leaves the chip ~2px low. Instead
  // make the wrapper exactly one line box tall (`h-9` == editor `leading-9`,
  // 36px) and `align-top` (pure geometric: wrapper top == line-box top, no
  // baseline offset), then center the shorter chip inside via `items-center`.
  span.className = 'mx-0.5 inline-flex h-9 items-center select-none align-top';
  span.innerHTML = renderToStaticMarkup(
    <Tag
      as="span"
      variant="badge"
      icon={icon}
      label={label}
      onClose={() => {}}
      // Match the context-chip pill, not the badge defaults: muted (grey) lead
      // icon + ⊗ instead of white (`text-ods-text-primary` stays on the label
      // only), and NO accent-yellow border on hover.
      className="max-w-[16rem] hover:border-ods-border [&_svg]:text-ods-text-secondary"
    />,
  );
  return span;
}

/** A line feed that ends a `pre-wrap` block opens no line box, so a caret after it has nowhere to be drawn: the box
 *  stays one line short, WebKit draws the caret at the end of the line above, and Chromium puts the next character
 *  there. A trailing `<br>` gives the new line its box; `serialize` drops it, so the draft never sees it. */
const needsLinePlaceholder = (text: string): boolean => text.endsWith('\n');

/** Replace the editor's content with text nodes + chips parsed from `value`. */
function rebuildDom(el: HTMLElement, value: string, meta: Map<string, MentionMeta>): void {
  el.replaceChildren();
  for (const seg of parseSegments(value, meta)) {
    if (seg.kind === 'text') el.appendChild(document.createTextNode(seg.text));
    else el.appendChild(buildChipEl(seg.token, seg.label, seg.icon));
  }
  if (needsLinePlaceholder(value)) el.appendChild(document.createElement('br'));
}

function placeCaretAtEnd(el: HTMLElement): void {
  const sel = typeof window !== 'undefined' ? window.getSelection() : null;
  if (!sel) return;
  const range = document.createRange();
  range.selectNodeContents(el);
  // Before the line placeholder: that is the empty last line.
  if (el.lastChild?.nodeName === 'BR') range.setEndBefore(el.lastChild);
  range.collapse(false);
  sel.removeAllRanges();
  sel.addRange(range);
}

/** Place the caret at a character offset in a PLAIN-text editor (no chips) —
 *  used only by `setValueAndCursor` (slash prefill). */
function placeCaretAtOffset(el: HTMLElement, offset: number): void {
  const sel = typeof window !== 'undefined' ? window.getSelection() : null;
  if (!sel) return;
  const node = el.firstChild;
  const range = document.createRange();
  if (node && node.nodeType === Node.TEXT_NODE) {
    range.setStart(node, Math.max(0, Math.min(offset, node.textContent?.length ?? 0)));
    range.collapse(true);
  } else {
    range.selectNodeContents(el);
    range.collapse(false);
  }
  sel.removeAllRanges();
  sel.addRange(range);
}

function skipEmptyText(from: ChildNode | null): ChildNode | null {
  let node = from;
  while (node?.nodeType === Node.TEXT_NODE && !node.textContent) node = node.nextSibling;
  return node;
}

/** Insert plain text at the caret as a real text node (paste / Shift+Enter), with the line placeholder when it
 *  ends the content in a newline. An existing `<br>` counts as content after it, so they never stack (each would
 *  draw a blank line of its own). */
function insertTextAtCaret(text: string): void {
  const sel = typeof window !== 'undefined' ? window.getSelection() : null;
  if (!sel || sel.rangeCount === 0) return;
  const range = sel.getRangeAt(0);
  range.deleteContents();
  const tn = document.createTextNode(text);
  range.insertNode(tn);
  // Inserting at the end of a text node splits it, leaving an empty node after the insert.
  const next = skipEmptyText(tn.nextSibling);
  const endsContent = !skipEmptyText(next?.nodeName === 'BR' ? next.nextSibling : next);
  if (needsLinePlaceholder(text) && endsContent) {
    if (!next) tn.after(document.createElement('br'));
    // Moving the caret from code scrolls nothing (Chromium), and in a box at its height cap the new last line sits
    // below the fold, whether the placeholder was just added or was already there.
    const box = tn.parentElement;
    if (box) box.scrollTop = box.scrollHeight;
  }
  range.setStartAfter(tn);
  range.collapse(true);
  sel.removeAllRanges();
  sel.addRange(range);
}

const ChatInput = forwardRef<ChatInputRef, ChatInputProps>((allProps, ref) => {
  const { slashCommands, ...rest } = allProps;
  const {
    className,
    onSend,
    onStop,
    sending = false,
    awaitingResponse = false,
    awaitingTeam,
    awaitingTeamCount,
    placeholder = 'Enter your Request...',
    reserveAvatarOffset: _reserveAvatarOffset,
    disabled = false,
    disabledPlaceholder = 'Connection lost. Waiting to reconnect...',
    autoFocus = false,
    fullWidth = false,
    allowEmptySend = false,
    onMentionQueryChange,
    onEscape,
    onValueChange,
    startIcon,
    endIcon,
    hideBorder,
    previewText,
    openframeAttachments,
    maxLength,
    openframeDropZone = true,
    // Remaining textarea-only attrs are intentionally dropped — the editor is a
    // contenteditable div, not a <textarea>, so spreading them would warn.
  } = rest as typeof rest & { rows?: number };

  const [value, setValue] = useState('');
  // Whether the editor currently holds at least one committed mention chip —
  // it alone needs the tall line box (see the editor's className). Read from the
  // DOM, NOT by testing the draft for a record link: a link the user typed or
  // pasted by hand is text until `rebuildDom` makes it a chip, so the two
  // writers below cover every path.
  const [hasChips, setHasChips] = useState(false);
  const [focused, setFocused] = useState(false);
  const [isStopping, setIsStopping] = useState(false);
  // The ghost preview is dismissed as soon as the user edits the draft (typing
  // into the preview-hidden editor), so their input is never hidden behind a
  // stale preview. Re-armed on the next hover (when `previewText` changes).
  const [previewDismissed, setPreviewDismissed] = useState(false);
  const editorRef = useRef<HTMLDivElement>(null);
  const shouldRefocusRef = useRef(false);
  const prevSendingRef = useRef(sending);
  const prevAwaitingResponseRef = useRef(awaitingResponse);
  const isComposingRef = useRef(false);
  // Live mirror of the value + committed-chip meta for sync reads inside the
  // stable imperative handle (no rebuild of the handle per keystroke).
  const valueRef = useRef(value);
  valueRef.current = value;
  const metaRef = useRef<Map<string, MentionMeta>>(new Map());

  // ── OpenFrame attachments (opt-in through `openframeAttachments`) ──────────
  // Every hook runs whether or not the prop is set; without it they hand back
  // nothing (no input, no drag handlers), so the composer is the one it was.
  const attachments = openframeAttachments;
  const attachmentSummary = useMemo(
    () =>
      attachments
        ? summarizeOpenFrameTray(
            attachments.items,
            attachments.profile,
            attachments.chatFileCount,
            attachments.contextTokensLeft,
            attachments.notice,
          )
        : null,
    [attachments],
  );
  const addAttachmentFiles = attachments?.onAddFiles;
  // Fae's one-click `+`; also any host with no `+` menu of its own to hold "Upload File".
  const showAttachButton = !!attachments && (attachments.profile.entryPoint === 'attach-button' || !startIcon);
  const filePicker = useOpenFrameFilePicker(showAttachButton ? attachments.profile : undefined, addAttachmentFiles);
  // A card around the input may own the drop instead (`openframeDropZone={false}`): then the input is no zone at all.
  const dropZone = useOpenFrameDropZone(attachments && openframeDropZone && !disabled ? addAttachmentFiles : undefined);
  // Send waits while a file is uploading or scanning; a message of ready files alone may go out with no text.
  const attachmentsBlockSend = attachmentSummary?.sendBlocked ?? false;
  const hasSendableAttachments = (attachmentSummary?.messageCount ?? 0) > 0;

  // A contenteditable, unlike a textarea, forgets its caret when it loses the focus, and any focus that does not come
  // from a click into it (code, a picker or the `/` list closing, Tab) puts the caret at its start. So the editor keeps
  // its own caret, the way a textarea does: `caretRef` is where it last was, and every such focus puts it back there.
  const caretRef = useRef<Range | null>(null);
  const pointerFocusRef = useRef(false);
  const rememberCaret = useCallback(() => {
    const el = editorRef.current;
    const sel = typeof window !== 'undefined' ? window.getSelection() : null;
    if (!el || !sel || sel.rangeCount === 0 || !el.contains(sel.anchorNode)) return;
    caretRef.current = sel.getRangeAt(0).cloneRange();
  }, []);
  const restoreCaret = useCallback(() => {
    const el = editorRef.current;
    const sel = typeof window !== 'undefined' ? window.getSelection() : null;
    if (!el || !sel) return;
    const saved = caretRef.current;
    if (saved && el.contains(saved.startContainer) && el.contains(saved.endContainer)) {
      sel.removeAllRanges();
      sel.addRange(saved.cloneRange());
    } else placeCaretAtEnd(el);
  }, []);
  useEffect(() => {
    const onSelectionChange = () => {
      if (document.activeElement === editorRef.current) rememberCaret();
    };
    document.addEventListener('selectionchange', onSelectionChange);
    return () => document.removeEventListener('selectionchange', onSelectionChange);
  }, [rememberCaret]);
  const focusEditor = useCallback(() => {
    if (disabled) return;
    editorRef.current?.focus({ preventScroll: true });
  }, [disabled]);

  useEffect(() => {
    if (autoFocus) focusEditor();
  }, [autoFocus, focusEditor]);

  // Surface every value change (typed or imperative) so the composer reconciles
  // its record-link mention chips with the context items.
  useEffect(() => {
    onValueChange?.(value);
  }, [value, onValueChange]);

  // Latest `previewText` for the draft-edit dismissal below, which must fire on
  // `value` and nothing else.
  const previewTextRef = useRef(previewText);
  useEffect(() => {
    previewTextRef.current = previewText;
  });

  // A fresh hover (new `previewText`) re-arms the preview…
  useEffect(() => {
    setPreviewDismissed(false);
  }, [previewText]);

  // …and any draft edit while a preview is showing dismisses it immediately, so
  // keystrokes into the (preview-hidden) editor become visible at once. Keyed on
  // `value` only — depending on `previewText` would re-dismiss on every hover,
  // hence the ref above. A CHANGE of the value, not the mount: a preview the
  // host already holds when the composer (re)mounts — a docked composer is
  // remounted on every conversation switch — is no edit, and must still show.
  const previewValueRef = useRef(value);
  useEffect(() => {
    if (previewValueRef.current === value) return;
    previewValueRef.current = value;
    if (previewTextRef.current) setPreviewDismissed(true);
  }, [value]);

  // Apply a NEW draft value to BOTH the DOM (imperative rebuild) and state. Used
  // by every imperative mutation (commit, setValue, clear, remove). Typing does
  // NOT go through here — the browser owns the DOM and we only read it back.
  const applyValue = useCallback(
    (next: string, caret: 'end' | number = 'end') => {
      const el = editorRef.current;
      if (el) {
        rebuildDom(el, next, metaRef.current);
        if (typeof caret === 'number') placeCaretAtOffset(el, caret);
        else placeCaretAtEnd(el);
        rememberCaret();
        setHasChips(el.querySelector('[data-token]') !== null);
      }
      // Advance the mirror HERE, not only on the next render: `fire` clears the
      // draft and then reads it back within the same tick to decide whether a
      // refused send may restore it.
      valueRef.current = next;
      setValue(next);
    },
    [rememberCaret],
  );

  // ── send ──────────────────────────────────────────────────────────────────
  const fire = useCallback(
    (message: string) => {
      // Over the limit nothing goes out, whichever way the send came (the button, Enter, the imperative `submit`):
      // the backend would refuse it. The draft stays as it is, untrimmed and uncut, for the user to shorten.
      const overLimit = maxLength !== undefined && message.length > maxLength;
      const can =
        (message.length > 0 || allowEmptySend || hasSendableAttachments) &&
        !sending &&
        !disabled &&
        !attachmentsBlockSend &&
        !overLimit;
      if (!can || !onSend) return;
      // Clear FIRST and put it back only if the host refuses, rather than
      // clearing once the send settles. The editor stays typable while `sending`
      // (see `contentEditable` below), and a host whose `onSend` is async —
      // `TicketReplyComposer` awaits a round trip — leaves a window in which the
      // user starts their next message; a deferred clear would silently delete
      // it. Restoring is guarded on the box still being empty for the same
      // reason. `applyValue` advances `valueRef` synchronously, so the guard
      // reads the cleared draft even when `onSend` refuses in the same tick.
      const sentMeta = metaRef.current;
      metaRef.current = new Map();
      applyValue('');
      shouldRefocusRef.current = true;
      focusEditor();
      const restore = () => {
        if (valueRef.current.length > 0) return;
        metaRef.current = sentMeta;
        applyValue(message);
      };
      const result = onSend(message);
      if (result instanceof Promise) {
        void result.then(ok => {
          if (ok === false) restore();
        });
      } else if (result === false) {
        restore();
      }
    },
    [
      allowEmptySend,
      hasSendableAttachments,
      attachmentsBlockSend,
      sending,
      disabled,
      maxLength,
      onSend,
      focusEditor,
      applyValue,
    ],
  );

  const handleSubmit = useCallback(() => {
    fire(valueRef.current.trim());
  }, [fire]);

  useImperativeHandle(
    ref,
    (): ChatInputRef => ({
      focus: () => focusEditor(),
      blur: () => editorRef.current?.blur(),
      clear: () => {
        metaRef.current = new Map();
        applyValue('');
      },
      setValue: (next: string) => {
        applyValue(next);
        requestAnimationFrame(() => focusEditor());
      },
      setValueAndCursor: (next: string, cursorOffset: number) => {
        applyValue(next, Math.max(0, Math.min(cursorOffset, next.length)));
        requestAnimationFrame(() => focusEditor());
      },
      submit: (next: string) => fire(next.trim()),
      getValue: () => valueRef.current,
      removeMentionTrigger: () => {
        applyValue(valueRef.current.replace(MENTION_TRIGGER_AT_END, '$1'));
      },
      commitMention: (token: string, meta?: MentionMeta) => {
        // Multi-select: replace the trailing `@query` being typed with the
        // committed record link + a trailing space (dismisses the trigger so the
        // picker closes; also gives the caret a text node to land in after the
        // chip). Prior committed mentions stay — several chips coexist.
        if (meta) metaRef.current = new Map(metaRef.current).set(token, meta);
        const text = mentionTextOf(token, meta?.label ?? '');
        const v = valueRef.current;
        const next = MENTION_TRIGGER_AT_END.test(v)
          ? v.replace(MENTION_TRIGGER_AT_END, (_whole, lead: string) => `${lead}${text} `)
          : `${v}${v.length > 0 && !v.endsWith(' ') ? ' ' : ''}${text} `;
        applyValue(next);
        requestAnimationFrame(() => focusEditor());
      },
    }),
    [focusEditor, fire, applyValue],
  );

  // ── `@`-mention trigger detection ───────────────────────────────────────────
  const mentionEnabled = !!onMentionQueryChange;
  const mentionQuery = useMemo(() => {
    if (!mentionEnabled) return null;
    const m = value.match(MENTION_TRIGGER_AT_END);
    return m ? (m[2] ?? '') : null;
  }, [value, mentionEnabled]);

  useEffect(() => {
    if (mentionEnabled) onMentionQueryChange?.(mentionQuery);
  }, [mentionEnabled, mentionQuery, onMentionQueryChange]);

  // ── slash-command autocomplete ──────────────────────────────────────────────
  const slashMatch = useMemo(() => (slashCommands ? value.match(SLASH_INPUT_TRIGGER) : null), [value, slashCommands]);
  const slashPrefix = slashMatch ? (slashMatch[1] ?? '') : null;
  const [slashSuggestions, setSlashSuggestions] = useState<SlashCommandSummary[]>([]);
  const [highlightedIdx, setHighlightedIdx] = useState(0);

  useEffect(() => {
    if (slashPrefix == null || !slashCommands) {
      setSlashSuggestions([]);
      return undefined;
    }
    let cancelled = false;
    const ctrl = new AbortController();
    // Named async function rather than an async timer callback: `setTimeout`
    // discards its callback's return value, so a rejection would escape as an
    // unhandled one instead of reaching the handler on the call site below.
    const runFetch = async () => {
      try {
        const next = await slashCommands.fetchCommands(slashPrefix, ctrl.signal);
        if (!cancelled) {
          // Kept in the order drawn (best match, then sections), so the keyboard walks the rows as they are shown.
          setSlashSuggestions(arrangeSlashCommands(next, slashPrefix).map(row => row.command));
          setHighlightedIdx(0);
        }
      } catch (err) {
        if (!cancelled && (err as Error)?.name !== 'AbortError') {
          console.warn('[chat-input] slash-command fetch failed:', err);
        }
      }
    };
    const handle = setTimeout(() => {
      runFetch().catch((err: unknown) => {
        console.warn('[chat-input] slash-command fetch threw unexpectedly:', err);
      });
    }, 150);
    return () => {
      cancelled = true;
      ctrl.abort();
      clearTimeout(handle);
    };
  }, [slashPrefix, slashCommands]);

  const acceptSuggestion = useCallback(
    (cmd: SlashCommandSummary) => {
      metaRef.current = new Map();
      const next = `/${cmd.id} `;
      applyValue(next, next.length);
      setSlashSuggestions([]);
      requestAnimationFrame(() => focusEditor());
    },
    [applyValue, focusEditor],
  );

  // ── the record after a command ──────────────────────────────────────────────
  const {
    open: recordCommand,
    dismiss: dismissRecordPicker,
    reopen: reopenRecordPicker,
  } = useRecordCommand(value, slashCommands);

  // ── when the `/` list and the record picker show (the combobox rule) ─────────────────────────────────────────────
  // Only while the focus is in the composer (the editor or one of them): leaving closes them, coming back opens them
  // again. Esc closes one until the draft changes or the focus leaves and comes back, never just until the focus
  // returns from the picker it closed: moving between the editor and a picker is no leave.
  const [composerFocused, setComposerFocused] = useState(false);
  const composerFocusedRef = useRef(false);
  /** The draft the `/` list was closed on with Esc. */
  const [slashDismissed, setSlashDismissed] = useState<string | null>(null);
  const onComposerFocus = () => {
    if (composerFocusedRef.current) return;
    composerFocusedRef.current = true;
    setComposerFocused(true);
    setSlashDismissed(null);
    reopenRecordPicker();
  };
  const onComposerBlur = (e: FocusEvent<HTMLDivElement>) => {
    const next = e.relatedTarget as Node | null;
    if (next && e.currentTarget.contains(next)) return;
    composerFocusedRef.current = false;
    setComposerFocused(false);
  };
  const slashOpen = composerFocused && slashPrefix !== null && slashDismissed !== value && slashSuggestions.length > 0;
  const canPickRecord = useCanPickRecords(recordCommand?.command.recordSource);
  const pickRecord = (record: PickedRecord) => {
    if (!recordCommand) return;
    dismissRecordPicker();
    if (!slashCommands?.onPickRecord?.(recordCommand.command, record)) {
      // A playbook picked from its group is followed by a space: the record it works on, if any, is asked for next.
      const next = recordCommand.command.recordSource === PLAYBOOK_GROUP_SOURCE ? ' ' : '';
      applyValue(`/${recordCommand.command.id} ${record.value}${next}`);
    }
    requestAnimationFrame(() => focusEditor());
  };
  // Closed without a pick: the words searched for stay after the command, and go out as they are.
  const closeRecordPicker = (query: string) => {
    if (!recordCommand) return;
    dismissRecordPicker();
    if (query !== recordCommand.typed) applyValue(`/${recordCommand.command.id} ${query}`);
    requestAnimationFrame(() => focusEditor());
  };

  // ── editor events ───────────────────────────────────────────────────────────
  const syncFromDom = useCallback(() => {
    const el = editorRef.current;
    if (!el) return;
    // Typing can DELETE a chip (they are atomic `contentEditable=false` nodes),
    // so the flag has to be re-read here too, not just where chips are built.
    setHasChips(el.querySelector('[data-token]') !== null);
    setValue(serialize(el));
  }, []);

  const handleInput = useCallback(() => {
    if (isComposingRef.current) return; // mid-IME: the browser owns the DOM
    syncFromDom();
  }, [syncFromDom]);

  const handlePaste = useCallback(
    (e: ClipboardEvent<HTMLDivElement>) => {
      e.preventDefault();
      // Files (a screenshot, files copied in a file manager) go to the tray; only with the OpenFrame prop set.
      const pastedFiles = addAttachmentFiles ? Array.from(e.clipboardData.files ?? []) : [];
      if (addAttachmentFiles && pastedFiles.length > 0) addAttachmentFiles(pastedFiles);
      const text = e.clipboardData.getData('text/plain');
      if (!text) return;
      insertTextAtCaret(text);
      syncFromDom();
    },
    [syncFromDom, addAttachmentFiles],
  );

  const handleStop = useCallback(async () => {
    if (!onStop || isStopping) return;
    setIsStopping(true);
    try {
      await onStop();
    } catch {
      setIsStopping(false);
    }
  }, [onStop, isStopping]);

  const isStopMode = sending && !!onStop;

  const handleKeyDown = useCallback(
    (e: KeyboardEvent<HTMLDivElement>) => {
      if (slashOpen) {
        if (e.key === 'Escape') {
          e.preventDefault();
          setSlashDismissed(valueRef.current);
          return;
        }
        if (e.key === 'ArrowDown') {
          e.preventDefault();
          setHighlightedIdx(i => (i + 1) % slashSuggestions.length);
          return;
        }
        if (e.key === 'ArrowUp') {
          e.preventDefault();
          setHighlightedIdx(i => (i - 1 + slashSuggestions.length) % slashSuggestions.length);
          return;
        }
        if (e.key === 'Tab' || (e.key === 'Enter' && !e.shiftKey)) {
          e.preventDefault();
          const sel = slashSuggestions[highlightedIdx];
          if (sel) acceptSuggestion(sel);
          return;
        }
      }

      if (mentionQuery !== null) {
        if (e.key === 'Escape') {
          e.preventDefault();
          applyValue(valueRef.current.replace(MENTION_TRIGGER_AT_END, '$1'));
          return;
        }
        if (e.key === 'Enter' && !e.shiftKey) {
          e.preventDefault();
          return;
        }
      }

      // No Esc is ours while an IME composition ends: that Esc cancels the composition (WebKit fires compositionend
      // before that keydown, so keyCode 229 is the only sign of it there).
      const escape = e.key === 'Escape' && !isComposingRef.current && !e.nativeEvent.isComposing && e.keyCode !== 229;

      // The host's layer over the input first (the `+` menu a tap opened), so one Esc closes the top thing only.
      if (escape && onEscape?.()) {
        e.preventDefault();
        return;
      }

      // Esc stops the reply exactly as the Stop button does, and only when it is armed: the stop endpoint answers 409
      // with nothing running. preventDefault tells a host's own Esc (the Mingo sheet closing) that this one is taken.
      if (escape && isStopMode) {
        e.preventDefault();
        void handleStop();
        return;
      }

      if (e.key === 'Enter') {
        if (e.shiftKey) {
          e.preventDefault();
          insertTextAtCaret('\n');
          syncFromDom();
        } else {
          e.preventDefault();
          handleSubmit();
        }
      }
    },
    [
      slashSuggestions,
      slashOpen,
      highlightedIdx,
      acceptSuggestion,
      handleSubmit,
      mentionQuery,
      applyValue,
      syncFromDom,
      onEscape,
      isStopMode,
      handleStop,
    ],
  );

  // Delegated remove: a click on a chip's ⊗ (Tag's `onClose` button, inside a
  // `[data-token]` wrapper). Strip that token from the draft → value change →
  // host drops the matching context item.
  const handleEditorMouseDown = useCallback(
    (e: MouseEvent<HTMLDivElement>) => {
      const target = e.target as HTMLElement;
      const chip = target.closest<HTMLElement>('[data-token]');
      if (!chip || !target.closest('button')) return;
      e.preventDefault(); // keep editor focus; don't move the caret into the chip
      const text = mentionTextOf(chip.dataset.token ?? '', chip.dataset.label ?? '');
      const next = valueRef.current
        .replace(`${text} `, '')
        .replace(text, '')
        .replace(/[^\S\n]{2,}/g, ' ')
        .replace(/^[^\S\n]+/, '');
      applyValue(next);
      requestAnimationFrame(() => focusEditor());
    },
    [applyValue, focusEditor],
  );

  // ── refocus after send/await transitions ────────────────────────────────────
  useEffect(() => {
    if (!sending) setIsStopping(false);
  }, [sending]);
  useEffect(() => {
    const wasSending = prevSendingRef.current;
    prevSendingRef.current = sending;
    if (wasSending && !sending && shouldRefocusRef.current && !awaitingResponse && !disabled) {
      shouldRefocusRef.current = false;
      focusEditor();
    }
  }, [sending, awaitingResponse, disabled, focusEditor]);
  useEffect(() => {
    const wasAwaiting = prevAwaitingResponseRef.current;
    prevAwaitingResponseRef.current = awaitingResponse;
    if (!wasAwaiting || awaitingResponse || !shouldRefocusRef.current || disabled) return undefined;
    shouldRefocusRef.current = false;
    const id = requestAnimationFrame(() => focusEditor());
    return () => cancelAnimationFrame(id);
  }, [awaitingResponse, disabled, focusEditor]);

  // The length the backend counts: the trimmed draft as `fire` sends it, a mention chip as its record link.
  const sendLength = value.trim().length;
  const overLimit = maxLength !== undefined && sendLength > maxLength;
  const hasContent = sendLength > 0 || allowEmptySend || hasSendableAttachments;
  const sendDisabled = sending || disabled || !hasContent || attachmentsBlockSend || overLimit;
  const isEmpty = value.length === 0;
  // Non-destructive ghost preview (e.g. a hovered quick-action's full prompt).
  // Shown whenever a `previewText` is set (even over an existing draft): the
  // editor's real value is NEVER touched — it's just visually hidden behind the
  // ghost while previewing, and reappears verbatim once `previewText` clears.
  // Declarative, no `setValue` / draft save-restore. Suppressed the moment the
  // user edits the draft (`previewDismissed`) so typing is never hidden.
  const showPreview = !sending && !disabled && !!previewText && !previewDismissed;

  // The input's own chrome (border, fill, focus and hover). Without attachments it is the row's, as it always was;
  // with them it moves to a box that holds the row and the tray (over it for Fae, under it for Mingo).
  const boxChrome = [
    !hideBorder && 'rounded-[6px] border border-ods-border bg-ods-card',
    !hideBorder && (focused ? 'border-ods-accent' : !disabled && 'hover:border-ods-border-hover hover:bg-ods-bg-hover'),
    !hideBorder && disabled && '!cursor-not-allowed bg-ods-bg',
    hideBorder && 'bg-transparent',
  ];
  const renderBox = (row: ReactNode): ReactNode => {
    if (!attachments) return row;
    const tray = (
      <OpenFrameAttachmentTray
        items={attachments.items}
        profile={attachments.profile}
        onRemove={attachments.onRemove}
      />
    );
    const above = attachments.profile.trayPlacement === 'above';
    return (
      <div data-openframe-attachments={attachments.profile.product} className={cn('flex w-full flex-col', boxChrome)}>
        {above && tray}
        {row}
        {!above && tray}
      </div>
    );
  };

  return (
    <div
      className={cn(
        fullWidth ? 'w-full flex-shrink-0' : 'mx-auto w-full max-w-ods-content-narrow flex-shrink-0',
        className,
      )}
    >
      {awaitingResponse ? (
        // Hand-off bar (fae chat v2): who has the conversation now, and that a
        // reply is on its way. Same 48px height as the editor row it replaces,
        // so the thread above does not jump when the chat is handed off.
        <div
          role="status"
          className="flex min-h-11 w-full items-center justify-center gap-[var(--spacing-system-xs)] rounded-md border border-ods-border bg-ods-bg p-[var(--spacing-system-sf)] md:min-h-12"
        >
          {awaitingTeam && awaitingTeam.length > 0 && (
            <AvatarStack
              people={awaitingTeam}
              total={awaitingTeamCount}
              size="xs"
              ringClassName="ring-ods-bg"
              label="Technicians"
            />
          )}
          <p className="min-w-0 truncate text-ods-text-primary text-h4">Handed off to your technical support team</p>
          <ChatTypingIndicator size="sm" dotClassName="bg-ods-text-secondary" />
        </div>
      ) : (
        <div className="relative" {...dropZone.handlers} onFocus={onComposerFocus} onBlur={onComposerBlur}>
          {attachments && openframeDropZone && <OpenFrameDropOverlay visible={dropZone.dragging} />}
          {filePicker.input}
          <SlashCommandSuggestions
            commands={slashOpen ? slashSuggestions : []}
            query={slashPrefix ?? ''}
            highlightedIdx={highlightedIdx}
            onHover={setHighlightedIdx}
            onSelect={acceptSuggestion}
            resolveSourceIcon={slashCommands?.resolveSourceIcon}
            onAction={slashCommands?.onAction}
          />
          {composerFocused && recordCommand?.command.recordSource && canPickRecord && (
            <RecordPicker
              key={recordCommand.command.id}
              command={recordCommand.command.id}
              source={recordCommand.command.recordSource}
              noun={recordCommand.command.recordType}
              initialQuery={recordCommand.typed}
              onPick={pickRecord}
              onClose={closeRecordPicker}
              className="right-0 mb-[var(--spacing-system-xsf)] w-auto max-w-none"
            />
          )}
          {/* Mouse-only focus proxy for the contenteditable — deliberately has
              no key handler: keyboard users tab straight into the editor. */}
          {renderBox(
            <div
              onMouseDown={e => {
                if (e.target === e.currentTarget) {
                  e.preventDefault();
                  focusEditor();
                }
              }}
              className={cn(
                // `items-center` keeps the empty single-line text AND a mention chip
                // vertically centered the same way. With a chip in the box, `py-1.5`
                // (6px) pairs with the editor's `leading-9` (36px) → that row is
                // 36 + 2*6 = 48px. The 36px line box is just barely above the 32px
                // chip (incl. its ~3.5px vertical-align overhead), so there's almost
                // no slack for the chip to drift in → it reads as centered.
                // A chipless row is shorter than its content box and the `min-h-*`
                // here is what sets its height: 48px from `md` up, 44px below.
                'group flex min-h-11 w-full cursor-text items-center gap-2 px-3 py-1.5 transition-colors duration-200 md:min-h-12',
                // With attachments the box around the row and its tray draws the chrome instead.
                attachments ? 'bg-transparent' : boxChrome,
              )}
            >
              {showAttachButton && (
                <span className="flex h-6 shrink-0 items-center">
                  <OpenFrameAttachButton onClick={filePicker.open} disabled={disabled} />
                </span>
              )}
              {startIcon && <span className="flex h-6 shrink-0 items-center">{startIcon}</span>}

              <div className="relative min-w-0 flex-1">
                {/* No chip-line override on the placeholder: it only renders while
                  the draft is EMPTY, so the editor is always on its plain line
                  box here. `data-editor-ghost` (here and on the preview) pins
                  both overlays to 16px on phones alongside `data-editor` — the
                  iOS focus-zoom rule in app-globals.css. */}
                {isEmpty && !showPreview && (
                  <span
                    data-editor-ghost
                    className={cn(
                      // One line, clipped with an ellipsis (Figma 954:28455): the
                      // disabled copy is a sentence, and the panel's narrowest
                      // width does not fit it — wrapped, it ran under the row.
                      'pointer-events-none absolute left-0 top-0 w-full select-none truncate text-h4',
                      // Disabled reads as disabled (Figma 954:28455): the copy says
                      // why, and the colour says it is not an invitation to type.
                      disabled ? 'text-ods-text-disabled' : 'text-ods-text-secondary',
                    )}
                  >
                    {disabled ? disabledPlaceholder : placeholder}
                  </span>
                )}
                {/* Ghost preview of a hovered quick-action's prompt. Overlaid like
                  the placeholder and CLAMPED to one line (truncate): the row's
                  height must not change on hover. An in-flow multi-line preview
                  would grow the composer → shift the chip strip up → move the
                  hovered chip out from under the cursor → hover-end → shrink →
                  chip back under the cursor — an infinite grow/shrink
                  oscillation (smeared flicker); an upward overlay would cover
                  the chips instead. Muted color reads as a preview, not typed
                  text; clearing `previewText` restores the (opacity-hidden)
                  editor. */}
                {showPreview && (
                  <p
                    data-editor-ghost
                    className={cn(
                      'pointer-events-none absolute inset-x-0 top-0 m-0 select-none truncate text-ods-text-secondary text-h4',
                      hasChips && '!leading-9',
                    )}
                  >
                    {previewText}
                  </p>
                )}
                {/* UNCONTROLLED contenteditable: React renders it WITHOUT children
                  and never reconciles its content — all text/chips are managed
                  imperatively (browser owns typing/delete; we own chip insert). */}
                {/* `role="textbox"` on a contenteditable div: it IS focusable,
                  and a rich text input with inline chips has no native
                  element to use instead. */}
                <div
                  ref={editorRef}
                  data-editor
                  role="textbox"
                  aria-multiline="true"
                  // Named by what it shows: locked, the lock's copy is the name.
                  aria-label={
                    disabled ? disabledPlaceholder : typeof placeholder === 'string' ? placeholder : 'Message'
                  }
                  // `sending` blocks SENDING, never typing. Taking
                  // `contentEditable` away under a focused editor blurs it, and
                  // iOS dismisses the keyboard on blur; restoring it re-establishes
                  // the input session (and the refocus-after-send effect below
                  // re-presents the keyboard once more), so on a phone the keyboard
                  // flashed shut and open again around every send — repeatedly,
                  // because a host's `sending` toggles once per phase of a turn
                  // (`chatLoading` in `embeddable-chat` is `isTyping ||
                  // isCompacting`, and the legacy Mingo page adds dialog creation).
                  // Nothing is lost by staying editable: `fire()` and the send
                  // button are both gated on `sending` already, so a draft typed
                  // while a turn streams simply waits for its turn — Enter is a
                  // no-op until the send button lights back up. Only `disabled` —
                  // the transport is gone — takes the editor out of service.
                  contentEditable={!disabled}
                  suppressContentEditableWarning
                  spellCheck
                  onInput={handleInput}
                  onKeyDown={handleKeyDown}
                  onPaste={handlePaste}
                  onMouseDown={handleEditorMouseDown}
                  onPointerDown={() => {
                    pointerFocusRef.current = true;
                  }}
                  onPointerUp={() => {
                    pointerFocusRef.current = false;
                  }}
                  onCompositionStart={() => {
                    isComposingRef.current = true;
                  }}
                  onCompositionEnd={() => {
                    isComposingRef.current = false;
                    syncFromDom();
                  }}
                  onFocus={() => {
                    setFocused(true);
                    // A click places the caret where it lands. Any other focus gets back the caret it had, once the
                    // browser has placed its own (at the start, right after the focus events).
                    if (pointerFocusRef.current) pointerFocusRef.current = false;
                    else
                      queueMicrotask(() => {
                        if (document.activeElement === editorRef.current) restoreCaret();
                      });
                  }}
                  onBlur={() => {
                    rememberCaret();
                    setFocused(false);
                  }}
                  className={cn(
                    'max-h-[160px] overflow-y-auto overscroll-contain whitespace-pre-wrap break-words outline-none',
                    // While a ghost preview shows, the editor stays IN FLOW (it
                    // alone drives the row height, which must NOT change on hover —
                    // see the preview comment above) and is only made transparent;
                    // the absolutely-positioned single-line preview paints over it.
                    showPreview && 'opacity-0',
                    // WITH chips, `leading-9` (36px) sits just above the 32px chip's
                    // line-box need (~35.5px incl. vertical-align overhead): the LINE
                    // drives row height (deterministic 48px, no overflow) AND the
                    // near-zero slack keeps the chip centered against the `align-top`
                    // `h-9` wrapper `buildChipEl` gives it. ~4px gap between wrapped
                    // chip rows.
                    // WITHOUT chips there is nothing tall to center, and forcing the
                    // same 36px box on 14px phone text (`text-h4`) put a blank line's
                    // worth of air between every wrapped row — so plain drafts keep
                    // `text-h4`'s own responsive line-height (20px / 24px at md).
                    // `min-h-*` pins the single-line box even when EMPTY: a
                    // non-editable (`contentEditable=false`, i.e. `disabled`) empty div
                    // would otherwise collapse to 0px, and `items-center` would
                    // re-center the shorter wrapper in the row — dropping the `top-0`
                    // placeholder down.
                    'text-ods-text-primary text-h4',
                    hasChips ? 'min-h-9 !leading-9' : 'min-h-[var(--font-line-space-h4-body)]',
                    'scrollbar-thin scrollbar-track-transparent scrollbar-thumb-ods-border/30 hover:scrollbar-thumb-ods-text-secondary/30',
                    disabled && 'cursor-not-allowed',
                  )}
                />
              </div>

              {attachmentSummary && attachments && attachments.items.length > 0 && (
                <OpenFrameAttachmentCounter summary={attachmentSummary} />
              )}
              {endIcon && <span className="flex h-6 shrink-0 items-center">{endIcon}</span>}

              <Button
                variant="bare"
                size="icon-sm"
                type="button"
                aria-label={isStopMode ? 'Stop generation' : 'Send message'}
                // Send is armed (the accent) while the editor has focus. Stop stays neutral wherever focus sits.
                data-state={focused && !isStopMode ? 'active' : undefined}
                onClick={isStopMode ? handleStop : handleSubmit}
                disabled={isStopMode ? isStopping : sendDisabled}
                className="shrink-0"
              >
                {isStopMode ? <StopCircleIcon size={20} /> : <Send01Icon size={20} />}
              </Button>
            </div>,
          )}
          {(showsLengthNote(sendLength, maxLength) || attachmentSummary) && (
            <div
              data-testid="chat-input-notes"
              className={cn(
                // `empty:hidden`: an attachment summary with nothing to say renders no notes.
                'flex flex-col gap-[var(--spacing-system-xxs)] pt-[var(--spacing-system-xxs)] empty:hidden',
                // With `hideBorder` the input sits in its host's card (ChatComposer's context mode), so the
                // notes take the row's inset instead of touching the card's border.
                hideBorder && 'px-[var(--spacing-system-sf)] pb-[var(--spacing-system-xsf)]',
              )}
            >
              {showsLengthNote(sendLength, maxLength) && (
                <ChatInputLengthNote length={sendLength} maxLength={maxLength} />
              )}
              {attachmentSummary && <OpenFrameAttachmentNotes summary={attachmentSummary} />}
            </div>
          )}
        </div>
      )}
    </div>
  );
});

ChatInput.displayName = 'ChatInput';

export { ChatInput };
