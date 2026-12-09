'use client';

/**
 * The parts of a security story page, each driven only by its `SecurityStory` data. Every part that shows read data
 * switches itself on the page's loading scope (its heading is static copy, drawn for real; its body is a skeleton of
 * its usual size). A part a story may not have is left out while loading and marked `data-loading-optional`.
 *
 * The page's sections are the lib's `SectionHeading` over their body; the folded details are the lib's `Accordion`;
 * a figure is `SecurityStoryFigureTile`; a number of a step is `StepNumber`; a count is `DashboardInfoCard`.
 */

import type { MouseEvent, ReactNode } from 'react';
import { useState } from 'react';

import Link from '../../../embed-shims/next-link';
import { useContentMdUp } from '../../../hooks/ui/use-content-breakpoint';
import { useCopyToClipboard } from '../../../hooks/use-copy-to-clipboard';
import {
  SECURITY_STORY_ANSWER_LABELS,
  SECURITY_STORY_ANSWERS,
  SECURITY_STORY_MESSAGE_AUDIENCE_LABELS,
  SECURITY_STORY_TREND_LABELS,
  INLINE_LINK_CLASS,
  type SecurityStory,
  type SecurityStoryAnswer,
  type SecurityStoryVerdict,
  visibleSecurityStoryQuestions,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { CONTENT_CARD_FRAME_CLASS, ContentCardFrame } from '../../chat/entity-cards/content-card-frame';
import { SectionHeading } from '../../layout/page-heading';
import { TextLineSkeleton, TextLinesByBreakpointSkeleton } from '../../loading/unified-skeleton';
import { Button } from '../../ui/button';
import { DashboardInfoCard } from '../../ui/dashboard-info-card';
import { FilterPill } from '../../ui/filter-pill';
import { useLoadingScope } from '../../ui/loading-scope';
import { StepNumber } from '../../ui/numbered-step';
import { RadioGroupBlock } from '../../ui/radio-group';
import { SquareAvatar } from '../../ui/square-avatar';
import { SECURITY_STORY_SECONDARY_CLASS, SecurityStoryFigureTile, storyDate } from './security-story-display';
import { evidenceHost, SecurityStoryEvidenceCard } from './security-story-evidence-card';
import { fillStoryLink } from './security-story-links';
import { SecurityStoryScriptSteps } from './security-story-script';

const BODY_CLASS = 'text-ods-text-primary text-h4';
const ROW_CLASS =
  'flex flex-col gap-[var(--spacing-system-xsf)] border-b border-ods-border py-[var(--spacing-system-mf)] last:border-b-0';
/** A story's typical steps and posts, drawn while it is read. */
const STORY_STEPS_SKELETON_COUNT = 4;
const STORY_EVIDENCE_SKELETON_COUNT = 3;

/** The id of an evidence card, which a highlight's `[n]` scrolls to. */
export function evidenceAnchorId(position: number): string {
  return `story-evidence-${position}`;
}

/**
 * Scroll to an evidence card and move focus there (the highlights' `[n]` refs). `reveal` opens the part the card sits
 * in first (it is folded under the page's details), then the card is scrolled to once it is drawn.
 */
export function scrollToEvidence(e: MouseEvent<HTMLAnchorElement>, position: number, reveal?: () => void) {
  if (typeof document === 'undefined') return;
  e.preventDefault();
  reveal?.();
  const go = () => {
    const target = document.getElementById(evidenceAnchorId(position));
    if (!target) return;
    target.scrollIntoView({ behavior: 'smooth', block: 'center' });
    target.focus({ preventScroll: true });
  };
  if (typeof window !== 'undefined' && window.requestAnimationFrame)
    window.requestAnimationFrame(() => setTimeout(go, 0));
  else go();
}

/** One section of the story's reading column: the lib's section heading over its body. */
export function StoryPart({
  id,
  title,
  children,
  optional,
}: {
  id?: string;
  title: string;
  children: ReactNode;
  optional?: boolean;
}) {
  return (
    <section
      id={id}
      data-loading-optional={optional || undefined}
      className="flex flex-col gap-[var(--spacing-system-mf)]"
    >
      {/* The heading's own rule: a title that ends in its own mark keeps it, every other ends in the accent full stop. */}
      <SectionHeading title={title} />
      {children}
    </section>
  );
}

/** A paragraph of read text: its own bars while the story is read. */
export function StoryParagraph({ text, lines = 3 }: { text: string | null; lines?: number }) {
  if (useLoadingScope()) return <TextLineSkeleton type="h4" lines={lines} className="w-full" />;
  if (!text) return null;
  return <p className={BODY_CLASS}>{text}</p>;
}

/**
 * Why the verdict is what it is, shown only once the reader has answered: "Affects" under an affected verdict, "Not
 * affected" under a not-affected one, and "Why it still matters" when a reader is not sure. Each fact is a row of a
 * definition list (its label at the caption step in a left column from the content's md step, its text at body size),
 * so the explanation reads at the size of the story, not as fine print.
 */
export function StoryAffected({
  story,
  verdict,
  unsure,
}: {
  story: Pick<SecurityStory, 'whoAffected' | 'notAffected' | 'whyHere'>;
  verdict: SecurityStoryVerdict | null;
  unsure: boolean;
}) {
  if (!verdict) return null;
  const rows = [
    { label: 'Affects', text: verdict.notAffected ? null : story.whoAffected },
    { label: 'Not affected', text: verdict.notAffected ? story.notAffected : null },
    { label: 'Why it still matters', text: unsure ? story.whyHere : null },
  ].filter((row): row is { label: string; text: string } => !!row.text);
  if (rows.length === 0) return null;
  return (
    <dl className="flex flex-col gap-[var(--spacing-system-mf)] border-t border-ods-border pt-[var(--spacing-system-mf)]">
      {rows.map(row => (
        <div
          key={row.label}
          className="grid grid-cols-1 gap-[var(--spacing-system-xxs)] content-md:grid-cols-[180px_minmax(0,1fr)] content-md:gap-[var(--spacing-system-mf)]"
        >
          <dt className="text-ods-text-secondary text-h5">{row.label}</dt>
          <dd className="text-ods-text-secondary text-h4">{row.text}</dd>
        </div>
      ))}
    </dl>
  );
}

/** The answers sit as wide as three short words need from the content's md step, never stretched across the column. */
const OPTIONS_WIDTH_CLASS = 'w-full content-md:max-w-[400px]';

/** The "Does this affect you?" questions, as Yes / No / Not sure, and the verdict they give, in large type. */
export function StoryQuestions({
  story,
  answers,
  onAnswer,
  verdict,
}: {
  story: Pick<SecurityStory, 'questions' | 'verdicts' | 'whoAffected' | 'notAffected' | 'whyHere'>;
  answers: Partial<Record<string, SecurityStoryAnswer>>;
  onAnswer: (questionId: string, answer: SecurityStoryAnswer) => void;
  verdict: SecurityStoryVerdict | null;
}) {
  // The options sit in a row from the content's md step, stacked below it, so "Not sure" never truncates.
  const orientation = useContentMdUp() === false ? 'vertical' : 'horizontal';
  if (useLoadingScope()) {
    return (
      <div className="flex flex-col gap-[var(--spacing-system-mf)]">
        <TextLineSkeleton type="h3" className="w-3/4" />
        <div className={OPTIONS_WIDTH_CLASS}>
          <RadioGroupBlock orientation={orientation} variant="grouped" options={[]} loading />
        </div>
        <TextLineSkeleton type="h6" className="w-2/3" />
        <TextLineSkeleton type="h6" className="w-1/3" />
      </div>
    );
  }
  const visible = visibleSecurityStoryQuestions(story.questions, answers);
  const options = SECURITY_STORY_ANSWERS.map(a => ({ value: a, label: SECURITY_STORY_ANSWER_LABELS[a] }));
  return (
    <div className="flex flex-col gap-[var(--spacing-system-mf)]">
      {visible.map(q => (
        <fieldset key={q.id} className="flex flex-col gap-[var(--spacing-system-xsf)]">
          <legend className="pb-[var(--spacing-system-xsf)] text-ods-text-primary text-h3">{q.question}</legend>
          <div className={OPTIONS_WIDTH_CLASS}>
            <RadioGroupBlock
              aria-label={q.question}
              orientation={orientation}
              variant="grouped"
              value={answers[q.id] ?? ''}
              onValueChange={value => onAnswer(q.id, value as SecurityStoryAnswer)}
              options={options}
            />
          </div>
          <p className={SECURITY_STORY_SECONDARY_CLASS}>How to find out: {q.howToFind}</p>
        </fieldset>
      ))}
      {/* The live region is always mounted (so the answer is announced) and takes no room until there is a verdict:
          before an answer the check is followed by the page's one section gap, never a reserved blank band. */}
      <p
        role="status"
        aria-live="polite"
        className={cn(
          verdict ? 'text-h2' : 'sr-only',
          verdict?.notAffected && 'text-ods-success',
          verdict && !verdict.notAffected && 'text-ods-error',
        )}
      >
        {verdict?.text}
      </p>
      <StoryAffected story={story} verdict={verdict} unsure={visible.some(q => answers[q.id] === 'not_sure')} />
    </div>
  );
}

/** The figure tiles every story's cost grid draws, in order. */
const IMPACT_TILE_LABELS = ['Money', 'Time', 'Customers and law'] as const;
const IMPACT_GRID_CLASS = 'grid grid-cols-1 gap-[var(--spacing-system-mf)] content-md:grid-cols-3';

/**
 * "What it could cost a company like yours": first what THIS story puts at risk (the story's own fact), then the industry
 * averages as context under their own caption (the figure tiles, one anatomy: label, figure, what it counts, its
 * study), the note, and the honesty line. When the story states no money figure of its
 * own, the reader picks their revenue (the lib's filter pills, the one selected-pill style) and the money tile follows.
 */
export function StoryImpact({ impact }: { impact: SecurityStory['impact'] }) {
  const [bandKey, setBandKey] = useState<string | null>(null);
  if (useLoadingScope()) {
    return (
      <div className="flex flex-col gap-[var(--spacing-system-mf)]">
        <ContentCardFrame
          as="div"
          className="flex flex-col gap-[var(--spacing-system-xxs)] p-[var(--spacing-system-mf)]"
        >
          <span className="text-ods-text-secondary text-h5">What this puts at risk</span>
          <TextLineSkeleton type="h3" className="w-3/4" />
        </ContentCardFrame>
        <span className="pt-[var(--spacing-system-xsf)] text-ods-text-secondary text-h5">
          If it goes wrong: typical figures for a company your size
        </span>
        <div className={IMPACT_GRID_CLASS}>
          {IMPACT_TILE_LABELS.map(label => (
            <SecurityStoryFigureTile key={label} caption={label} loading />
          ))}
        </div>
        <TextLineSkeleton type="h6" className="w-full" />
      </div>
    );
  }
  const band = impact.revenueBands.find(b => b.key === bandKey) ?? impact.revenueBands[0] ?? null;
  const money = impact.money ?? band?.figure ?? null;
  const tiles = [
    { label: IMPACT_TILE_LABELS[0], figure: money },
    { label: IMPACT_TILE_LABELS[1], figure: impact.time },
    { label: IMPACT_TILE_LABELS[2], figure: impact.law },
  ].filter(tile => !!tile.figure);
  return (
    <div className="flex flex-col gap-[var(--spacing-system-mf)]">
      {/* The story's own fact first; the industry averages below it are context, never this attack's price. */}
      {impact.data && (
        <ContentCardFrame
          as="div"
          className="flex flex-col gap-[var(--spacing-system-xxs)] p-[var(--spacing-system-mf)]"
        >
          <span className="text-ods-text-secondary text-h5">What this puts at risk</span>
          <p className="text-ods-text-primary text-h3">{impact.data.value}</p>
        </ContentCardFrame>
      )}
      {tiles.length > 0 && (
        <span className="pt-[var(--spacing-system-xsf)] text-ods-text-secondary text-h5">
          If it goes wrong: typical figures for a company your size
        </span>
      )}
      {!impact.money && impact.revenueBands.length > 1 && (
        <div
          className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)]"
          role="group"
          aria-label="Your company's revenue"
        >
          <span className={SECURITY_STORY_SECONDARY_CLASS}>Your company&apos;s revenue:</span>
          {impact.revenueBands.map(b => (
            <FilterPill
              key={b.key}
              size="small"
              label={b.label}
              selected={band?.key === b.key}
              onClick={() => setBandKey(b.key)}
            />
          ))}
        </div>
      )}
      {tiles.length > 0 && (
        <div className={IMPACT_GRID_CLASS}>
          {tiles.map(tile => (
            <SecurityStoryFigureTile key={tile.label} caption={tile.label} figure={tile.figure} />
          ))}
        </div>
      )}
      {impact.note && (
        <SecurityStoryFigureTile
          size="lead"
          figure={impact.note}
          className="border-t border-ods-border pt-[var(--spacing-system-mf)]"
        />
      )}
      <p className={SECURITY_STORY_SECONDARY_CLASS}>
        From insurance claims and industry studies, not a quote for your company. Big-company averages are left out.
      </p>
    </div>
  );
}

