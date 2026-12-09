'use client';

/**
 * `<SecurityStoryDetailPage>`: one security story, the full page, driven only by `SecurityStory` data. It fetches its
 * own story (`${endpoint}/${slug}`, via `useSelfFetch`, like `<ReleaseDetailPage>`), or takes the server's
 * `initialData`, so every host mounts it the same way. What only the host knows comes as props: the download page,
 * its source tag, its price line, its disclosure and where else the Mingo prompt runs (`mcpLine`). The lib names no
 * site.
 *
 * Layout: ONE centred column, so no side column is left empty for the article's length. The meta row every card leads
 * with (`SecurityStoryMetaRow`), the title and its lead on one measure, then "Does this affect you?" (its answer, and
 * who is and is not affected as its help); what happened, what it could cost, what to do, then the fix card (the fix,
 * the email of the steps and `FixWithMingoButton`, equal secondaries, and `FixWithMingoNote`), and everything else
 * folded under one "Details" list (THE shared FAQ accordion). The page is the article layout every detail page uses (`ArticleDetailLayout`, the blog post's). On a phone a bottom
 * bar (`PhoneActionBar`) carries the stage's one action while neither the check nor the fix card is on screen. The
 * breadcrumb names the software the story is about. A highlight's `[n]` opens the sources and scrolls to the one it
 * rests on. A withdrawn story says so first, an archived one that it is no longer updated (the lib's `Alert`). The
 * host's disclosure (every step works without OpenFrame) closes the fix card's note.
 *
 * While the story is read the page draws itself in a loading scope: every part is its own skeleton.
 */

import { type ReactNode, type RefObject, Fragment, useEffect, useRef, useState } from 'react';
import Link from '../../../embed-shims/next-link';
import { useContentMdUp } from '../../../hooks/ui/use-content-breakpoint';
import { useSelfFetch } from '../../../hooks/use-self-fetch';
import { PHONE_FULL_WIDTH_CLASS } from '../../../styles/component-sizes';
import {
  EMAIL_STEPS_LABEL,
  QUIET_LINK_CLASS,
  SECURITY_STORY_KIND_LABELS,
  securityStoryVerdict,
  type SecurityStory,
  type SecurityStoryAnswer,
  SECURITY_STORY_FIX_LABEL,
} from '../../../types/security-story';
import { securityStoryMingoCommand } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { ContentCardFrame } from '../../chat/entity-cards/content-card-frame';
import { EmptyState } from '../../empty-state';
import { FaqAccordion } from '../../faq-accordion';
import { ArticleDetailLayout } from '../../layout/article-detail-layout';
import { SectionHeading } from '../../layout/page-heading';
import { LoadingFallback } from '../../loading/loading-fallback';
import {
  InteractiveSkeleton,
  TextLineSkeleton,
  TextLinesByBreakpointSkeleton,
  UnifiedSkeleton,
} from '../../loading/unified-skeleton';
import { Alert, AlertDescription, AlertTitle } from '../../ui/alert';
import { Breadcrumb, BreadcrumbItem, BreadcrumbLink, BreadcrumbList, BreadcrumbSeparator } from '../../ui/breadcrumb';
import { Button } from '../../ui/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { StickyActionBar, useBetweenAnchors } from '../../ui/sticky-action-bar';
import { FixWithMingoButton, FixWithMingoNote } from './fix-with-mingo-button';
import { SECURITY_STORY_SECONDARY_CLASS, SecurityStoryMetaRow, storyDate } from './security-story-display';
import { stepsMailto } from './security-story-links';
import { SecurityStoryMingoRun } from './security-story-mingo-run';
import {
  evidenceAnchorId,
  scrollToEvidence,
  StoryEvidence,
  StoryHelps,
  StoryHistory,
  StoryImpact,
  StoryItDetails,
  StoryMessages,
  StoryPart,
  StoryParagraph,
  StoryQuestions,
  StorySoftware,
  StorySteps,
} from './security-story-sections';

const DEFAULT_ENDPOINT = '/api/stories';
/** A story title's typical lines at `text-h1`. */
const TITLE_LINES = { phone: 4, md: 3, lg: 2 } as const;
/** The highlights the page's loading state draws: every story carries three. */
const STORY_HIGHLIGHTS_SKELETON_COUNT = 3;
/** The folded parts, by id: the highlights' refs open `sources`. */
const DETAILS = {
  full: 'full',
  messages: 'messages',
  software: 'software',
  sources: 'sources',
  it: 'it',
  history: 'history',
} as const;
type DetailId = (typeof DETAILS)[keyof typeof DETAILS];

