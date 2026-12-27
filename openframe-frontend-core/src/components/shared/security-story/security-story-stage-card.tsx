'use client';

import { SECURITY_STORY_DOCUMENT_TYPE, type SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { SECURITY_STORY_FOR_YOU_LABEL, seeHowAgentFixesLabel } from '../../../utils/security-story-copy';
import { SECURITY_STORY_BASE_PATH, securityStoryAgentFixHref } from '../../../utils/security-story-url';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';
import { InteractiveSkeleton, TextLineSkeleton } from '../../loading/unified-skeleton';
import { MingoLink } from '../../mingo-link';
import { Button } from '../../ui/button/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { Span } from '../../ui/typography';
import { SecurityStoryCardLines, storyLinesClass } from './security-story-card-lines';
import { SecurityStoryCardMeta } from './security-story-card-meta';
import { SecurityStoryCheckers } from './security-story-checkers';
import { SecurityStoryCover } from './security-story-cover';
import { SecurityStorySourcesRow } from './security-story-sources-row';

/** Everything a card holds, in its own column; its width decides its form (a phone's card is the narrow one). */
const CARD_CLASS =
  '@container flex h-full min-w-0 flex-col gap-[var(--spacing-system-mf)] p-[var(--spacing-system-lf)]';
/** The headline beside the cover: a list card's where the card is narrow, the page's section size from 720px. */
const TITLE_CLASS = cn(
  storyLinesClass({ lines: 4, wide: 3 }),
  'text-pretty text-ods-text-primary text-h3 @[720px]:text-h2',
);
const TEXT_LINES = {
  meaning: { lines: 4, wide: 3 },
  forYou: { lines: 2, wide: 2 },
  fix: { lines: 4, wide: 3 },
} as const;

/** The key points shown (every story carries three), two lines at most each. */
const STAGE_POINTS_LIMIT = 3;
const POINT_LINES = 2;
/** Only on a wide card: on a phone the meaning and the fix already fill the screen. */
const POINTS_FRAME_CLASS = 'hidden @[720px]:block border-t border-ods-border pt-[var(--spacing-system-sf)]';
/**
 * The list keeps the room of three points of two lines (6 lines and 2 gaps), so the card is one height whatever its
 * points say, while each point takes only its own lines and the gaps between them are even.
 */
const POINTS_CLASS =
  'min-h-[calc(6lh_+_2_*_var(--spacing-system-xsf))] space-y-[var(--spacing-system-xsf)] text-ods-text-secondary text-h6';
/**
 * A point draws its own bullet, one line tall, beside its text: Safari draws no list marker for an item whose first
 * child is a clamped box, so a `list-disc` list showed none on any iPhone.
 */
const POINT_CLASS = 'flex gap-[var(--spacing-system-xsf)]';

/** Its foot: who reported and checked it, then the two actions, on one line where the card is wide. */
const FOOT_CLASS =
  'mt-auto flex flex-col gap-[var(--spacing-system-mf)] @[720px]:flex-row @[720px]:items-center @[720px]:justify-between';
const ACTIONS_CLASS =
  'flex shrink-0 flex-col items-center gap-[var(--spacing-system-sf)] @[720px]:flex-row @[720px]:gap-[var(--spacing-system-mf)]';

/**
 * One card of the stories' deck (`SecurityStoryDeck`), without its frame: the story card at its largest. It offers two
 * actions, how the assistant fixes the problem and the story itself, so unlike a list's card it is not one link. Every
 * run of text holds a fixed number of lines, whole in its tooltip: the card is one height for every story, loading or
 * loaded.
 */
export function SecurityStoryStageCard({
  story,
  loading: loadingProp,
  basePath = SECURITY_STORY_BASE_PATH,
  fixPage,
}: {
  /** The story, in full (its fix decides where "See how Mingo fixes it" leads). Not needed while `loading`. */
  story?: SecurityStory;
  loading?: boolean;
  basePath?: string;
  /** The host serves a "How Mingo fixes it" page under each story, which the link then opens. */
  fixPage?: boolean;
}) {
  const loading = useLoadingScope() || !!loadingProp || !story;
  return (
    <article className={CARD_CLASS}>
      <div className="flex items-start gap-[var(--spacing-system-sf)] @[720px]:gap-[var(--spacing-system-xlf)]">
        <div className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-sf)]">
          <SecurityStoryCardMeta story={story} loading={loading} />
          {loading ? (
            <>
              <TextLineSkeleton type="h3" lines={4} className="w-full @[720px]:hidden" />
              <TextLineSkeleton type="h2" lines={3} className="hidden w-full @[720px]:flex" />
            </>
          ) : (
            <h3 className={TITLE_CLASS} title={story.title}>
              {story.title}
            </h3>
          )}
        </div>
        <SecurityStoryCover variant="stage" story={story} loading={loading} />
      </div>
      <SecurityStoryCardLines
        story={story}
        loading={loading}
        size="h4"
        lines={TEXT_LINES}
        forYouLabel={SECURITY_STORY_FOR_YOU_LABEL}
      />
      <div className={POINTS_FRAME_CLASS}>
        <ul className={POINTS_CLASS}>
          {loading
            ? Array.from({ length: STAGE_POINTS_LIMIT }, (_, i) => (
                <li key={i} data-loading-item>
                  <TextLineSkeleton type="h6" lines={POINT_LINES} className="w-full" />
                </li>
              ))
            : story.highlights.slice(0, STAGE_POINTS_LIMIT).map((point, i) => (
                <li key={i} data-loading-item className={POINT_CLASS}>
                  <Span size="inherit" tone="accent" aria-hidden="true" className="shrink-0">
                    •
                  </Span>
                  <Span size="inherit" tone="inherit" className="line-clamp-2 min-w-0" title={point.text}>
                    {point.text}
                  </Span>
                </li>
              ))}
        </ul>
      </div>
      <div className={FOOT_CLASS}>
        <div className="flex min-w-0 items-center gap-[var(--spacing-system-mf)]">
          <SecurityStorySourcesRow story={story} loading={loading} />
          <SecurityStoryCheckers
            checkers={story?.checkers}
            loading={loading}
            className="ml-auto shrink-0 @[720px]:ml-0"
          />
        </div>
        <div className={ACTIONS_CLASS}>
          {loading ? (
            <>
              <MingoLink loading href="">
                {seeHowAgentFixesLabel}
              </MingoLink>
              <InteractiveSkeleton.Button className="w-full @[720px]:w-36" />
            </>
          ) : (
            <StageActions story={story} basePath={basePath} fixPage={fixPage} />
          )}
        </div>
      </div>
    </article>
  );
}

/** The two actions. A story with nothing to fix offers only itself. */
function StageActions({ story, basePath, fixPage }: { story: SecurityStory; basePath: string; fixPage?: boolean }) {
  const link = useContentCardLink({ type: SECURITY_STORY_DOCUMENT_TYPE, slug: story.slug, basePath, url: story.url });
  const fixHref = securityStoryAgentFixHref(story, link.href, { fixPage });
  return (
    <>
      {fixHref && (
        <MingoLink href={fixHref} className="whitespace-nowrap">
          {seeHowAgentFixesLabel}
        </MingoLink>
      )}
      <Button variant="accent" linkProps={link} className="w-full @[720px]:w-auto">
        Read the story
      </Button>
    </>
  );
}