/** "What to do": numbered steps, each with who does it. Loading and loaded are the same rows. */
export function StorySteps({ steps }: { steps: SecurityStory['steps'] }) {
  const loading = useLoadingScope();
  const rows: (SecurityStory['steps'][number] | undefined)[] = loading
    ? Array.from({ length: STORY_STEPS_SKELETON_COUNT }, () => undefined)
    : steps;
  return (
    <ol className="flex flex-col">
      {rows.map((step, i) => (
        <li
          key={step ? `${i}-${step.action}` : i}
          data-loading-item
          className="flex items-start gap-[var(--spacing-system-sf)] border-b border-ods-border py-[var(--spacing-system-mf)] last:border-b-0"
        >
          <StepNumber number={i + 1} />
          <div className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xxs)]">
            {step ? (
              <>
                <span className={BODY_CLASS}>{step.action}</span>
                <span className={SECURITY_STORY_SECONDARY_CLASS}>{step.who}</span>
              </>
            ) : (
              <>
                <TextLinesByBreakpointSkeleton type="h4" lines={{ phone: 2, md: 1, lg: 1 }} />
                <TextLineSkeleton type="h6" className="w-1/2" />
              </>
            )}
          </div>
        </li>
      ))}
    </ol>
  );
}

/**
 * "What Mingo will do": the prompt and its steps (the ones that wait for an OK marked), an example run as the result
 * block it is, and where else the same prompt runs (`mcpLine`, the host's words).
 */
