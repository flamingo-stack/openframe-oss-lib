'use client';

import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { P } from '../../ui/typography';

/** A paragraph of read text: its own bars while the story is read. */
export function StoryParagraph({ text, lines = 3 }: { text: string | null; lines?: number }) {
  if (useLoadingScope()) return <TextLineSkeleton type="h4" lines={lines} className="w-full" />;
  if (!text) return null;
  return <P size="h4">{text}</P>;
}
