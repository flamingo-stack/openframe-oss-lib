'use client';

import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SECURITY_STORY_BODY_CLASS } from './security-story-figures';

/** A paragraph of read text: its own bars while the story is read. */
export function StoryParagraph({ text, lines = 3 }: { text: string | null; lines?: number }) {
  if (useLoadingScope()) return <TextLineSkeleton type="h4" lines={lines} className="w-full" />;
  if (!text) return null;
  return <p className={SECURITY_STORY_BODY_CLASS}>{text}</p>;
}