export function StoryMingo({ script, mcpLine }: { script: SecurityStory['script']; mcpLine?: string }) {
  if (!script) return null;
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      <SecurityStoryScriptSteps script={script} showName />
      {script.example && (
        <div className="flex flex-col gap-[var(--spacing-system-xxs)]">
          <span className="text-ods-text-secondary text-h5">Example run</span>
          <pre className="whitespace-pre-wrap break-words rounded-md bg-ods-bg-base p-[var(--spacing-system-mf)] text-ods-text-primary text-code">
            {script.example.replace(/ - /g, '\n- ')}
          </pre>
        </div>
      )}
      <p className={SECURITY_STORY_SECONDARY_CLASS}>
        Nothing changes until you approve the steps that wait for your OK. The same prompt runs as /{script.name} in
        Mingo
        {mcpLine ? `, ${mcpLine}` : ''}.
      </p>
    </div>
  );
}

/** One message ready to send, with its copy button in its head. */
function StoryMessage({ title, body }: { title: string; body: string }) {
  const { copy, copied } = useCopyToClipboard({ successDescription: 'Paste it into your email or chat.' });
  return (
    <div className={ROW_CLASS}>
      <div className="flex items-center justify-between gap-[var(--spacing-system-sf)]">
        <h3 className="text-ods-text-primary text-h3">{title}</h3>
        <Button size="small" variant="outline" onClick={() => copy(body)}>
          {copied ? 'Copied' : 'Copy'}
        </Button>
      </div>
      <p className="whitespace-pre-line text-ods-text-secondary text-h4">{body}</p>
    </div>
  );
}

