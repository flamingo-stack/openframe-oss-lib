'use client';

/**
 * `<SecurityStoryCard>`: one security story in a list (the Latest list, a home section, a CVE's page, related stories,
 * the chat, the recap), in the content card frame, the whole card a link to the story (the lib's ONE content-card link,
 * `useContentCardLink`). The same fields everywhere: the kind's icon, the urgency and the date, the title with the
 * story's cover beside it, what it means, who it is for, the fix, and where it was reported with who checked it.
 *
 * Its `digest` size is the email's row (the recap): the urgency, the headline, one line of what it means and one line
 * of the fix. The list (`SecurityStoryCardList`) and the grid (`SecurityStoryGrid`) are in files of their own, and so is
 * the home stage's card (`SecurityStoryDeck`), which offers two actions and so is not one link.
 *
 * Every run of text holds a FIXED number of lines, whole in its tooltip, so a card is one height whatever its story
 * says. `loading` (or a page's loading scope) draws the same frame, rows and line boxes.
 */

import type { ReactNode } from 'react';
import Link from '../../../embed-shims/next-link';
import { SECURITY_STORY_DOCUMENT_TYPE, type SecurityStorySummary } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { SECURITY_STORY_FOR_YOU_LABEL } from '../../../utils/security-story-copy';
import { SECURITY_STORY_BASE_PATH } from '../../../utils/security-story-url';
import {
  CONTENT_CARD_FRAME_CLASS,
  CONTENT_CARD_SKELETON_FRAME_CLASS,
} from '../../chat/entity-cards/content-card-frame';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { NAV_FOCUS_CLASS } from '../../navigation/site-nav-link';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryCardLines, storyLinesClass, StoryLinesSkeleton } from './security-story-card-lines';
import { SecurityStoryCardMeta } from './security-story-card-meta';
import { SecurityStoryCheckers } from './security-story-checkers';
import { SecurityStoryCover } from './security-story-cover';
import { SecurityStoryDigestLines } from './security-story-digest-lines';
import { SecurityStoryMetaRow } from './security-story-meta-row';
import { SecurityStorySourcesRow } from './security-story-sources-row';

/**
 * `default`: a list's card. `digest`: an email digest's row (the recap): the meta row, the headline, ONE line of what it
 * means and ONE line of the fix, no sources line (its foot holds only who fact checked it) and never a cover, so a
 * week's stories read as a short list.
 */
export type SecurityStoryCardSize = 'default' | 'digest';

/** The body, a column whose foot (`mt-auto`) ends the cards of a row on one line. */
const BODY_CLASS = '@container flex h-full min-w-0 flex-col';
const SIZE_BODY_CLASS: Record<SecurityStoryCardSize, string> = {
  default: 'gap-[var(--spacing-system-sf)] p-[var(--spacing-system-lf)]',
  digest: 'gap-[var(--spacing-system-xsf)] p-[var(--spacing-system-mf)]',
};
/** A list's card stands on its own ground; a digest row is part of the page it is listed on. */
const SIZE_FRAME_CLASS: Record<SecurityStoryCardSize, string> = {
  default: 'flex flex-col bg-ods-card',
  digest: 'flex flex-col',
};
/**
 * The card's foot, pinned to the bottom: where it was reported (`SecurityStorySourcesRow`, whose names truncate) and, at
 * its end, who fact checked it (`SecurityStoryCheckers`). One line at every width, so it is one height on every story; a
 * digest row has no sources line and keeps the foot for the checkers alone, the row of a face's height.
 */
const FOOT_CLASS = 'mt-auto flex min-h-6 items-center gap-[var(--spacing-system-sf)]';
const DIGEST_FOOT_CLASS = cn(FOOT_CLASS, 'pt-[var(--spacing-system-xsf)]');
const FOOT_CHECKERS_CLASS = 'ml-auto shrink-0';

/** The head: the meta row and the title in one column, the cover's place at the card's top right. */
const HEAD_CLASS = 'flex items-start gap-[var(--spacing-system-sf)]';
const HEAD_TEXT_CLASS = 'flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xsf)]';
/** A headline is about 80 characters, at most 90 in nine stories of ten: four lines beside the cover. */
const TITLE_LINES = { lines: 4, wide: 2 } as const;
const TITLE_CLASS = cn(storyLinesClass(TITLE_LINES), 'text-pretty text-ods-text-primary text-h3');
/** The lines a real story's sentences take at the narrowest card of the grid. */
const TEXT_LINES = {
  meaning: { lines: 3, wide: 2 },
  forYou: { lines: 2, wide: 1 },
  fix: { lines: 3, wide: 2 },
} as const;
const FOR_YOU_LABEL = `${SECURITY_STORY_FOR_YOU_LABEL}:`;

