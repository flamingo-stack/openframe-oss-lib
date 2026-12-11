'use client';

import type { RefObject } from 'react';

import Link from '../../../embed-shims/next-link';
import type { SecurityStory } from '../../../types/security-story';
import { SECURITY_STORY_KIND_LABELS } from '../../../utils/security-story-copy';
import { TextLineSkeleton, TextLinesByBreakpointSkeleton, UnifiedSkeleton } from '../../loading/unified-skeleton';
import { Alert, AlertDescription, AlertTitle } from '../../ui/alert';
import { Breadcrumb, BreadcrumbItem, BreadcrumbLink, BreadcrumbList, BreadcrumbSeparator } from '../../ui/breadcrumb';
import { DownloadButton } from '../../ui/download-button';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryCover } from './security-story-cover';
import { storyDate } from './security-story-figures';
import { securityStoryBackHref, type SecurityStoryBackButton } from './security-story-host-facts';
import { SecurityStoryMetaRow } from './security-story-meta-row';

/** A story title's typical lines at `text-h1`. */
const TITLE_LINES = { phone: 4, md: 3, lg: 2 } as const;

/**
 * What the story is about, as the breadcrumb names it: the software it is about (linked to its directory page when the
 * directory has one), else the kind of story.
 */
function StorySubject({ story }: { story: Pick<SecurityStory, 'software' | 'softwareNames' | 'kind'> }) {
  const software = story.software[0];
  if (software?.url) {
    return (
      <BreadcrumbLink asChild>
        <Link href={software.url}>{software.name}</Link>
      </BreadcrumbLink>
    );
  }
  return <>{software?.name ?? story.softwareNames[0] ?? SECURITY_STORY_KIND_LABELS[story.kind]}</>;
}

/**
 * The top of a story page: the breadcrumb (the list, then the software the story is about), a withdrawn or archived
 * story's notice (the lib's `Alert`), the meta row every card leads with (`metaRef`: where the phone's bottom bar
 * starts) beside the quiet PDF download, the title, its lead and the cover.
 */
export function SecurityStoryHeader({
  story,
  backButton,
  pdfUrl,
  metaRef,
}: {
  story: SecurityStory;
  backButton?: SecurityStoryBackButton;
  pdfUrl?: string;
  metaRef: RefObject<HTMLDivElement | null>;
}) {
  const loading = useLoadingScope();
  const checked = storyDate(story.checkedAt);
  const backLabel = (backButton ? backButton.label : undefined) ?? 'Latest';
  return (
    <>
      <Breadcrumb>
        <BreadcrumbList>
          {backButton !== false && (
            <>
              <BreadcrumbItem>
                <BreadcrumbLink asChild>
                  <Link href={securityStoryBackHref(backButton)}>{backLabel}</Link>
                </BreadcrumbLink>
              </BreadcrumbItem>
              <BreadcrumbSeparator />
            </>
          )}
          <BreadcrumbItem>
            {loading ? <UnifiedSkeleton as="span" className="inline-block h-5 w-32" /> : <StorySubject story={story} />}
          </BreadcrumbItem>
        </BreadcrumbList>
      </Breadcrumb>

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
          story.subtitle && <p className="text-ods-text-secondary text-h4">{story.subtitle}</p>
        )}
        <SecurityStoryCover story={loading ? null : story} loading={loading} />
      </header>
    </>
  );
}