/**
 * The story the page draws while it is read: every field empty, so each part draws its own skeleton.
 */
const EMPTY_STORY: SecurityStory = {
  id: '',
  slug: '',
  url: '',
  title: '',
  subtitle: null,
  urgency: 'watch',
  trend: null,
  kind: 'weakness',
  fixLine: null,
  highlights: [],
  forYou: null,
  firstReportedAt: null,
  publishedAt: null,
  checkedAt: null,
  softwareNames: [],
  softwareLogo: null,
  cveIds: [],
  voices: [],
  sources: [],
  postCount: 0,
  linkCount: 0,
  noLongerUpdated: false,
  withdrawn: false,
  whoAffected: null,
  notAffected: null,
  whatHappened: null,
  whyHere: null,
  questions: [],
  verdicts: [],
  steps: [],
  messages: [],
  impact: { money: null, time: null, data: null, law: null, note: null, revenueBands: [] },
  script: null,
  software: [],
  helps: [],
  evidence: [],
  officialEvidence: null,
  stats: { voices: 0, outlets: 0 },
  itDetails: [],
  changes: [],
  correctionNote: null,
  correctedAt: null,
  checkedBy: null,
};

export interface SecurityStoryDetailPageProps {
  /** The story to fetch. Not needed when `initialData` is supplied. */
  slug?: string;
  /** The server's story (SSR, the desk's preview): skips the client fetch. */
  initialData?: SecurityStory | null;
  /** Base GET endpoint for one story; the slug is appended. Default `/api/stories`. */
  endpoint?: string;
  /** The breadcrumb's way back to the list. Default `{ label: 'Latest', href: '/stories' }`; `false` hides the link. */
  backButton?: { label?: string; href?: string } | false;
  /** Render the standalone `<ArticleDetailLayout>`. Default true. */
  shell?: boolean;
  /** Where "try OpenFrame free" goes; the story's campaign tags are added. */
  downloadUrl: string;
  /** The host's source tag (the site the reader came from), on every Fix and try-free link. */
  sourceTag: string;
  /** The margin report's page; left out when the host has none. */
  marginReportHref?: string;
  /** The host's price line for the Fix button ("Free for 30 days, then …"); the lib types no number. */
  priceLine?: string | null;
  /** The host's disclosure under the Fix button (who makes the site, and what it sells). */
  disclosure?: string;
  /** Where else the Mingo prompt runs, the host's words ("and in your AI tool through our MCP server"). */
  mcpLine?: string;
  /** Host slot below the page (related content, FAQ rail). */
  relatedContent?: ReactNode;
}

export function SecurityStoryDetailPage({
  slug,
  initialData,
  endpoint = DEFAULT_ENDPOINT,
  backButton,
  shell = true,
  downloadUrl,
  sourceTag,
  marginReportHref,
  priceLine,
  disclosure,
  mcpLine,
  relatedContent,
}: SecurityStoryDetailPageProps) {
  const renderShell = (node: ReactNode) =>
    shell ? <ArticleDetailLayout>{node}</ArticleDetailLayout> : <div className="page-shell-content">{node}</div>;
  const seed = initialData == null ? undefined : initialData;
  const {
    data: story,
    isLoading,
    error,
  } = useSelfFetch<SecurityStory>(slug ? `${endpoint}/${encodeURIComponent(slug)}` : null, { initialData: seed });
  const scoped = useLoadingScope();
  const loading = scoped || (isLoading && !story);

  if (!loading && (error || !story)) {
    return renderShell(
      <EmptyState
        type="generic"
        title="Story not found"
        description="This story does not exist, or it is not published yet."
        ctaText="All stories"
        ctaHref={(backButton ? backButton.href : undefined) ?? '/stories'}
        ctaVariant="secondary"
      />,
    );
  }
  const view = story ?? EMPTY_STORY;
  const page = (
    <StoryBody
      story={view}
      backButton={backButton}
      host={{ downloadUrl, sourceTag, marginReportHref, priceLine, disclosure, mcpLine }}
      relatedContent={relatedContent}
    />
  );
  return renderShell(loading ? <LoadingFallback label="Loading the story">{page}</LoadingFallback> : page);
}

