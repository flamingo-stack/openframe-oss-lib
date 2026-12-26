'use client';

import type { RefObject } from 'react';

import type { SecurityStory } from '../../../types/security-story';
import { EntityTagBadges } from '../../features/entity-tag-badges';
import { BackButton } from '../../layout/back-button';
import { TextLinesByBreakpointSkeleton } from '../../loading/unified-skeleton';
import { Alert, AlertDescription, AlertTitle } from '../../ui/alert';
import { DownloadButton } from '../../ui/download-button';
import { useLoadingScope } from '../../ui/loading-scope';
import { P } from '../../ui/typography';
import { SecurityStoryByline } from './security-story-checkers';
import { SecurityStoryCover } from './security-story-cover';
import { storyDate } from './security-story-figures';
import {
  securityStoryBackHref,
  securityStoryBackLabel,
  type SecurityStoryBackButton,
} from './security-story-host-facts';
import { SecurityStoryMetaRow } from './security-story-meta-row';

/**
 * A story title's and lead's typical lines, measured over every published story (2026-12-21: the title takes 5 lines on
 * a phone in 18 of 35, 3 at `content-md` in 27, 2 at `content-lg` in 26; the lead 3, 2 and at most 2). The loaded text
 * keeps at least this room (`*_MIN_HEIGHT`), so the byline and the cover land at the same height on every story and
 * where the loading form put them; a longer title or lead still shows whole and only pushes them down.
 *
 * A narrow column in a wide window (the page beside OpenFrame's chat, about 450px) is wider than a phone: the title takes
 * 4 lines there in 25 of 40 stories and 5 or more in 6 (2026-12-23), so a phone's room would leave an empty line.
 */
const TITLE_LINES = { phoneWindow: 5, phone: 4, md: 3, lg: 2 } as const;
const TITLE_MIN_HEIGHT = 'min-h-[5lh] md:content-max-md:min-h-[4lh] content-md:min-h-[3lh] content-lg:min-h-[2lh]';
const LEAD_LINES = { phone: 3, md: 2, lg: 2 } as const;
const LEAD_MIN_HEIGHT = 'min-h-[3lh] content-md:min-h-[2lh]';
/** The tags a story usually has: 114 over 57 published stories (2026-12-25). */
const STORY_TAGS_SKELETON_COUNT = 2;

/**
 * The top of a story page: the common back control (to the list the visitor came from), a withdrawn or archived
 * story's notice (the lib's `Alert`), the meta row every card leads with (`metaRef`: where the phone's bottom bar
 * starts) beside the quiet PDF download, the title, its lead, its
 * tags, the byline and the cover.
 */
export function SecurityStoryHeader({
  story,
  backButton,
  pdfUrl,
  factCheckPolicyHref,
  metaRef,
}: {
  story: SecurityStory;
  backButton?: SecurityStoryBackButton;
  pdfUrl?: string;
  /** The host's page on how stories are fact checked, linked from the byline. */
  factCheckPolicyHref?: string;
  metaRef: RefObject<HTMLDivElement | null>;
}) {
  const loading = useLoadingScope();
  const checked = storyDate(story.checkedAt);
  return (
    <>
      {backButton !== false && (
        <BackButton label={securityStoryBackLabel(backButton)} href={securityStoryBackHref(backButton)} historyBack />
      )}

      <header className="flex min-w-0 flex-col gap-[var(--spacing-system-mf)]">
        {story.withdrawn && (
          <Alert variant="error" role="note" data-loading-optional>
            <AlertTitle className="text-h4">Withdrawn.</AlertTitle>
            <AlertDescription className="text-h4">
              This story was wrong and has been withdrawn.{story.correctionNote ? ` ${story.correctionNote}` : ''}
            </AlertDescription>
          </Alert>
        )}
        {story.noLongerUpdated && !story.withdrawn && (
          <Alert variant="warning" role="note" data-loading-optional>
            <AlertTitle className="text-h4">No longer updated.</AlertTitle>
            <AlertDescription className="text-h4">
              What it says was right when it was last checked{checked ? ` on ${checked}` : ''}.
            </AlertDescription>
          </Alert>
        )}
        {/* The urgency, the dates and the sources lead, as on every card: the most decision-relevant fact first. */}
        <div ref={metaRef} className="flex flex-wrap items-center justify-between gap-[var(--spacing-system-sf)]">
          <SecurityStoryMetaRow story={story} loading={loading} />
          {/* A utility, so a quiet link in the story's own first line (the hub's PDF rule), never a header action. */}
          {pdfUrl && !loading && <DownloadButton data-loading-optional href={pdfUrl} label="Download PDF" />}
        </div>
        {/* The title and the lead share one measure: the article's column. */}
        {loading ? (
          <TextLinesByBreakpointSkeleton type="h1" lines={TITLE_LINES} />
        ) : (
          <h1 className={`${TITLE_MIN_HEIGHT} text-ods-text-primary text-h1`}>{story.title}</h1>
        )}
        {loading ? (
          <TextLinesByBreakpointSkeleton type="h4" lines={LEAD_LINES} />
        ) : (
          story.subtitle && (
            <P size="h4" tone="secondary" className={LEAD_MIN_HEIGHT}>
              {story.subtitle}
            </P>
          )
        )}
        {/* What it is about, where every tagged page has it: under the title, above who wrote it. Each tag leads to the
            list of its stories. */}
        {(loading || !!story.tags?.length) && (
          <nav aria-label="Tags">
            <EntityTagBadges
              tags={story.tags}
              basePath={securityStoryBackHref(backButton)}
              skeletonCount={STORY_TAGS_SKELETON_COUNT}
            />
          </nav>
        )}
        {/* The byline under the title and its lead, as a publisher states who edited and reviewed a piece. */}
        <SecurityStoryByline story={loading ? undefined : story} policyHref={factCheckPolicyHref} />
        <SecurityStoryCover story={loading ? null : story} loading={loading} />
      </header>
    </>
  );
}
