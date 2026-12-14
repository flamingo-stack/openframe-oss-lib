'use client';

import type { SecurityStorySummary } from '../../../types/security-story';
import { SECURITY_STORY_FIX_LABEL } from '../../../utils/security-story-copy';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { Span } from '../../ui/typography';

/** Each line: two lines on a phone and one from the content's md step, the whole text in its tooltip. */
/** The row's two lines (what it means, the fix), always drawn: the loading form draws as many. */
const DIGEST_SKELETON_LINES = 2;
const DIGEST_LINE_CLASS =
  'line-clamp-2 min-h-[2lh] content-md:line-clamp-1 content-md:min-h-[1lh] text-ods-text-secondary text-h4';

/**
 * A digest row's two lines (the recap), each always drawn (empty when the story has no such line) so every row is one
 * height: what it means (the story's own line, else its fix), then the fix, labelled. While loading, the same counts per
 * step.
 */
export function SecurityStoryDigestLines({
  story,
  loading: loadingProp,
}: {
  story?: Pick<SecurityStorySummary, 'subtitle' | 'fixLine'>;
  loading?: boolean;
}) {
  const loading = useLoadingScope() || !!loadingProp || !story;
  if (loading) {
    return (
      <>
        {Array.from({ length: DIGEST_SKELETON_LINES }, (_, i) => (
          <div key={i} data-loading-item>
            <TextLineSkeleton type="h4" lines={2} className="w-full content-md:hidden" />
            <TextLineSkeleton type="h4" className="hidden w-full content-md:block" />
          </div>
        ))}
      </>
    );
  }
  const line = story.subtitle ?? story.fixLine;
  const fix = story.subtitle ? story.fixLine : null;
  return (
    <>
      <p className={DIGEST_LINE_CLASS} title={line ?? undefined}>
        {line}
      </p>
      <p className={DIGEST_LINE_CLASS} title={fix ?? undefined}>
        {fix && (
          <>
            <Span size="inherit">{SECURITY_STORY_FIX_LABEL}: </Span>
            {fix}
          </>
        )}
      </p>
    </>
  );
}
