'use client';

/**
 * A `Textarea` whose text holds chips: an atomic piece of text (a record, an answer filled in later) shown by its name
 * and kept in the value as its token. The box, its type step and its loading form are the `Textarea`'s own. What a token
 * looks like in the text is the host's grammar: `parse` takes the value apart, `write` writes one chip back.
 */
import {
  type ClipboardEvent,
  type KeyboardEvent,
  forwardRef,
  useEffect,
  useImperativeHandle,
  useLayoutEffect,
  useRef,
} from 'react';

import { cn } from '../../utils/cn';
import { FieldWrapper } from './field-wrapper';
import { useLoadingScope } from './loading-scope';
import { TEXTAREA_BOX_CLASS, Textarea, textareaBoxHeight } from './textarea';

/** One chip of the text. */
export interface TextChip {
  /** What identifies it; `write` turns it into the text it is stored as. */
  token: string;
  /** What the person reads. */
  label: string;
}

export interface ChipTextareaRef {
  /** Puts a chip where the caret last was in this box, else at its end. */
  insert: (chip: TextChip) => void;
}

export interface ChipTextareaProps {
  id?: string;
  value: string;
  onChange: (value: string) => void;
  /** The value taken apart: its text, and its chips in place. */
  parse: (value: string) => ReadonlyArray<string | TextChip>;
  /** One chip as the value holds it. */
  write: (token: string) => string;
  label?: string;
  error?: string;
  'aria-label'?: string;
  required?: boolean;
  disabled?: boolean;
  placeholder?: string;
  /** How many lines it opens at (the `Textarea`'s own default); it grows with what is typed. */
  rows?: number;
  className?: string;
}

const CHIP_CLASS = 'inline-block rounded bg-ods-accent px-[var(--spacing-system-xxs)] text-ods-text-on-accent';

/**
 * An invisible character after a chip that ends the box. A chip cannot be edited, so with nothing after it the browser
 * puts the caret inside the chip, and every key is lost. Never part of the value.
 */
const CARET_SPOT = '\u200b';

const isChip = (node: Node | null): boolean => node instanceof HTMLElement && node.dataset.token !== undefined;

/** Gives the caret somewhere to stand when a chip ends the box. */
function keepEndEditable(box: HTMLElement) {
  box.normalize();
  if (isChip(box.lastChild)) box.append(CARET_SPOT);
}

/** The box's content as the value: text verbatim, each chip as `write` writes it. */
export function readChipText(root: Node, write: (token: string) => string): string {
  let text = '';
  const read = (node: Node) => {
    for (const child of Array.from(node.childNodes)) {
      const token = child instanceof HTMLElement ? child.dataset.token : undefined;
      if (token) text += write(token);
      else if (child.nodeType === Node.TEXT_NODE)
        text += (child.textContent ?? '')
          .split(CARET_SPOT)
          .join('')
          .replace(/\u00a0/g, ' ');
      // The break a browser keeps at the very end holds the line open; it is no line of the text.
      else if (child.nodeName === 'BR') text += child === root.lastChild ? '' : '\n';
      else {
        // A browser wraps a new line in a block of its own.
        if (text && child.nodeName === 'DIV') text += '\n';
        read(child);
      }
    }
  };
  read(root);
  return text;
}

function chipElement({ token, label }: TextChip): HTMLSpanElement {
  const chip = document.createElement('span');
  chip.contentEditable = 'false';
  chip.dataset.token = token;
  chip.className = CHIP_CLASS;
  chip.textContent = label;
  return chip;
}

const nodeOf = (segment: string | TextChip): Node =>
  typeof segment === 'string' ? document.createTextNode(segment) : chipElement(segment);

/**
 * Whether the box still shows what `segments` say. A chip that is called something else now, or is text now, is drawn
 * again at once; a token typed by hand becomes a chip only once the person has left the box, so the caret never jumps.
 */
function showsSegments(box: HTMLElement, segments: ReadonlyArray<string | TextChip>): boolean {
  const chips = segments.filter(segment => typeof segment !== 'string');
  const labels = new Map(chips.map(({ token, label }) => [token, label]));
  const drawn = Array.from(box.querySelectorAll<HTMLElement>('[data-token]'));
  if (drawn.some(chip => labels.get(chip.dataset.token ?? '') !== chip.textContent)) return false;
  return drawn.length === chips.length || box.contains(document.activeElement);
}