/**
 * A digest row's text: the headline in three lines on a phone and two from the content's md step, and each of its two
 * lines (what it means, the fix) in two lines on a phone and one from md, the whole text in its tooltip. Its skeleton
 * draws the same counts per step (`SecurityStoryDigestLines` draws its lines' own loading form).
 */
const DIGEST_TITLE_CLASS =
  'line-clamp-3 min-h-[3lh] content-md:line-clamp-2 content-md:min-h-[2lh] text-pretty text-ods-text-primary text-h3';

export interface SecurityStoryCardProps {
  /** The story. Not needed while `loading`. */
  story?: SecurityStorySummary;
  /** The story is still read: the card draws its own skeleton (also in a loading scope). */
  loading?: boolean;
  /** The path of the records' pages, for a row the server answers with no address. Default `/stories`. */
  basePath?: string;
  /** See `SecurityStoryCardSize`. */
  size?: SecurityStoryCardSize;
  className?: string;
}

export function SecurityStoryCard({
  story,
  loading,
  basePath = SECURITY_STORY_BASE_PATH,
  size = 'default',
  className,
}: SecurityStoryCardProps) {
  const inScope = useLoadingScope();
  const Body = size === 'digest' ? DigestBody : CardBody;
  if (inScope || loading || !story)
    return (
      <div className={cn(CONTENT_CARD_SKELETON_FRAME_CLASS, SIZE_FRAME_CLASS[size], className)} aria-hidden="true">
        <div className={cn(BODY_CLASS, SIZE_BODY_CLASS[size])}>
          <Body />
        </div>
      </div>
    );
  return (
    <StoryLink story={story} basePath={basePath} className={cn(SIZE_FRAME_CLASS[size], className)}>
      <article className={cn(BODY_CLASS, SIZE_BODY_CLASS[size])}>
        <Body story={story} />
      </article>
    </StoryLink>
  );
}

/** The card's frame, which is the link to its story. */
function StoryLink({
  story,
  basePath,
  className,
  children,
}: {
  story: SecurityStorySummary;
  basePath: string;
  className?: string;
  children: ReactNode;
}) {
  const link = useContentCardLink({ type: SECURITY_STORY_DOCUMENT_TYPE, slug: story.slug, basePath, url: story.url });
  return (
    <Link {...link} className={cn(CONTENT_CARD_FRAME_CLASS, NAV_FOCUS_CLASS, className)}>
      {children}
    </Link>
  );
}

/** A list's card, or (with no story) its loading form. */
function CardBody({ story }: { story?: SecurityStorySummary }) {
  const loading = !story;
  return (
    <>
      <div className={HEAD_CLASS}>
        <div className={HEAD_TEXT_CLASS}>
          <SecurityStoryCardMeta story={story} loading={loading} />
          {story ? (
            <h3 className={TITLE_CLASS} title={story.title}>
              {story.title}
            </h3>
          ) : (
            <StoryLinesSkeleton type="h3" {...TITLE_LINES} />
          )}
        </div>
        <SecurityStoryCover variant="card" story={story} loading={loading} />
      </div>
      <SecurityStoryCardLines
        story={story}
        loading={loading}
        size="h6"
        lines={TEXT_LINES}
        forYouLabel={FOR_YOU_LABEL}
      />
      <div className={FOOT_CLASS}>
        <SecurityStorySourcesRow story={story} loading={loading} />
        <SecurityStoryCheckers checkers={story?.checkers} loading={loading} className={FOOT_CHECKERS_CLASS} />
      </div>
    </>
  );
}

/** The meta row's loading form reads no field; it is handed an empty story. */
const LOADING_META = {
  softwareLogo: null,
  kind: 'weakness',
  softwareNames: [] as string[],
  title: '',
  urgency: 'watch',
  firstReportedAt: null,
  publishedAt: null,
  checkedAt: null,
  postCount: 0,
  linkCount: 0,
} as const;

/** The recap's row, or (with no story) its loading form. */
function DigestBody({ story }: { story?: SecurityStorySummary }) {
  const loading = !story;
  return (
    <>
      <SecurityStoryMetaRow story={story ?? LOADING_META} loading={loading} compact />
      {story ? (
        <h3 className={DIGEST_TITLE_CLASS} title={story.title}>
          {story.title}
        </h3>
      ) : (
        <>
          <TextLineSkeleton type="h3" lines={3} className="w-full content-md:hidden" />
          <TextLineSkeleton type="h3" lines={2} className="hidden w-full content-md:flex" />
        </>
      )}
      <SecurityStoryDigestLines story={story} loading={loading} />
      <div className={DIGEST_FOOT_CLASS}>
        <SecurityStoryCheckers checkers={story?.checkers} loading={loading} className={FOOT_CHECKERS_CLASS} />
      </div>
    </>
  );
}
