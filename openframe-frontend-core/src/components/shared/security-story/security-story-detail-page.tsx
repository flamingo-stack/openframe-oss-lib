'use client';

/**
 * `<SecurityStoryDetailPage>`: one OpenSec story, the full page, driven only by `SecurityStory` data. It fetches its
 * own story (`${endpoint}/${slug}`, via `useSelfFetch`, like `<ReleaseDetailPage>`), or takes the server's
 * `initialData`, so the hub's opensec platform, the OpenFrame app and the embedding example mount it the same way.
 *
 * Order: breadcrumb; urgency and first reported; title; subtitle; the fix; highlights with their evidence refs; why it
 * still matters; how it was made; what changed; who is affected; "Does this affect you?"; Fix with OpenFrame Mingo;
 * what happened; what it could cost; what to do; what Mingo will do; messages ready to send; related software;
 * open-source tools that help; what people are saying; details for the IT person. A "not affected" verdict folds the
 * steps and messages (with "Show them anyway"). A withdrawn story says so first; an archived one says it is no longer
 * updated.
 *
 * While the story is read the page draws itself in a loading scope: every section is its own skeleton.
 */

import { type ReactNode, Fragment, useState } from 'react';

import Link from '../../../embed-shims/next-link';
import { useSelfFetch } from '../../../hooks/use-self-fetch';
import {
  SECURITY_STORY_KIND_LABELS,
  securityStoryVerdict,
  type SecurityStory,
  type SecurityStoryAnswer,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { PageShell } from '../../layout/article-detail-layout';
import { LoadingFallback } from '../../loading/loading-fallback';
import { TextLineSkeleton, TextLinesByBreakpointSkeleton, UnifiedSkeleton } from '../../loading/unified-skeleton';
import { Breadcrumb, BreadcrumbItem, BreadcrumbLink, BreadcrumbList, BreadcrumbSeparator } from '../../ui/breadcrumb';
import { Button } from '../../ui/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { FixWithMingoDialog } from './fix-with-mingo-dialog';
import { SecurityStoryUrgencyTag, storyDate } from './security-story-display';
import { stepsMailto } from './security-story-links';
import {
  scrollToEvidence,
  StoryAffectedBox,
  StoryEvidence,
  StoryHelps,
  StoryImpact,
  StoryItDetails,
  StoryMessages,
  StoryMingo,
  StoryParagraph,
  StoryQuestions,
  StorySection,
  StorySoftware,
  StorySteps,
} from './security-story-sections';

const DEFAULT_ENDPOINT = '/api/stories';
const DEFAULT_DOWNLOAD_URL = 'https://www.flamingo.run/download';
/** A story title's typical lines at `text-h1`. */
const TITLE_LINES = { phone: 4, md: 3, lg: 2 } as const;
/** The highlights the page's loading state draws: every story carries three. */
const STORY_HIGHLIGHTS_SKELETON_COUNT = 3;
const MUTED_CLASS = 'text-ods-text-muted text-h6';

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
  cveIds: [],
  voices: [],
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
  /** Render the standalone `<PageShell>`. Default true. */
  shell?: boolean;
  /** Where "try OpenFrame free" goes; the story's campaign tags are added. */
  downloadUrl?: string;
  /** Where "get alerts for this software" goes; left out when the host has no alerts page. */
  alertsHref?: string;
  /** The margin report's page; left out when the host has none. */
  marginReportHref?: string;
  /** The host's price line for the Fix dialog ("Free for 30 days, then …"); the lib types no number. */
  priceLine?: string | null;
  /** Host slot below the page (related content, FAQ rail). */
  relatedContent?: ReactNode;
}

export function SecurityStoryDetailPage({
  slug,
  initialData,
  endpoint = DEFAULT_ENDPOINT,
  backButton,
  shell = true,
  downloadUrl = DEFAULT_DOWNLOAD_URL,
  alertsHref,
  marginReportHref,
  priceLine,
  relatedContent,
}: SecurityStoryDetailPageProps) {
  const renderShell = (node: ReactNode) =>
    shell ? <PageShell>{node}</PageShell> : <div className="page-shell-content">{node}</div>;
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
      <div className="py-16 text-center">
        <h1 className="mb-4 text-ods-text-primary text-h1">Story not found</h1>
        <p className="text-ods-text-secondary text-h4">This story does not exist, or it is not published yet.</p>
      </div>,
    );
  }
  const view = story ?? EMPTY_STORY;
  const page = (
    <StoryBody
      story={view}
      backButton={backButton}
      downloadUrl={downloadUrl}
      alertsHref={alertsHref}
      marginReportHref={marginReportHref}
      priceLine={priceLine}
      relatedContent={relatedContent}
    />
  );
  return renderShell(loading ? <LoadingFallback label="Loading the story">{page}</LoadingFallback> : page);
}

