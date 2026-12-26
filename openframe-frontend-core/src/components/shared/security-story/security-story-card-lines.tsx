'use client';

import type { ReactNode } from 'react';
import { cn } from '../../../utils/cn';
import { SECURITY_STORY_FIX_LABEL } from '../../../utils/security-story-copy';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { Span, typographyClass } from '../../ui/typography';

/**
 * A run of a story card's text in a FIXED number of lines, so a card is one height whatever its story says: the class
 * clamps the text and keeps the room, and the loading form draws the same count. Written out, because a class built at
 * runtime emits no CSS.
 */
const LINES_CLASS = {
  1: 'line-clamp-1 min-h-[1lh]',
  2: 'line-clamp-2 min-h-[2lh]',
  3: 'line-clamp-3 min-h-[3lh]',
  4: 'line-clamp-4 min-h-[4lh]',
} as const;
/** The same from the step where a card's inside is 720px wide (a story alone on a CVE's page), where text runs longer. */
const WIDE_LINES_CLASS = {
  1: '@[720px]:line-clamp-1 @[720px]:min-h-[1lh]',
  2: '@[720px]:line-clamp-2 @[720px]:min-h-[2lh]',
  3: '@[720px]:line-clamp-3 @[720px]:min-h-[3lh]',
} as const;

/** How many lines a run takes, and how many where the card is wide (`wide`; the same when left out). */
export interface StoryLines {
  lines: keyof typeof LINES_CLASS;
  wide?: keyof typeof WIDE_LINES_CLASS;
}

export const storyLinesClass = ({ lines, wide }: StoryLines) => cn(LINES_CLASS[lines], wide && WIDE_LINES_CLASS[wide]);

/** The loading form of a run of {@link StoryLines}: the same lines at the same widths. */
export function StoryLinesSkeleton({ type, lines, wide }: StoryLines & { type: 'h2' | 'h3' | 'h4' | 'h6' }) {
  if (!wide) return <TextLineSkeleton type={type} lines={lines} className="w-full" />;
  return (
    <>
      <TextLineSkeleton type={type} lines={lines} className="w-full @[720px]:hidden" />
      <TextLineSkeleton type={type} lines={wide} className="hidden w-full @[720px]:flex" />
    </>
  );
}

/** The three runs under a story's title, each in its own number of lines. */
export interface StoryTextLines {
  meaning: StoryLines;
  forYou: StoryLines;
  fix: StoryLines;
}

const RUNS = ['meaning', 'forYou', 'fix'] as const;

/** One run: cut at its lines, whole in its tooltip. Always drawn, so a story without it keeps the card's height. */
function StoryLine({
  label,
  text,
  size,
  tone,
  lines,
}: {
  label?: string;
  text: string | null;
  size: 'h4' | 'h6';
  tone: 'primary' | 'secondary';
  lines: StoryLines;
}): ReactNode {
  return (
    <p className={cn(storyLinesClass(lines), typographyClass(size, tone))} title={text ?? undefined}>
      {text && label && (
        <Span size="inherit" tone="accent" className="font-bold">
          {label}{' '}
        </Span>
      )}
      {text}
    </p>
  );
}

/**
 * What a story card says under its title, on a list's card and on the home stage's: what it means, "For you if:" and
 * "The fix:", every run always drawn.
 */
export function SecurityStoryCardLines({
  story,
  size,
  lines,
  forYouLabel,
  loading = false,
}: {
  story?: { subtitle: string | null; forYou: string | null; fixLine: string | null } | null;
  size: 'h4' | 'h6';
  lines: StoryTextLines;
  /** The words before who it is for: "For you if:" on a list's card, "For you if" on the stage's. */
  forYouLabel: string;
  loading?: boolean;
}) {
  if (loading || !story)
    return (
      <>
        {RUNS.map(run => (
          <StoryLinesSkeleton key={run} type={size} {...lines[run]} />
        ))}
      </>
    );
  return (
    <>
      <StoryLine text={story.subtitle} size={size} tone="secondary" lines={lines.meaning} />
      <StoryLine label={forYouLabel} text={story.forYou} size={size} tone="primary" lines={lines.forYou} />
      <StoryLine
        label={`${SECURITY_STORY_FIX_LABEL}:`}
        text={story.fixLine}
        size={size}
        tone="primary"
        lines={lines.fix}
      />
    </>
  );
}
