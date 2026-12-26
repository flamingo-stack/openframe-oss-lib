'use client';

import { SECURITY_STORY_DOCUMENT_TYPE, type SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { SECURITY_STORY_FOR_YOU_LABEL, seeHowAgentFixesLabel } from '../../../utils/security-story-copy';
import { SECURITY_STORY_BASE_PATH, securityStoryAgentFixHref } from '../../../utils/security-story-url';
import { CONTENT_CARD_SKELETON_FRAME_CLASS } from '../../chat/entity-cards/content-card-frame';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';
import { InteractiveSkeleton, TextLineSkeleton } from '../../loading/unified-skeleton';
import { MingoLink } from '../../mingo-link';
import { Button } from '../../ui/button/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryCardLines, storyLinesClass, StoryLinesSkeleton } from './security-story-card-lines';
import { SecurityStoryCardMeta } from './security-story-card-meta';
import { SecurityStoryCheckers } from './security-story-checkers';
import { SecurityStoryCover } from './security-story-cover';
import { SecurityStorySourcesRow } from './security-story-sources-row';

/** The cards behind the front one: how far each stands in from its sides and from the top, the farthest first. */
const BEHIND = ['inset-x-12 top-0 bg-ods-menu', 'inset-x-6 top-7 bg-ods-menu-hover'] as const;
/** The room above the front card for the two edges behind it, kept whatever stands there. */
const DECK_CLASS = 'relative flex min-w-0 flex-col pt-14';
const FRONT_CLASS = cn(
  CONTENT_CARD_SKELETON_FRAME_CLASS,
  'relative flex flex-1 flex-col gap-[var(--spacing-system-mf)] bg-ods-card p-[var(--spacing-system-lf)]',
);

const TITLE_LINES = { lines: 3 } as const;
const TITLE_CLASS = cn(storyLinesClass(TITLE_LINES), 'text-pretty text-ods-text-primary text-h2');
const TEXT_LINES = { meaning: { lines: 3 }, forYou: { lines: 2 }, fix: { lines: 3 } } as const;

/** The key points shown (every story carries three), two lines at most each. */
const STAGE_POINTS_LIMIT = 3;
const POINT_LINES = 2;
const POINTS_FRAME_CLASS = 'border-t border-ods-border pt-[var(--spacing-system-sf)]';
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

export interface SecurityStoryStageCardProps {
  /** The open story, in full (its fix decides where "See how Mingo fixes it" leads). Not needed while `loading`. */
  story?: SecurityStory;
  /** The short titles of the stories that come after it, the next one first: at most two stand behind the card. */
  next?: readonly string[];
  loading?: boolean;
  /** Fallback detail-href prefix when the host wires no `composeContentUrl`. Default `/stories`. */
  basePath?: string;
  className?: string;
}

/**
 * The open story of a stage (a home page's hottest stories): the story card at its largest, with the next stories'
 * cards standing behind it. It offers two actions, how the assistant fixes the problem and the story itself, so unlike a
 * list's card it is not one link. Every run of text holds a fixed number of lines, whole in its tooltip: the card is one
 * height for every story, loading or loaded.
 */
export function SecurityStoryStageCard({
  story,
  next = [],
  loading: loadingProp,
  basePath = SECURITY_STORY_BASE_PATH,
  className,
}: SecurityStoryStageCardProps) {
  const loading = useLoadingScope() || !!loadingProp || !story;
  const [first, second] = next;
  return (
    <div className={cn(DECK_CLASS, className)} aria-hidden={loading || undefined}>
      {/* Decoration: the tabs beside the card name these stories and open them. */}
      {[second, first].map((title, i) => (
        <div
          key={BEHIND[i]}
          aria-hidden="true"
          className={cn(
            'absolute bottom-6 rounded-2xl border border-ods-border px-[var(--spacing-system-mf)] py-[var(--spacing-system-xxs)]',
            BEHIND[i],
            !loading && !title && 'invisible',
          )}
        >
          <p className="truncate text-ods-text-secondary text-h6">{!loading && title}</p>
        </div>
      ))}
      <article className={FRONT_CLASS}>
        <div className="flex items-start gap-[var(--spacing-system-xlf)]">
          <div className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-sf)]">
            <SecurityStoryCardMeta story={story} loading={loading} />
            {loading ? (
              <StoryLinesSkeleton type="h2" {...TITLE_LINES} />
            ) : (
              <h3 className={TITLE_CLASS} title={story.title}>
                {story.title}
              </h3>
            )}
            <SecurityStoryCardLines
              story={story}
              loading={loading}
              size="h4"
              lines={TEXT_LINES}
              forYouLabel={SECURITY_STORY_FOR_YOU_LABEL}
            />
          </div>
          <SecurityStoryCover variant="stage" story={story} loading={loading} />
        </div>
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
                    <span aria-hidden="true" className="shrink-0 text-ods-accent">
                      •
                    </span>
                    <span className="line-clamp-2 min-w-0" title={point.text}>
                      {point.text}
                    </span>
                  </li>
                ))}
          </ul>
        </div>
        <div className="mt-auto flex items-center gap-[var(--spacing-system-mf)]">
          <SecurityStorySourcesRow story={story} loading={loading} />
          <SecurityStoryCheckers checkers={story?.checkers} loading={loading} />
          <div className="ml-auto flex shrink-0 items-center gap-[var(--spacing-system-mf)]">
            {loading ? (
              <>
                <MingoLink loading href="">
                  {seeHowAgentFixesLabel}
                </MingoLink>
                <InteractiveSkeleton.Button className="w-36" />
              </>
            ) : (
              <StageActions story={story} basePath={basePath} />
            )}
          </div>
        </div>
      </article>
    </div>
  );
}

/** The two actions. A story with nothing to fix offers only itself. */
function StageActions({ story, basePath }: { story: SecurityStory; basePath: string }) {
  const link = useContentCardLink({ type: SECURITY_STORY_DOCUMENT_TYPE, slug: story.slug, basePath, url: story.url });
  const fixHref = securityStoryAgentFixHref(story, link.href);
  return (
    <>
      {fixHref && (
        <MingoLink href={fixHref} className="whitespace-nowrap">
          {seeHowAgentFixesLabel}
        </MingoLink>
      )}
      <Button variant="accent" linkProps={link}>
        Read the story
      </Button>
    </>
  );
}