type HostFacts = Pick<
  SecurityStoryDetailPageProps,
  'downloadUrl' | 'sourceTag' | 'marginReportHref' | 'priceLine' | 'disclosure' | 'mcpLine'
>;

function StoryBody({
  story,
  backButton,
  host,
  relatedContent,
}: {
  story: SecurityStory;
  backButton: SecurityStoryDetailPageProps['backButton'];
  host: HostFacts;
  relatedContent?: ReactNode;
}) {
  const loading = useLoadingScope();
  const [answers, setAnswers] = useState<Partial<Record<string, SecurityStoryAnswer>>>({});
  const [showAnyway, setShowAnyway] = useState(false);
  const [openDetails, setOpenDetails] = useState<DetailId[]>([]);
  const verdict = loading ? null : securityStoryVerdict(story, answers);
  const notAffected = !!verdict?.notAffected;
  const stage: ReaderStage = verdict === null ? 'unanswered' : notAffected ? 'not-affected' : 'affected';
  const folded = notAffected && !showAnyway;
  const answer = (questionId: string, value: SecurityStoryAnswer) =>
    setAnswers(prev => ({ ...prev, [questionId]: value }));
  const revealSources = () =>
    setOpenDetails(prev => (prev.includes(DETAILS.sources) ? prev : [...prev, DETAILS.sources]));

  const checked = storyDate(story.checkedAt);
  // The phone's bottom bar: between the meta row and the fix card, hidden while the question is on screen.
  const metaRef = useRef<HTMLDivElement>(null);
  const checkRef = useRef<HTMLDivElement>(null);
  const railRef = useRef<HTMLDivElement>(null);
  const barVisible = usePhoneBarVisible({ story, stage, metaRef, checkRef, railRef });
  const backHref = (backButton ? backButton.href : undefined) ?? '/stories';
  const backLabel = (backButton ? backButton.label : undefined) ?? 'Latest';

  const details: { id: DetailId; title: string; show: boolean; body: ReactNode }[] = [
    {
      id: DETAILS.full,
      title: 'The full story',
      show: !!story.whatHappened && story.highlights.length > 0,
      body: <StoryParagraph text={story.whatHappened} />,
    },
    {
      id: DETAILS.messages,
      title: 'Messages ready to send',
      show: story.messages.length > 0 && !folded,
      body: <StoryMessages story={story} />,
    },
    {
      id: DETAILS.software,
      title: 'Related software',
      show: story.software.length > 0 || story.helps.length > 0,
      body: (
        <div className="flex flex-col gap-[var(--spacing-system-l)]">
          {story.software.length > 0 && (
            <StorySoftware software={story.software} marginReportHref={host.marginReportHref} />
          )}
          {story.helps.length > 0 && <StoryHelps helps={story.helps} />}
        </div>
      ),
    },
    { id: DETAILS.sources, title: 'What people are saying', show: true, body: <StoryEvidence story={story} /> },
    {
      id: DETAILS.it,
      title: 'Details for your IT person',
      show: story.itDetails.length > 0 || story.cveIds.length > 0,
      body: <StoryItDetails story={story} />,
    },
    {
      id: DETAILS.history,
      title: 'How this story was made',
      show: !!story.checkedBy || story.changes.length > 0,
      body: <StoryHistory story={story} />,
    },
  ];

  return (
    <article className={'flex w-full flex-col gap-[var(--spacing-system-xl)]'}>
      <Breadcrumb>
        <BreadcrumbList>
          {backButton !== false && (
            <>
              <BreadcrumbItem>
                <BreadcrumbLink asChild>
                  <Link href={backHref}>{backLabel}</Link>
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
        <div ref={metaRef}>
          <SecurityStoryMetaRow story={story} loading={loading} />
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
      </header>

      <div ref={checkRef}>
        <StoryPart title="Does this affect you?">
          <StoryQuestions story={story} answers={answers} onAnswer={answer} verdict={verdict} />
        </StoryPart>
      </div>

      <StoryPart title="What happened">
        <div className="flex flex-col gap-[var(--spacing-system-mf)]">
          <StoryHighlights story={story} onReveal={revealSources} />
          {/* The bullets say it; the full paragraph is in Details. A story with no bullets shows the paragraph here. */}
          {(loading || story.highlights.length === 0) && <StoryParagraph text={story.whatHappened} lines={4} />}
        </div>
      </StoryPart>

      <StoryPart title="What it could cost a company like yours">
        <StoryImpact impact={story.impact} />
      </StoryPart>

      <StoryPart id="story-steps" title="What to do">
        <div>
          {folded ? (
            <p className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)] text-ods-text-secondary text-h4">
              You told us you are not affected, so these steps are folded.
              <Button size="small" variant="outline" onClick={() => setShowAnyway(true)}>
                Show them anyway
              </Button>
            </p>
          ) : (
            <StorySteps steps={story.steps} />
          )}
        </div>
      </StoryPart>

      {/* Mingo running the same fix, step by step: the shared scripted run, playing while it is on screen. */}
      {(loading || (story.script && !folded)) && (
        <StoryPart title="Or let Mingo do it">
          <SecurityStoryMingoRun slug={story.slug} script={story.script} loading={loading} />
          {story.script && (
            <p className={SECURITY_STORY_SECONDARY_CLASS}>
              Nothing changes until you approve the steps that wait for your OK. The same prompt runs as{' '}
              {securityStoryMingoCommand(story.slug)} in Mingo{host.mcpLine ? `, ${host.mcpLine}` : ''}.
            </p>
          )}
        </StoryPart>
      )}

      {/* The fix and its actions follow the steps they act on, in the article's one column. */}
      <div ref={railRef}>
        <ActionRail story={story} host={host} />
      </div>

      {!loading && (
        <section
          aria-labelledby="story-details"
          className="flex flex-col gap-[var(--spacing-system-sf)]"
          data-loading-optional
        >
          <div id="story-details">
            <SectionHeading title="Details" />
          </div>
          {/* THE shared FAQ accordion: one accordion on every page. */}
          <FaqAccordion
            items={details
              .filter(d => d.show)
              .map(d => ({
                id: d.id,
                question: d.title,
                answer: d.body,
                anchorId: d.id === DETAILS.sources ? 'story-sources' : `story-detail-${d.id}`,
              }))}
            openIds={openDetails}
            onOpenIdsChange={ids => setOpenDetails(ids as DetailId[])}
          />
        </section>
      )}

      {!loading && <PhoneActionBar story={story} host={host} stage={stage} visible={barVisible} />}

      {/* Keyed for the same reason as the release page's slot (a server-built slot crossing the RSC boundary). */}
      <Fragment key="related-content">{relatedContent}</Fragment>
    </article>
  );
}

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
 * Where the reader is: before they answer the check, after an answer that says the story touches them (Yes or Not
 * sure), or after one that says it does not. The phone bar's one action follows it.
 */
