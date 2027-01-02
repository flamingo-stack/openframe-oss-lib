'use client';

/** The message box's content: draft text to DOM and back. The editor is a contenteditable the browser owns. */

import type { ReactNode } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import {
  extractRecordLinks,
  parseRecordHref,
  recordHref,
  recordLinkMarkdown,
} from '../../../chat-protocol/record-link';
import { Tag } from '../../ui/tag';
import type { MentionMeta } from '../types';

/** A committed `@`-mention is a RECORD LINK in the draft text (`[MacBook Pro](record://device/<id>)`,
 *  `chat-protocol/record-link.ts`), the one grammar a record is named by: the user's message carries the same link an
 *  answer does. The editor renders each one as an inline chip; a chip's token is the record's href. */
export const mentionTextOf = (href: string, label: string): string => {
  const record = parseRecordHref(href);
  return record ? recordLinkMarkdown(record, label) : label;
};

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
export function serialize(el: HTMLElement): string {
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
export function rebuildDom(el: HTMLElement, value: string, meta: Map<string, MentionMeta>): void {
  el.replaceChildren();
  for (const seg of parseSegments(value, meta)) {
    if (seg.kind === 'text') el.appendChild(document.createTextNode(seg.text));
    else el.appendChild(buildChipEl(seg.token, seg.label, seg.icon));
  }
  if (needsLinePlaceholder(value)) el.appendChild(document.createElement('br'));
}

/** Place the caret at a character offset in a PLAIN-text editor (no chips) —
 *  used only by `setValueAndCursor` (slash prefill). */
export function placeCaretAtOffset(el: HTMLElement, offset: number): void {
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
export function insertTextAtCaret(text: string): void {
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
