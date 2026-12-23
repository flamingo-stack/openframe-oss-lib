'use client';

import { cn } from '../utils/cn';
import { SimpleMarkdownRenderer } from './ui/markdown/simple-markdown-renderer';
import type { TextSizeConfig } from './ui/markdown/text-size';

/**
 * A comment's text sizes: body text is the comment's own `text-h4` at its own line height (the engine's paragraph
 * class carries `leading-relaxed`, which would make a clamped tile taller than its three-line box), and headings
 * stay at comment scale, never an article's.
 */
const COMMENT_LINE = 'leading-[var(--font-line-space-h4-body)]';
const COMMENT_TEXT_SIZE: TextSizeConfig = {
  preset: 'compact',
  overrides: {
    h1: 'text-h3',
    h2: 'text-h3',
    h3: 'text-h3',
    h4: 'text-h4',
    h5: 'text-h4',
    h6: 'text-h4',
    p: cn('mb-2 text-h4', COMMENT_LINE),
    li: cn('text-h4', COMMENT_LINE),
    blockquote: 'text-h4',
  },
};

export interface CommentMarkdownProps {
  /** The comment's markdown, as typed in the comment box. */
  content: string;
  className?: string;
}

/**
 * THE comment body: a comment's markdown drawn by the one markdown engine (its sanitizer included), at comment scale.
 * Every comment surface draws its bodies with it (the comment card, read in full or as a three-line tile) and the
 * comment box previews with it, so what is typed is what is posted. An FAQ answer is drawn with it too.
 */
export function CommentMarkdown({ content, className }: CommentMarkdownProps) {
  return (
    <SimpleMarkdownRenderer
      content={content}
      textSize={COMMENT_TEXT_SIZE}
      className={cn('text-ods-text-primary text-h4', className)}
    />
  );
}
