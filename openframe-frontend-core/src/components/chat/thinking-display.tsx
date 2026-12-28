'use client';

import { forwardRef } from 'react';
import { cn } from '../../utils/cn';
import { SimpleMarkdownRenderer } from '../ui/markdown/simple-markdown-renderer';
import { ActivityRow } from './activity-row';
import type { ThinkingDisplayProps } from './types';

/**
 * Escape `<` so a markdown renderer that passes HTML through (rehypeRaw) doesn't treat an XML-like token in Claude's
 * thinking output as an element. `<` → `&lt;` keeps the visible character without breaking blockquote `>` markers.
 */
function escapeThinkingTags(text: string): string {
  return text.replace(/</g, '&lt;');
}

// Tame SimpleMarkdownRenderer for the muted "thought" aesthetic:
//  - all text in secondary tone with small size
//  - bold pops back to primary so emphasis still reads
//  - tighter paragraph/list/heading spacing (renderer ships with mt-8 mb-4)
//  - flatter horizontal rules
//  - inline-code visually quieter inside thoughts
//  - fenced code blocks (`.code-block-container`) lose the renderer's `my-6`
//    and inner `p-4` so they sit flush with surrounding paragraphs
const thoughtMdClasses = [
  // Body & lists — muted grey, never white.
  '[&_p]:!text-sm [&_p]:!text-ods-text-secondary [&_p]:!leading-snug [&_p]:!my-2 [&_p:first-child]:!mt-0 [&_p:last-child]:!mb-0',
  '[&_li]:!text-sm [&_li]:!text-ods-text-secondary [&_li]:!leading-snug',
  '[&_ul]:!my-2 [&_ol]:!my-2 [&_ul]:!pl-5 [&_ol]:!pl-5',
  // Inline emphasis stays grey too. Bold pops via weight (no color shift),
  // italic via slant — neither is allowed to brighten into white.
  '[&_strong]:!text-ods-text-secondary [&_strong]:!font-semibold',
  '[&_em]:!text-ods-text-secondary',
  // Headings — SimpleMarkdownRenderer paints them `text-ods-text-primary`
  // by default. Override every level back to secondary grey so headings
  // don't suddenly turn white inside a thought block.
  '[&_h1]:!text-sm [&_h1]:!text-ods-text-secondary [&_h1]:!font-semibold [&_h1]:!mt-3 [&_h1]:!mb-1 [&_h1]:!pb-0 [&_h1]:!border-0',
  '[&_h2]:!text-sm [&_h2]:!text-ods-text-secondary [&_h2]:!font-semibold [&_h2]:!mt-3 [&_h2]:!mb-1 [&_h2]:!pb-0 [&_h2]:!border-0',
  '[&_h3]:!text-sm [&_h3]:!text-ods-text-secondary [&_h3]:!font-semibold [&_h3]:!mt-3 [&_h3]:!mb-1',
  '[&_h4]:!text-sm [&_h4]:!text-ods-text-secondary [&_h4]:!font-semibold [&_h4]:!mt-2 [&_h4]:!mb-1',
  '[&_h5]:!text-sm [&_h5]:!text-ods-text-secondary [&_h5]:!font-semibold [&_h5]:!mt-2 [&_h5]:!mb-1',
  '[&_h6]:!text-sm [&_h6]:!text-ods-text-secondary [&_h6]:!font-semibold [&_h6]:!mt-2 [&_h6]:!mb-1',
  // Rules
  '[&_hr]:!my-3 [&_hr]:!border-ods-border [&_hr]:!opacity-40',
  // Inline code — Cursor-style chip: no border, background a notch
  // LIGHTER than the surrounding thought card (`bg-ods-border` is the
  // brightest neutral grey in the palette and sits above `bg-ods-card`),
  // small rounded corners, tight padding. Reads as a clearly raised token
  // without the loud bordered chip of the default renderer.
  '[&_code]:!text-[12px] [&_code]:!text-ods-text-secondary',
  '[&_code]:!border-0 [&_code]:!bg-ods-border [&_code]:!rounded',
  '[&_code]:!px-1.5 [&_code]:!py-0.5',
  '[&_.code-block-container]:!my-2',
  '[&_.code-block-container_.code-header]:!py-1 [&_.code-block-container_.code-header]:!px-3',
  '[&_.code-block-container_>div:last-child]:!p-3',
].join(' ');

const ThinkingDisplay = forwardRef<HTMLDivElement, ThinkingDisplayProps>(
  ({ className, text, isStreaming = false, ...props }, ref) => (
    <div ref={ref} className={className} {...props}>
      <ActivityRow state={isStreaming ? 'running' : 'done'} label={isStreaming ? 'Thinking' : 'Thought'}>
        {text.trim() !== '' && (
          <div className={cn('min-w-0 text-sm leading-snug text-ods-text-secondary', thoughtMdClasses)}>
            <SimpleMarkdownRenderer content={escapeThinkingTags(text)} textSize="compact" />
          </div>
        )}
      </ActivityRow>
    </div>
  ),
);

ThinkingDisplay.displayName = 'ThinkingDisplay';

export { ThinkingDisplay };
