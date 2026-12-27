'use client';

import type { RefObject } from 'react';

import type { SecurityStory } from '../../../types/security-story';
import { SECURITY_STORY_FOR_YOU_LABEL, securityStoryCrumb } from '../../../utils/security-story-copy';
import { EntityTagBadges } from '../../features/entity-tag-badges';
import { BackButton } from '../../layout/back-button';
import { TextLinesByBreakpointSkeleton, TextLineSkeleton } from '../../loading/unified-skeleton';
import { PageBreadcrumbs } from '../../navigation/page-breadcrumbs';
import { Alert, AlertDescription, AlertTitle } from '../../ui/alert';
import { DownloadButton } from '../../ui/download-button';
import { useLoadingScope } from '../../ui/loading-scope';
import { P, Span } from '../../ui/typography';
import { UrgencyBadge } from '../urgency/urgency-badge';
import { SecurityStoryByline } from './security-story-checkers';
import { SecurityStoryCover } from './security-story-cover';
import { securityStoryFacts, storyDate } from './security-story-figures';
import {
  securityStoryBackHref,
  securityStoryBackLabel,
  type SecurityStoryBackButton,
} from './security-story-host-facts';
import { SecurityStoryKindTile } from './security-story-kind-tile';
import { META_ROW_CLASS } from './security-story-meta-row';
import { storyParents } from './security-story-page-frame';

/**
 * A story title's and lead's typical lines, measured over every published story. The loaded text keeps at least this
 * room (`*_MIN_HEIGHT`), so what follows lands at the same height on every story and where the loading form put it; a
 * longer title or lead still shows whole and only pushes it down.
 *
 * A narrow column in a wide window (the page beside OpenFrame's chat, about 450px) is wider than a phone: the title takes
 * 4 lines there in most stories, so a phone's room would leave an empty line. From `content-lg` the picture stands beside
 * the text, which leaves it 840px.
 */
const TITLE_LINES = { phoneWindow: 5, phone: 4, md: 3, lg: 3 } as const;
const TITLE_MIN_HEIGHT = 'min-h-[5lh] md:content-max-md:min-h-[4lh] content-md:min-h-[3lh]';
const LEAD_LINES = { phone: 3, md: 2, lg: 2 } as const;
const LEAD_MIN_HEIGHT = 'min-h-[3lh] content-md:min-h-[2lh]';
const FOR_YOU_LINES = { phone: 3, md: 1, lg: 2 } as const;
/** The tags a story usually has: 114 over 57 published stories (2026-12-25). */
const STORY_TAGS_SKELETON_COUNT = 2;

/** The dates and the sources as sentences: "Reported Nov 27, 2026. Published Dec 10, 2026. 4 sources". */
function StoryFacts({ story }: { story: SecurityStory }) {
  const facts = securityStoryFacts(story);
  return (
    // Each fact keeps its words together, so a wrap never leaves "sources" alone on a line.
    <Span tone="secondary" className="flex flex-wrap gap-x-[var(--spacing-system-xxs)]">
      {facts.map((fact, i) => (
        <span key={fact} className="whitespace-nowrap">
          {fact.charAt(0).toUpperCase() + fact.slice(1)}
          {i < facts.length - 1 && '.'}
        </span>
      ))}
    </Span>
  );
}

/** A withdrawn or archived story says so before anything else. */
function StoryNotice({ story }: { story: SecurityStory }) {
  const checked = storyDate(story.checkedAt);
  if (story.withdrawn)
    return (
      <Alert variant="error" role="note" data-loading-optional>
        <AlertTitle className="text-h4">Withdrawn.</AlertTitle>
        <AlertDescription className="text-h4">
          This story was wrong and has been withdrawn.{story.correctionNote ? ` ${story.correctionNote}` : ''}
        </AlertDescription>
      </Alert>
    );
  if (!story.noLongerUpdated) return null;
  return (
    <Alert variant="warning" role="note" data-loading-optional>
      <AlertTitle className="text-h4">No longer updated.</AlertTitle>
      <AlertDescription className="text-h4">
        What it says was right when it was last checked{checked ? ` on ${checked}` : ''}.
      </AlertDescription>
    </Alert>
  );
}

/**
 * The top of a story page: where it stands on its site (a trail of links; in a host with a frame of its own, OpenFrame,
 * the way back to its list), a withdrawn or archived story's notice, one row of facts (its kind, the urgency, the dates
 * and the sources, the quiet PDF download; `metaRef`: where the phone's bottom bar starts), then the title, its lead, who
 * it is for, the byline and the tags beside the story's picture.
 */
export function SecurityStoryHeader({
  story,
  backButton,
  breadcrumbs,
  pdfUrl,
  factCheckPolicyHref,
  metaRef,
}: {
  story: SecurityStory;
  backButton?: SecurityStoryBackButton;
  /** The page is a site's own: it says where it stands with a trail, not a back control. */
  breadcrumbs: boolean;
  pdfUrl?: string;
  /** The host's page on how stories are fact checked, linked from the byline. */
  factCheckPolicyHref?: string;
  metaRef: RefObject<HTMLDivElement | null>;
}) {
  const loading = useLoadingScope();
  const listHref = securityStoryBackHref(backButton);
  return (
    <header className="flex min-w-0 flex-col gap-[var(--spacing-system-mf)]">
      {backButton !== false &&
        (breadcrumbs ? (
          <PageBreadcrumbs size="page" parents={storyParents(listHref)} current={securityStoryCrumb(story)} />
        ) : (
          <BackButton label={securityStoryBackLabel(backButton)} href={listHref} historyBack />
        ))}
      <StoryNotice story={story} />
      {/* The urgency, the dates and the sources lead, as on every card: the most decision-relevant fact first. */}
      <div ref={metaRef} className="flex flex-wrap items-center justify-between gap-[var(--spacing-system-sf)]">
        <div className={META_ROW_CLASS}>
          <SecurityStoryKindTile kind={story.kind} loading={loading} />
          <UrgencyBadge urgency={story.urgency} loading={loading} />
          {loading ? <TextLineSkeleton type="h6" as="span" className="w-56" /> : <StoryFacts story={story} />}
        </div>
        {/* A utility, so a quiet link in the story's own first line (the hub's PDF rule), never a header action. */}
        {pdfUrl && !loading && <DownloadButton data-loading-optional href={pdfUrl} label="Download PDF" />}
      </div>
      <div className="flex min-w-0 flex-col gap-[var(--spacing-system-xlf)] content-lg:flex-row content-lg:items-center">
        <div className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-mf)]">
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
          {loading ? (
            <TextLinesByBreakpointSkeleton type="h4" lines={FOR_YOU_LINES} />
          ) : (
            story.forYou && (
              <P size="h4">
                <Span size="h3" tone="accent">
                  {SECURITY_STORY_FOR_YOU_LABEL}
                </Span>{' '}
                {story.forYou}
              </P>
            )
          )}
          {/* Who edited and who checked it, as a publisher states it. */}
          <SecurityStoryByline story={loading ? undefined : story} policyHref={factCheckPolicyHref} />
          {/* What it is about. Each tag leads to the list of its stories. */}
          {(loading || !!story.tags?.length) && (
            <nav aria-label="Tags">
              <EntityTagBadges tags={story.tags} basePath={listHref} skeletonCount={STORY_TAGS_SKELETON_COUNT} />
            </nav>
          )}
        </div>
        <SecurityStoryCover
          variant="story"
          story={loading ? null : story}
          loading={loading}
          className="content-lg:shrink-0"
        />
      </div>
    </header>
  );
}
