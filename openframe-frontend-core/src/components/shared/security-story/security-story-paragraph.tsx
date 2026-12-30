'use client';

import type { ReactNode } from 'react';

import { useLoadingScope } from '../../ui/loading-scope';
import { P, type ParagraphProps } from '../../ui/typography';

/**
 * A run of a story's own words (its title, its lead, its fix, a paragraph): its own bars while the story is read, and
 * nothing when the story has none.
 */
export function StoryParagraph({
  text,
  before,
  size = 'h4',
  lines = 3,
  ...rest
}: {
  text: string | null;
  /** Words of ours in front of it ("For you:"). */
  before?: ReactNode;
} & Omit<ParagraphProps, 'children' | 'loading'>) {
  const loading = useLoadingScope();
  if (!loading && !text) return null;
  return (
    <P size={size} loading={loading} lines={lines} {...rest}>
      {before}
      {text}
    </P>
  );
}
