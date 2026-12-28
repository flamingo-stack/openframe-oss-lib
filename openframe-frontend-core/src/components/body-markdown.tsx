'use client';

import { cn } from '../utils/cn';
import { SimpleMarkdownRenderer } from './ui/markdown/simple-markdown-renderer';
import type { TextSizeConfig } from './ui/markdown/text-size';

/**
 * Body text sizes: the text is `text-h4` at its own line height (the engine's paragraph class carries
 * `leading-relaxed`, which would make a comment's clamped tile taller than its three-line box), and headings stay at
 * body scale, never an article's.
 */
const BODY_LINE = 'leading-[var(--font-line-space-h4-body)]';
const BODY_TEXT_SIZE: TextSizeConfig = {
  preset: 'compact',
  overrides: {
    h1: 'text-h3',
    h2: 'text-h3',
    h3: 'text-h3',
    h4: 'text-h4',
    h5: 'text-h4',
    h6: 'text-h4',
    p: cn('mb-2 text-h4', BODY_LINE),
    li: cn('text-h4', BODY_LINE),
    blockquote: 'text-h4',
  },
};

/** The same map one step down and in the quiet grey: an FAQ's answer under its question. */
const NOTE_LINE = 'leading-[var(--font-line-space-h6-caption)]';
const NOTE_TEXT = cn('text-ods-text-secondary text-h6', NOTE_LINE);
const NOTE_TEXT_SIZE: TextSizeConfig = {
  preset: 'compact',
  overrides: {
    h1: 'text-h4',
    h2: 'text-h4',
    h3: 'text-h4',
    h4: 'text-h6',
    h5: 'text-h6',
    h6: 'text-h6',
    p: cn('mb-2', NOTE_TEXT),
    li: NOTE_TEXT,
    blockquote: 'text-h6',
  },
};

const BODY_MARKDOWN_SIZE = {
  body: { textSize: BODY_TEXT_SIZE, className: 'text-ods-text-primary text-h4' },
  note: { textSize: NOTE_TEXT_SIZE, className: 'text-ods-text-secondary text-h6' },
} as const;

export interface BodyMarkdownProps {
  /** The markdown, as typed in its editor. */
  content: string;
  /** `body` (default): the interface's body text. `note`: small grey text under a title of its own. */
  size?: keyof typeof BODY_MARKDOWN_SIZE;
  className?: string;
}

/**
 * Markdown at body text size, for a short text inside the interface: a comment (read in full or as a three-line tile)
 * and an FAQ answer. Drawn by the one markdown engine, its sanitizer included. The editor of such a text previews with
 * it too, so what is typed is what is shown.
 */
export function BodyMarkdown({ content, size = 'body', className }: BodyMarkdownProps) {
  const { textSize, className: sizeClass } = BODY_MARKDOWN_SIZE[size];
  return <SimpleMarkdownRenderer content={content} textSize={textSize} className={cn(sizeClass, className)} />;
}