/** "Messages ready to send", by audience, one under the other; `{link}` in a body is the story's address. */
export function StoryMessages({ story }: { story: Pick<SecurityStory, 'messages' | 'url'> }) {
  return (
    <div className="flex flex-col">
      {story.messages.map(m => (
        <StoryMessage
          key={m.audience}
          title={SECURITY_STORY_MESSAGE_AUDIENCE_LABELS[m.audience]}
          body={fillStoryLink(m.body, story.url)}
        />
      ))}
    </div>
  );
}

function NamedLink({ name, url }: { name: string; url: string | null }) {
  return url ? (
    <Link className={INLINE_LINK_CLASS} href={url}>
      {name}
    </Link>
  ) : (
    <>{name}</>
  );
}

/** "Related software": the software the story is about, its open-source alternatives, and the margin report. */
export function StorySoftware({
  software,
  marginReportHref,
}: {
  software: SecurityStory['software'];
  marginReportHref?: string;
}) {
  return (
    <div className="flex flex-col">
      {software.map(s => (
        <div key={`${s.vendorId ?? s.name}`} className={ROW_CLASS}>
          <h3 className="text-ods-text-primary text-h3">
            <NamedLink name={s.name} url={s.url} />
          </h3>
          {s.alternatives.length > 0 ? (
            <p className="text-ods-text-secondary text-h4">
              Open-source {s.alternatives.length > 1 ? 'alternatives' : 'alternative'}:{' '}
              {s.alternatives.map((a, i) => (
                <span key={a.name}>
                  {i > 0 && ', '}
                  <NamedLink name={a.name} url={a.url} />
                </span>
              ))}
              . Most companies do not switch over one incident; if you are reviewing this software anyway, the margin
              report shows what switching would save.
            </p>
          ) : (
            <p className="text-ods-text-secondary text-h4">No open-source alternative is listed yet.</p>
          )}
          {marginReportHref && (
            <Link className={cn(INLINE_LINK_CLASS, 'text-h6')} href={marginReportHref}>
              Open the margin report
            </Link>
          )}
        </div>
      ))}
    </div>
  );
}

