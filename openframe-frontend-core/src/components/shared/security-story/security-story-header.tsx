'use client';

import type { RefObject } from 'react';

import type { SecurityStory } from '../../../types/security-story';
import { BackButton } from '../../layout/back-button';
import { TextLineSkeleton, TextLinesByBreakpointSkeleton } from '../../loading/unified-skeleton';
import { Alert, AlertDescription, AlertTitle } from '../../ui/alert';
import { DownloadButton } from '../../ui/download-button';
import { useLoadingScope } from '../../ui/loading-scope';
import { P } from '../../ui/typography';
import { SecurityStoryFactCheckByline } from './security-story-checkers';
import { SecurityStoryCover } from './security-story-cover';
import { storyDate } from './security-story-figures';
import {
  securityStoryBackHref,
  securityStoryBackLabel,
  type SecurityStoryBackButton,
} from './security-story-host-facts';
import { SecurityStoryMetaRow } from './security-story-meta-row';

/** A story title's typical lines at `text-h1`. */
const TITLE_LINES = { phone: 4, md: 3, lg: 2 } as const;

/**
 * The top of a story page: the common back control (to the list the visitor came from), a withdrawn or archived
 * story's notice (the lib's `Alert`), the meta row every card leads with (`metaRef`: where the phone's bottom bar
 * starts) beside the quiet PDF download, the title, its lead, the fact check byline and the cover.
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
          <h1 className="text-ods-text-primary text-h1">{story.title}</h1>
        )}
        {loading ? (
          <TextLineSkeleton type="h4" lines={2} className="w-full" />
        ) : (
          story.subtitle && (
            <P size="h4" tone="secondary">
              {story.subtitle}
            </P>
          )
        )}
        {/* The byline under the title and its lead, as a publisher states who reviewed a piece. */}
        <SecurityStoryFactCheckByline story={loading ? undefined : story} policyHref={factCheckPolicyHref} />
        <SecurityStoryCover story={loading ? null : story} loading={loading} />
      </header>
    </>
  );
}