function StoryBody({
  story,
  backButton,
  downloadUrl,
  alertsHref,
  marginReportHref,
  priceLine,
  relatedContent,
}: {
  story: SecurityStory;
  backButton: SecurityStoryDetailPageProps['backButton'];
  downloadUrl: string;
  alertsHref?: string;
  marginReportHref?: string;
  priceLine?: string | null;
  relatedContent?: ReactNode;
}) {
  const loading = useLoadingScope();
  const [answers, setAnswers] = useState<Partial<Record<string, SecurityStoryAnswer>>>({});
  const [showAnyway, setShowAnyway] = useState(false);
  const [fixOpen, setFixOpen] = useState(false);
  const verdict = loading ? null : securityStoryVerdict(story, answers);
  const folded = !!verdict?.notAffected && !showAnyway;
  const answer = (questionId: string, value: SecurityStoryAnswer) =>
    setAnswers(prev => ({ ...prev, [questionId]: value }));

  const fixButton = (variant: 'accent' | 'outline') =>
    story.script ? (
      <Button variant={folded ? 'outline' : variant} onClick={() => setFixOpen(true)}>
        Fix with OpenFrame Mingo
      </Button>
    ) : null;

  const reported = storyDate(story.firstReportedAt);
  const checked = storyDate(story.checkedAt);
  const backHref = (backButton ? backButton.href : undefined) ?? '/stories';
  const backLabel = (backButton ? backButton.label : undefined) ?? 'Latest';

  return (
    <article className="mx-auto flex w-full max-w-[860px] flex-col gap-[var(--spacing-system-lf)]">
      <header className="flex flex-col gap-[var(--spacing-system-sf)]">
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
              {loading ? (
                <UnifiedSkeleton as="span" className="inline-block h-5 w-32" />
              ) : (
                SECURITY_STORY_KIND_LABELS[story.kind]
              )}
            </BreadcrumbItem>
          </BreadcrumbList>
        </Breadcrumb>

        {story.withdrawn && (
          <div
            role="note"
            data-loading-optional
            className="rounded-md border border-ods-error bg-ods-error-secondary p-[var(--spacing-system-mf)] text-ods-text-primary text-h4"
          >
            <b>Withdrawn.</b> This story was wrong and has been withdrawn.
            {story.correctionNote ? ` ${story.correctionNote}` : ''}
          </div>
        )}
        {story.noLongerUpdated && !story.withdrawn && (
          <div
            role="note"
            data-loading-optional
            className="rounded-md border border-ods-border bg-ods-card p-[var(--spacing-system-mf)] text-ods-text-secondary text-h4"
          >
            <b className="text-ods-text-primary">No longer updated.</b> What it says was right when it was last checked
            {checked ? ` on ${checked}` : ''}.
          </div>
        )}

        <div className="flex flex-wrap items-center gap-[var(--spacing-system-sf)]">
          {loading ? (
            <UnifiedSkeleton className="h-7 w-24 rounded" />
          ) : (
            <SecurityStoryUrgencyTag urgency={story.urgency} />
          )}
          {loading ? (
            <TextLineSkeleton type="h6" as="span" className="w-40" />
          ) : (
            reported && <span className={MUTED_CLASS}>First reported {reported}</span>
          )}
        </div>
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
        {loading ? (
          <div className="rounded-md border border-ods-accent p-[var(--spacing-system-sf)]">
            <TextLineSkeleton type="h4" className="w-3/4" />
          </div>
        ) : (
          story.fixLine && (
            <div className="rounded-md border border-ods-accent p-[var(--spacing-system-sf)] text-ods-text-primary text-h4">
              <b>The fix:</b> {story.fixLine}
            </div>
          )
        )}
        <StoryHighlights story={story} />
        {story.whyHere && (
          <p className="text-ods-text-secondary text-h4" data-loading-optional>
            <b className="text-ods-text-primary">Still matters</b>
            {checked ? ` (rechecked ${checked})` : ''}: {story.whyHere}
          </p>
        )}
        {story.checkedBy && (
          <p className={MUTED_CLASS} data-loading-optional>
            {story.checkedBy}
          </p>
        )}
        {story.changes.length > 0 && (
          <details data-loading-optional>
            <summary className={cn(MUTED_CLASS, 'cursor-pointer')}>
              <b>What changed:</b> {storyDate(story.changes[0].date)}: {story.changes[0].note}
            </summary>
            <ul className={cn(MUTED_CLASS, 'mt-[var(--spacing-system-xsf)] list-disc pl-[var(--spacing-system-mf)]')}>
              {story.changes.map(c => (
                <li key={`${c.date}-${c.note}`}>
                  {storyDate(c.date)}: {c.note}
                </li>
              ))}
            </ul>
          </details>
        )}
      </header>

      <StoryAffectedBox story={story} />

      <StorySection title="Does this affect you?">
        <StoryQuestions story={story} answers={answers} onAnswer={answer} verdict={verdict} />
        <div className="flex flex-wrap gap-[var(--spacing-system-xsf)]">
          {fixButton('accent')}
          {alertsHref && (
            <Button variant="outline" href={alertsHref}>
              Get alerts for this software
            </Button>
          )}
        </div>
        <p className={MUTED_CLASS}>
          Mingo checks first and changes nothing without your OK. OpenSec is made by Flamingo, which sells OpenFrame.
        </p>
      </StorySection>

      <StorySection title="What happened">
        <StoryParagraph text={story.whatHappened} lines={4} />
      </StorySection>

      <StorySection title="What it could cost a company like yours">
        <StoryImpact impact={story.impact} />
      </StorySection>

      <StorySection id="story-steps" title="What to do">
        {folded && (
          <p className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)] text-ods-text-secondary text-h4">
            You told us you are not affected, so these steps are folded.
            <Button size="small" variant="outline" onClick={() => setShowAnyway(true)}>
              Show them anyway
            </Button>
          </p>
        )}
        {!folded && <StorySteps steps={story.steps} />}
        {!folded && !loading && (
          <div data-loading-optional className="flex flex-wrap gap-[var(--spacing-system-xsf)]">
            {fixButton('accent')}
            <Button variant="outline" href={stepsMailto(story)}>
              Email these steps to my IT person
            </Button>
          </div>
        )}
      </StorySection>

      {story.script && (
        <StorySection title="What Mingo will do" optional>
          <StoryMingo script={story.script} fixButton={fixButton('accent')} />
        </StorySection>
      )}

      {story.messages.length > 0 && !folded && (
        <StorySection title="Messages ready to send" optional>
          <StoryMessages story={story} />
        </StorySection>
      )}

      {story.software.length > 0 && (
        <StorySection title="Related software" optional>
          <StorySoftware software={story.software} marginReportHref={marginReportHref} />
        </StorySection>
      )}

      {story.helps.length > 0 && (
        <StorySection title="Open-source tools that can help" optional>
          <StoryHelps helps={story.helps} />
        </StorySection>
      )}

      <StorySection id="story-sources" title="What people are saying">
        <StoryEvidence story={story} />
      </StorySection>

      <StoryItDetails story={story} />

      {story.script && (
        <FixWithMingoDialog
          open={fixOpen}
          onClose={() => setFixOpen(false)}
          story={story}
          priceLine={priceLine}
          downloadUrl={downloadUrl}
        />
      )}

      {/* Keyed for the same reason as the release page's slot (a server-built slot crossing the RSC boundary). */}
      <Fragment key="related-content">{relatedContent}</Fragment>
    </article>
  );
}

/** The highlights, each with numbered refs that scroll to the evidence they rest on. */
function StoryHighlights({ story }: { story: Pick<SecurityStory, 'highlights'> }) {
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
    <ul className="flex list-disc flex-col gap-[var(--spacing-system-xxs)] pl-[var(--spacing-system-mf)] text-ods-text-primary text-h4 marker:text-ods-accent">
      {story.highlights.map(h => (
        <li key={h.text} data-loading-item>
          {h.text}
          {h.refs.map(n => (
            <Link
              key={n}
              href={`#story-evidence-${n}`}
              onClick={e => scrollToEvidence(e, n)}
              className="ml-[var(--spacing-system-xxs)] text-ods-text-secondary underline underline-offset-4 text-h6 hover:text-ods-text-primary"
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