/** "Open-source tools that can help". */
export function StoryHelps({ helps }: { helps: SecurityStory['helps'] }) {
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      <p className="text-ods-text-secondary text-h4">
        Free tools from our software directory that make this easier to fix or to spot next time. Optional: the steps
        work without them.
      </p>
      <div className="flex flex-col">
        {helps.map(h => (
          <div key={h.name} className={ROW_CLASS}>
            <h3 className="text-ods-text-primary text-h3">
              <NamedLink name={h.name} url={h.url} />
            </h3>
            <p className="text-ods-text-secondary text-h4">{h.why}</p>
            {h.what && <p className={SECURITY_STORY_SECONDARY_CLASS}>{h.what}</p>}
          </div>
        ))}
      </div>
    </div>
  );
}

/** "What people are saying": the posts, the links shared, and why the story is here. */
export function StoryEvidence({ story }: { story: SecurityStory }) {
  if (useLoadingScope()) {
    return (
      <div className="flex flex-col gap-[var(--spacing-system-sf)]">
        {Array.from({ length: STORY_EVIDENCE_SKELETON_COUNT }, (_, i) => (
          <SecurityStoryEvidenceCard key={i} loading />
        ))}
      </div>
    );
  }
  const posts = story.evidence.filter(e => e.kind !== 'link');
  const links = story.evidence.filter(e => e.kind === 'link');
  const checked = storyDate(story.checkedAt);
  return (
    <div className="flex flex-col gap-[var(--spacing-system-lf)]">
      <p className="text-ods-text-secondary text-h4">
        The posts and reports this story is built on. Each opens where it was published.
      </p>
      <div className="flex flex-col gap-[var(--spacing-system-sf)]">
        {posts.map(p => (
          <SecurityStoryEvidenceCard key={p.position} id={evidenceAnchorId(p.position)} item={p} />
        ))}
      </div>
      {links.length > 0 && (
        <div className="flex flex-col gap-[var(--spacing-system-xsf)]">
          <h3 className="text-ods-text-primary text-h3">Links shared</h3>
          {links.map(l => (
            <Link
              key={l.position}
              id={evidenceAnchorId(l.position)}
              tabIndex={-1}
              href={l.url}
              target="_blank"
              rel="noopener noreferrer"
              className={cn(
                CONTENT_CARD_FRAME_CLASS,
                'flex items-center gap-[var(--spacing-system-sf)] p-[var(--spacing-system-mf)]',
              )}
            >
              <SquareAvatar
                variant="round"
                size="sm"
                src={l.avatarUrl ?? undefined}
                fallback={l.publisher ?? evidenceHost(l.url)}
                fit="contain"
                padded
                alt=""
              />
              <span className="flex min-w-0 flex-1 flex-col">
                <b className={BODY_CLASS}>{l.title ?? evidenceHost(l.url)}</b>
                <span className={SECURITY_STORY_SECONDARY_CLASS}>
                  {[l.publisher, storyDate(l.publishedAt), evidenceHost(l.url)].filter(Boolean).join(' · ')}
                </span>
              </span>
              <span className={cn(SECURITY_STORY_SECONDARY_CLASS, 'whitespace-nowrap')}>Source {l.position}</span>
            </Link>
          ))}
        </div>
      )}
      <div className="flex flex-col gap-[var(--spacing-system-sf)]">
        <h3 className="text-ods-text-primary text-h3">Why it is here</h3>
        {story.officialEvidence && (
          <p className={BODY_CLASS}>
            <b>Official evidence:</b>{' '}
            <Link
              className={INLINE_LINK_CLASS}
              href={story.officialEvidence.url}
              target="_blank"
              rel="noopener noreferrer"
            >
              {story.officialEvidence.label}
            </Link>
            {story.officialEvidence.date ? `, ${storyDate(story.officialEvidence.date)}` : ''}.
          </p>
        )}
        <div className="grid grid-cols-2 gap-[var(--spacing-system-sf)] content-md:grid-cols-4">
          <DashboardInfoCard value={String(story.stats.voices)} caption="accounts on X covering it" />
          <DashboardInfoCard value={`${story.stats.outlets}+`} caption="outlets and security firms" />
          <DashboardInfoCard
            value={story.trend ? SECURITY_STORY_TREND_LABELS[story.trend] : 'New'}
            caption="reports this month against last month"
          />
          <DashboardInfoCard value={checked ?? 'Not yet'} caption="last rechecked" />
        </div>
      </div>
    </div>
  );
}