type ReaderStage = 'unanswered' | 'affected' | 'not-affected';

/**
 * The fix card after "What to do": the fix in one sentence and its two actions, a pair of equal secondaries (the
 * brand's yellow is the site's one call to action, sign up), then what Mingo is and costs (`FixWithMingoNote`).
 */
function ActionRail({ story, host }: { story: SecurityStory; host: HostFacts }) {
  const loading = useLoadingScope();
  return (
    <ContentCardFrame
      as="div"
      aria-label="What to do now"
      role="complementary"
      className="flex flex-col gap-[var(--spacing-system-mf)] p-[var(--spacing-system-lf)]"
    >
      {loading ? (
        <TextLineSkeleton type="h3" lines={2} className="w-full" />
      ) : (
        story.fixLine && (
          <div className="flex flex-col gap-[var(--spacing-system-xxs)]">
            <span className="text-ods-text-secondary text-h5">{SECURITY_STORY_FIX_LABEL}</span>
            <p className="text-ods-text-primary text-h3">{story.fixLine}</p>
          </div>
        )
      )}
      <div className="flex flex-col gap-[var(--spacing-system-xsf)] content-md:flex-row">
        {loading ? (
          <>
            <InteractiveSkeleton.Button className="w-full content-md:w-36" />
            <InteractiveSkeleton.Button className="w-full content-md:w-36" />
          </>
        ) : (
          <>
            <EmailStepsButton story={story} />
            <FixWithMingoButton
              story={story}
              priceLine={host.priceLine}
              downloadUrl={host.downloadUrl}
              sourceTag={host.sourceTag}
              className={PHONE_FULL_WIDTH_CLASS}
            />
          </>
        )}
      </div>
      <FixWithMingoNote priceLine={host.priceLine} disclosure={host.disclosure} />
    </ContentCardFrame>
  );
}