export const ChipTextarea = forwardRef<ChipTextareaRef, ChipTextareaProps>((props, ref) => {
  const { id, value, onChange, parse, write, label, error, required, disabled, placeholder, rows, className } = props;
  const loading = useLoadingScope();
  const box = useRef<HTMLDivElement | null>(null);
  const caret = useRef<Range | null>(null);

  // Drawn by hand: React must not redraw a text under the caret. Only a change from outside draws it again.
  useLayoutEffect(() => {
    const el = box.current;
    if (!el) return;
    const segments = parse(value);
    if (readChipText(el, write) === value && showsSegments(el, segments)) return;
    el.replaceChildren(...segments.map(nodeOf));
    keepEndEditable(el);
  });

  // Where the caret last was in this box: a button that inserts a chip takes the focus away from it.
  useEffect(() => {
    const keep = () => {
      const selection = window.getSelection();
      if (!selection || selection.rangeCount === 0 || !box.current?.contains(selection.anchorNode)) return;
      caret.current = selection.getRangeAt(0).cloneRange();
    };
    document.addEventListener('selectionchange', keep);
    return () => document.removeEventListener('selectionchange', keep);
  }, []);

  const changed = () => {
    if (!box.current) return;
    keepEndEditable(box.current);
    onChange(readChipText(box.current, write));
  };

  useImperativeHandle(ref, () => ({
    insert: chip => {
      const el = box.current;
      if (!el || disabled) return;
      const range = caret.current;
      const element = chipElement(chip);
      if (range && el.contains(range.startContainer)) {
        range.deleteContents();
        range.insertNode(element);
        range.setStartAfter(element);
        range.collapse(true);
      } else {
        const text = readChipText(el, write);
        if (text && !/\s$/.test(text)) el.append(' ');
        el.append(element);
      }
      changed();
    },
  }));

  // `execCommand` is the one edit a contentEditable box keeps on its own undo history: a hand-built insert breaks Undo.
  const paste = (event: ClipboardEvent) => {
    event.preventDefault();
    document.execCommand('insertText', false, event.clipboardData.getData('text/plain'));
  };
  const press = (event: KeyboardEvent) => {
    if (event.key === 'Enter') {
      event.preventDefault();
      document.execCommand('insertLineBreak');
    }
    // The invisible character goes first, so one press deletes the chip before it.
    const at = window.getSelection()?.anchorNode;
    if (event.key === 'Backspace' && at instanceof Text && at.data === CARET_SPOT) at.remove();
  };

  return (
    <FieldWrapper label={label} error={error} errorSlot={'error' in props}>
      {loading && <Textarea rows={rows} className={className} />}
      <div className={cn('relative', loading && 'hidden')}>
        <div
          id={id}
          ref={box}
          role="textbox"
          aria-label={props['aria-label']}
          aria-multiline="true"
          aria-required={required}
          aria-disabled={disabled}
          aria-invalid={error ? true : undefined}
          contentEditable={!disabled}
          suppressContentEditableWarning
          onInput={changed}
          onPaste={paste}
          onKeyDown={press}
          style={{ minHeight: textareaBoxHeight(rows) }}
          className={cn(
            TEXTAREA_BOX_CLASS,
            // A block, because its chips sit in the text.
            'block whitespace-pre-wrap break-words border-ods-border bg-ods-card text-ods-text-primary outline-none focus:border-ods-accent',
            disabled ? 'cursor-not-allowed bg-ods-bg' : 'hover:border-ods-border-hover',
            error && 'border-ods-error hover:border-ods-error focus:border-ods-error',
            className,
          )}
        />
        {!value && placeholder && (
          <span
            aria-hidden
            className="pointer-events-none absolute left-[var(--spacing-system-sf)] top-[var(--spacing-system-sf)] text-ods-text-secondary text-h4"
          >
            {placeholder}
          </span>
        )}
      </div>
    </FieldWrapper>
  );
});
ChipTextarea.displayName = 'ChipTextarea';