/** "Details for your IT person": the technical facts and the CVE ids. */
export function StoryItDetails({ story }: { story: Pick<SecurityStory, 'itDetails' | 'cveIds'> }) {
  const rows = [
    ...(story.cveIds.length > 0 ? [{ label: 'Official names', value: story.cveIds.join(', '), code: true }] : []),
    ...story.itDetails.map(d => ({ label: d.label, value: d.value, code: false })),
  ];
  return (
    <dl className="flex flex-col">
      {rows.map(r => (
        <div
          key={r.label}
          className="grid grid-cols-1 gap-[var(--spacing-system-xxs)] border-b border-ods-border py-[var(--spacing-system-sf)] last:border-b-0 content-md:grid-cols-[minmax(0,1fr)_minmax(0,2fr)] content-md:gap-[var(--spacing-system-sf)]"
        >
          <dt className="font-bold text-ods-text-primary text-h6">{r.label}</dt>
          <dd className={cn('text-ods-text-secondary', r.code ? 'text-code' : 'text-h6')}>{r.value}</dd>
        </div>
      ))}
    </dl>
  );
}

/** How the story was made and what changed since it was published. */
export function StoryHistory({ story }: { story: Pick<SecurityStory, 'changes' | 'checkedBy'> }) {
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      {story.checkedBy && <p className="text-ods-text-secondary text-h4">{story.checkedBy}</p>}
      {story.changes.length > 0 && (
        <ul className="flex flex-col">
          {story.changes.map(c => (
            <li
              key={`${c.date}-${c.note}`}
              className="flex flex-col gap-[var(--spacing-system-xxs)] border-b border-ods-border py-[var(--spacing-system-sf)] last:border-b-0"
            >
              <span className={SECURITY_STORY_SECONDARY_CLASS}>{storyDate(c.date)}</span>
              <span className={BODY_CLASS}>{c.note}</span>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