/** The email of a story's steps: a secondary, equal to the Fix button beside it (most readers hand the steps on). */
function EmailStepsButton({ story, className }: { story: SecurityStory; className?: string }) {
  return (
    <Button variant="outline" href={stepsMailto(story)} className={cn(PHONE_FULL_WIDTH_CLASS, className)}>
      {EMAIL_STEPS_LABEL}
    </Button>
  );
}

/** Whether an element is on screen (any part of it in the viewport). */
function useOnScreen(ref: RefObject<Element | null>): boolean {
  const [onScreen, setOnScreen] = useState(false);
  useEffect(() => {
    const el = ref.current;
    if (!el || typeof IntersectionObserver === 'undefined') return undefined;
    const observer = new IntersectionObserver(([entry]) => setOnScreen(!!entry?.isIntersecting));
    observer.observe(el);
    return () => observer.disconnect();
  }, [ref]);
  return onScreen;
}

/** The site header's height: the meta row counts as passed once it is under it. */
const SITE_HEADER_PX = 72;

/**
 * Whether the phone's bottom bar shows: past the meta row and before the fix card (the action is never shown twice,
 * and the bar never covers the article's end), never while the "Does this affect you?" check is on screen (the reader
 * answers the question first), and only when the stage has an action.
 */
function usePhoneBarVisible({
  story,
  stage,
  metaRef,
  checkRef,
  railRef,
}: {
  story: SecurityStory;
  stage: ReaderStage;
  metaRef: RefObject<HTMLDivElement | null>;
  checkRef: RefObject<HTMLDivElement | null>;
  railRef: RefObject<HTMLDivElement | null>;
}): boolean {
  // Between the meta row and the fix card: once the card is reached the bar is gone for good, so it never covers the
  // article's end.
  const beforeRail = useBetweenAnchors({ after: metaRef, before: railRef, topOffset: SITE_HEADER_PX });
  const checkOnScreen = useOnScreen(checkRef);
  const contentMdUp = useContentMdUp();
  const hasAction = stage === 'unanswered' || (stage === 'affected' && !!story.script);
  return contentMdUp === false && hasAction && beforeRail && !checkOnScreen;
}

/**
 * The phone's bottom bar: the stage's ONE action (before an answer the steps by email, after Yes or Not sure Fix with
 * OpenFrame Mingo, after No nothing), a secondary like every story action.
 */
function PhoneActionBar({
  story,
  host,
  stage,
  visible,
}: {
  story: SecurityStory;
  host: HostFacts;
  stage: ReaderStage;
  visible: boolean;
}) {
  if (stage === 'not-affected' || (stage === 'affected' && !story.script)) return null;
  return (
    // Hidden, it is also invisible: parked under the fold, it would still be drawn in a full-page capture.
    <StickyActionBar visible={visible} className={cn('content-md:hidden', !visible && 'invisible')}>
      {stage === 'unanswered' ? (
        <EmailStepsButton story={story} />
      ) : (
        <FixWithMingoButton
          story={story}
          priceLine={host.priceLine}
          downloadUrl={host.downloadUrl}
          sourceTag={host.sourceTag}
          fullWidth
        />
      )}
    </StickyActionBar>
  );
}

/** The highlights, each with numbered refs that open the sources and scroll to the one it rests on. */
function StoryHighlights({ story, onReveal }: { story: Pick<SecurityStory, 'highlights'>; onReveal: () => void }) {
  if (useLoadingScope()) {
    return (
      <ul className="flex flex-col gap-[var(--spacing-system-xxs)] pl-[var(--spacing-system-mf)]">
        {Array.from({ length: STORY_HIGHLIGHTS_SKELETON_COUNT }, (_, i) => (
          <li key={i} data-loading-item>
            <TextLineSkeleton type="h4" className="w-full" />
          </li>
        ))}
      </ul>
    );
  }
  if (story.highlights.length === 0) return null;
  return (
    <ul className="flex list-disc flex-col gap-[var(--spacing-system-xxs)] pl-[var(--spacing-system-mf)] text-ods-text-primary text-h4 marker:text-ods-text-muted">
      {story.highlights.map(h => (
        <li key={h.text} data-loading-item>
          {h.text}
          {h.refs.map(n => (
            <Link
              key={n}
              href={`#${evidenceAnchorId(n)}`}
              onClick={e => scrollToEvidence(e, n, onReveal)}
              className={cn('ml-[var(--spacing-system-xxs)]', QUIET_LINK_CLASS)}
              aria-label={`Source ${n}`}
            >
              [{n}]
            </Link>
          ))}
        </li>
      ))}
    </ul>
  );
}
