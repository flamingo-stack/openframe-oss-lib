'use client';

/**
 * The sections of an OpenSec story page, each driven only by its `SecurityStory` data. Every section that shows read
 * data switches itself on the page's loading scope (its heading is static copy, drawn for real; its body is a skeleton
 * of its usual size). A section a story may not have is left out while loading and marked `data-loading-optional`.
 */

import { type MouseEvent, type ReactNode, useState } from 'react';

import Link from '../../../embed-shims/next-link';
import {
  SECURITY_STORY_ANSWER_LABELS,
  SECURITY_STORY_ANSWERS,
  SECURITY_STORY_MESSAGE_AUDIENCE_LABELS,
  SECURITY_STORY_POST_ROLE_LABELS,
  SECURITY_STORY_TREND_LABELS,
  type SecurityStory,
  type SecurityStoryAnswer,
  type SecurityStoryEvidence,
  type SecurityStoryFigure,
  type SecurityStoryVerdict,
  visibleSecurityStoryQuestions,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { XLogoIcon } from '../../icons-v2-generated/brand-logos/x-logo-icon';
import { TextLineSkeleton, UnifiedSkeleton } from '../../loading/unified-skeleton';
import { Button } from '../../ui/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { RadioGroupBlock } from '../../ui/radio-group';
import { SquareAvatar } from '../../ui/square-avatar';
import { Tag } from '../../ui/tag';
import { storyDate } from './security-story-display';
import { fillStoryLink } from './security-story-links';
import { SecurityStoryScriptSteps } from './security-story-script';

const CARD_CLASS = 'rounded-md border border-ods-border bg-ods-card p-[var(--spacing-system-lf)]';
const LINK_CLASS = 'text-ods-text-primary underline underline-offset-4 hover:text-ods-accent';
const MUTED_CLASS = 'text-ods-text-muted text-h6';
const BODY_CLASS = 'text-ods-text-primary text-h4';
/** A story's typical steps and posts, drawn while it is read. */
const STORY_STEPS_SKELETON_COUNT = 4;
const STORY_EVIDENCE_SKELETON_COUNT = 3;
const GRID_2_CLASS = 'grid grid-cols-1 gap-[var(--spacing-system-mf)] content-md:grid-cols-2';

/** The id of an evidence card, which a highlight's `[n]` scrolls to. */
export function evidenceAnchorId(position: number): string {
  return `story-evidence-${position}`;
}

/** Scroll to an evidence card and move focus there (the prototype's `[n]` refs). */
export function scrollToEvidence(e: MouseEvent<HTMLAnchorElement>, position: number) {
  const target = typeof document !== 'undefined' ? document.getElementById(evidenceAnchorId(position)) : null;
  if (!target) return;
  e.preventDefault();
  target.scrollIntoView({ behavior: 'smooth', block: 'center' });
  target.focus({ preventScroll: true });
}

/** One section of the page: a hairline above, a heading, its body. */
export function StorySection({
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
      className="flex flex-col gap-[var(--spacing-system-mf)] border-t border-ods-border pt-[var(--spacing-system-lf)]"
    >
      <h2 className="text-ods-text-primary text-h2">{title}</h2>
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

/** Who is and is not affected. */
export function StoryAffectedBox({ story }: { story: Pick<SecurityStory, 'whoAffected' | 'notAffected'> }) {
  if (useLoadingScope()) {
    return (
      <div className={CARD_CLASS}>
        <TextLineSkeleton type="h4" lines={2} className="w-full" />
      </div>
    );
  }
  if (!story.whoAffected && !story.notAffected) return null;
  return (
    <div className={cn(CARD_CLASS, 'flex flex-col gap-[var(--spacing-system-xsf)]')}>
      {story.whoAffected && (
        <p className={BODY_CLASS}>
          <b>Affects:</b> {story.whoAffected}
        </p>
      )}
      {story.notAffected && (
        <p className={BODY_CLASS}>
          <b>Not affected:</b> {story.notAffected}
        </p>
      )}
    </div>
  );
}

const VERDICT_PENDING = 'Answer the questions above to see whether this affects you.';

/** The "Does this affect you?" questions, as Yes / No / Not sure, and the verdict they give. */
export function StoryQuestions({
  story,
  answers,
  onAnswer,
  verdict,
}: {
  story: Pick<SecurityStory, 'questions' | 'verdicts'>;
  answers: Partial<Record<string, SecurityStoryAnswer>>;
  onAnswer: (questionId: string, answer: SecurityStoryAnswer) => void;
  verdict: SecurityStoryVerdict | null;
}) {
  if (useLoadingScope()) {
    return (
      <div className="flex flex-col gap-[var(--spacing-system-mf)]">
        <TextLineSkeleton type="h4" className="w-3/4" />
        <RadioGroupBlock orientation="horizontal" variant="grouped" options={[]} loading />
        <TextLineSkeleton type="h6" className="w-2/3" />
        <div className={CARD_CLASS}>
          <TextLineSkeleton type="h4" className="w-1/2" />
        </div>
      </div>
    );
  }
  const visible = visibleSecurityStoryQuestions(story.questions, answers);
  const options = SECURITY_STORY_ANSWERS.map(a => ({ value: a, label: SECURITY_STORY_ANSWER_LABELS[a] }));
  return (
    <div className="flex flex-col gap-[var(--spacing-system-mf)]">
      {visible.map(q => (
        <fieldset
          key={q.id}
          className="flex flex-col gap-[var(--spacing-system-xsf)] border-b border-ods-border pb-[var(--spacing-system-mf)]"
        >
          <legend className="pb-[var(--spacing-system-xsf)] text-ods-text-primary text-h3">{q.question}</legend>
          <RadioGroupBlock
            aria-label={q.question}
            orientation="horizontal"
            variant="grouped"
            value={answers[q.id] ?? ''}
            onValueChange={value => onAnswer(q.id, value as SecurityStoryAnswer)}
            options={options}
          />
          <p className={MUTED_CLASS}>How to find out: {q.howToFind}</p>
        </fieldset>
      ))}
      <div
        role="status"
        aria-live="polite"
        className={cn(
          'rounded-md border p-[var(--spacing-system-mf)] text-h4',
          verdict === null && 'border-ods-border bg-ods-card text-ods-text-secondary',
          verdict?.notAffected && 'border-ods-success bg-ods-success-secondary text-ods-text-primary',
          verdict && !verdict.notAffected && 'border-ods-error bg-ods-error-secondary text-ods-text-primary',
        )}
      >
        {verdict ? verdict.text : VERDICT_PENDING}
      </div>
    </div>
  );
}

function StudyLink({ figure }: { figure: SecurityStoryFigure }) {
  if (!figure.study) return <span className={MUTED_CLASS}>From the story</span>;
  return (
    <Link
      className={cn(MUTED_CLASS, 'underline underline-offset-4 hover:text-ods-text-primary')}
      href={figure.study.url}
      target="_blank"
      rel="noopener noreferrer"
    >
      {figure.study.name}
    </Link>
  );
}

function ImpactTile({
  label,
  value,
  caption,
  figure,
}: {
  label: string;
  value: string;
  caption: string;
  figure?: SecurityStoryFigure;
}) {
  return (
    <div className={cn(CARD_CLASS, 'flex flex-col gap-[var(--spacing-system-xxs)]')}>
      <span className={MUTED_CLASS}>{label}</span>
      <b className="text-ods-text-primary text-h3">{value}</b>
      <span className="text-ods-text-secondary text-h6">{caption}</span>
      {figure && <StudyLink figure={figure} />}
    </div>
  );
}

const IMPACT_TILE_LABELS = ['Money', 'Time', 'Data at risk', 'Customers and law'] as const;

/** "What it could cost a company like yours": a revenue band picker, four tiles, a note, the honesty line. */
export function StoryImpact({ impact }: { impact: SecurityStory['impact'] }) {
  const [bandKey, setBandKey] = useState<string | null>(null);
  if (useLoadingScope()) {
    return (
      <div className="flex flex-col gap-[var(--spacing-system-mf)]">
        <div className="flex flex-wrap gap-[var(--spacing-system-xsf)]">
          <UnifiedSkeleton className="h-8 w-40 rounded" />
          <UnifiedSkeleton className="h-8 w-40 rounded" />
        </div>
        <div className={GRID_2_CLASS}>
          {IMPACT_TILE_LABELS.map(label => (
            <div key={label} className={cn(CARD_CLASS, 'flex flex-col gap-[var(--spacing-system-xxs)]')}>
              <span className={MUTED_CLASS}>{label}</span>
              <TextLineSkeleton type="h3" className="w-1/2" />
              <TextLineSkeleton type="h6" lines={2} className="w-full" />
            </div>
          ))}
        </div>
      </div>
    );
  }
  const band = impact.revenueBands.find(b => b.key === bandKey) ?? impact.revenueBands[0] ?? null;
  const money = impact.money ?? band?.figure ?? null;
  return (
    <div className="flex flex-col gap-[var(--spacing-system-mf)]">
      {impact.revenueBands.length > 0 && (
        <div
          className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)]"
          role="group"
          aria-label="Your company's revenue"
        >
          <span className={MUTED_CLASS}>Your company&apos;s revenue:</span>
          {impact.revenueBands.map(b => (
            <Button
              key={b.key}
              size="small"
              variant={band?.key === b.key ? 'inverted' : 'outline'}
              aria-pressed={band?.key === b.key}
              onClick={() => setBandKey(b.key)}
            >
              {b.label}
            </Button>
          ))}
        </div>
      )}
      <div className={GRID_2_CLASS}>
        {money && (
          <div className={cn(CARD_CLASS, 'flex flex-col gap-[var(--spacing-system-xxs)]')}>
            <span className={MUTED_CLASS}>Money</span>
            <b className="text-ods-text-primary text-h3">{money.value}</b>
            <span className="text-ods-text-secondary text-h6">{money.label}</span>
            {impact.money && band && (
              <span className={MUTED_CLASS}>Any incident at your size: {band.figure.value} on average</span>
            )}
            <StudyLink figure={money} />
          </div>
        )}
        {impact.time && (
          <ImpactTile label="Time" value={impact.time.value} caption={impact.time.label} figure={impact.time} />
        )}
        {impact.data && <ImpactTile label="Data at risk" value={impact.data.value} caption={impact.data.label} />}
        {impact.law && (
          <ImpactTile
            label="Customers and law"
            value={impact.law.value}
            caption={impact.law.label}
            figure={impact.law}
          />
        )}
      </div>
      {impact.note && (
        <p className="text-ods-text-secondary text-h4">
          <b className="text-ods-text-primary">{impact.note.value}</b> {impact.note.label}
          {impact.note.study && (
            <>
              {' ('}
              <StudyLink figure={impact.note} />)
            </>
          )}
          .
        </p>
      )}
      <p className={MUTED_CLASS}>
        Typical figures from insurance claims and industry studies, not a quote for your company. Big-company averages
        are left out because they overstate the cost for a business your size.
      </p>
    </div>
  );
}

/** "What to do": numbered steps, each with who does it. */
export function StorySteps({ steps }: { steps: SecurityStory['steps'] }) {
  if (useLoadingScope()) {
    return (
      <ol className="flex flex-col">
        {Array.from({ length: STORY_STEPS_SKELETON_COUNT }, (_, i) => (
          <li
            key={i}
            data-loading-item
            className="grid grid-cols-[40px_minmax(0,1fr)] gap-[var(--spacing-system-sf)] border-b border-ods-border py-[var(--spacing-system-sf)]"
          >
            <span className="text-ods-accent text-h3">{i + 1}</span>
            <div className="flex flex-col gap-[var(--spacing-system-xxs)]">
              <TextLineSkeleton type="h4" className="w-2/3" />
              <TextLineSkeleton type="h6" className="w-1/2" />
            </div>
          </li>
        ))}
      </ol>
    );
  }
  return (
    <ol className="flex flex-col">
      {steps.map((step, i) => (
        <li
          key={`${i}-${step.action}`}
          data-loading-item
          className="grid grid-cols-[40px_minmax(0,1fr)] gap-[var(--spacing-system-sf)] border-b border-ods-border py-[var(--spacing-system-sf)]"
        >
          <span className="text-ods-accent text-h3">{i + 1}</span>
          <div className="flex flex-col gap-[var(--spacing-system-xxs)]">
            <b className={BODY_CLASS}>{step.action}</b>
            <span className={MUTED_CLASS}>{step.who}</span>
          </div>
        </li>
      ))}
    </ol>
  );
}

/** "What Mingo will do": the prompt, its steps (the ones that wait for an OK marked), an example, the Fix button. */
export function StoryMingo({ script, fixButton }: { script: SecurityStory['script']; fixButton: ReactNode }) {
  if (!script) return null;
  return (
    <div className={cn(CARD_CLASS, 'flex flex-col gap-[var(--spacing-system-sf)]')}>
      <SecurityStoryScriptSteps script={script} />
      {script.example && <p className="text-ods-text-secondary text-h4">Example: {script.example}</p>}
      <p className={MUTED_CLASS}>
        Nothing changes until you approve the steps that wait for your OK. The same prompt runs from the Fix button, as
        /{script.name} in Mingo, and in your AI tool through OpenSec&apos;s MCP server.
      </p>
      <div>{fixButton}</div>
    </div>
  );
}

/** "Messages ready to send", by audience; `{link}` in a body is the story's address. */
export function StoryMessages({ story }: { story: Pick<SecurityStory, 'messages' | 'url'> }) {
  return (
    <div className={GRID_2_CLASS}>
      {story.messages.map(m => (
        <div key={m.audience} className={cn(CARD_CLASS, 'flex flex-col gap-[var(--spacing-system-xsf)]')}>
          <h3 className="text-ods-text-primary text-h3">{SECURITY_STORY_MESSAGE_AUDIENCE_LABELS[m.audience]}</h3>
          <p className="whitespace-pre-line text-ods-text-secondary text-h4">{fillStoryLink(m.body, story.url)}</p>
        </div>
      ))}
    </div>
  );
}

function NamedLink({ name, url }: { name: string; url: string | null }) {
  return url ? (
    <Link className={LINK_CLASS} href={url}>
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
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      {software.map(s => (
        <div
          key={`${s.vendorId ?? s.name}`}
          className={cn(CARD_CLASS, 'flex flex-col gap-[var(--spacing-system-xsf)]')}
        >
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
            <Link className={LINK_CLASS} href={marginReportHref}>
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
        above work without them.
      </p>
      <div className={GRID_2_CLASS}>
        {helps.map(h => (
          <div key={h.name} className={cn(CARD_CLASS, 'flex flex-col gap-[var(--spacing-system-xsf)]')}>
            <h3 className="text-ods-text-primary text-h3">
              <NamedLink name={h.name} url={h.url} />
            </h3>
            <p className="text-ods-text-secondary text-h4">{h.why}</p>
            {h.what && <p className={MUTED_CLASS}>{h.what}</p>}
          </div>
        ))}
      </div>
    </div>
  );
}

function hostOf(url: string): string {
  try {
    return new URL(url).hostname.replace(/^www\./, '');
  } catch {
    return url;
  }
}

/** One post or official entry, opening where it was published. Its id is what a highlight's `[n]` scrolls to. */
function EvidenceCard({ item }: { item: SecurityStoryEvidence }) {
  const who = item.authorName ?? item.publisher ?? hostOf(item.url);
  const date = storyDate(item.publishedAt);
  return (
    <Link
      id={evidenceAnchorId(item.position)}
      data-loading-item
      tabIndex={-1}
      href={item.url}
      target="_blank"
      rel="noopener noreferrer"
      className={cn(CARD_CLASS, 'flex flex-col gap-[var(--spacing-system-xsf)] hover:border-ods-border-hover')}
    >
      <div className="flex items-center gap-[var(--spacing-system-sf)]">
        <SquareAvatar variant="round" size="sm" src={item.avatarUrl ?? undefined} fallback={who} alt="" />
        <div className="flex min-w-0 flex-1 flex-col">
          <span className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)]">
            <b className={BODY_CLASS}>{who}</b>
            {item.role && <Tag size="compact" variant="outline" label={SECURITY_STORY_POST_ROLE_LABELS[item.role]} />}
          </span>
          <span className={MUTED_CLASS}>
            {[item.authorHandle ? `@${item.authorHandle}` : null, date].filter(Boolean).join(' · ')}
          </span>
        </div>
        <span className="flex items-center gap-[var(--spacing-system-xxs)] text-ods-text-secondary text-h6">
          <span className="rounded bg-ods-bg px-[var(--spacing-system-xs)] text-ods-text-primary">{item.position}</span>
          {item.kind === 'post' && <XLogoIcon size={14} color="var(--color-text-primary)" aria-hidden="true" />}
        </span>
      </div>
      {item.text && (
        <p className={BODY_CLASS}>
          {item.isSummary && <span className={MUTED_CLASS}>Summary of the post: </span>}
          {item.text}
        </p>
      )}
    </Link>
  );
}

/** "What people are saying": the posts, the links shared, and why the story is here. */
export function StoryEvidence({ story }: { story: SecurityStory }) {
  if (useLoadingScope()) {
    return (
      <div className="flex flex-col gap-[var(--spacing-system-sf)]">
        {Array.from({ length: STORY_EVIDENCE_SKELETON_COUNT }, (_, i) => (
          <div key={i} data-loading-item className={cn(CARD_CLASS, 'flex flex-col gap-[var(--spacing-system-xsf)]')}>
            <div className="flex items-center gap-[var(--spacing-system-sf)]">
              <SquareAvatar variant="round" size="sm" loading />
              <TextLineSkeleton type="h4" className="w-1/3" />
            </div>
            <TextLineSkeleton type="h4" lines={2} className="w-full" />
          </div>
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
          <EvidenceCard key={p.position} item={p} />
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
                CARD_CLASS,
                'flex items-center gap-[var(--spacing-system-sf)] hover:border-ods-border-hover',
              )}
            >
              <SquareAvatar
                variant="round"
                size="sm"
                src={l.avatarUrl ?? undefined}
                fallback={l.publisher ?? hostOf(l.url)}
                alt=""
              />
              <span className="flex min-w-0 flex-1 flex-col">
                <b className={BODY_CLASS}>{l.title ?? hostOf(l.url)}</b>
                <span className={MUTED_CLASS}>
                  {[l.publisher, storyDate(l.publishedAt), hostOf(l.url)].filter(Boolean).join(' · ')}
                </span>
              </span>
            </Link>
          ))}
        </div>
      )}
      <div className="flex flex-col gap-[var(--spacing-system-xsf)]">
        <h3 className="text-ods-text-primary text-h3">Why it is here</h3>
        {story.officialEvidence && (
          <p className={BODY_CLASS}>
            <b>Official evidence:</b>{' '}
            <Link className={LINK_CLASS} href={story.officialEvidence.url} target="_blank" rel="noopener noreferrer">
              {story.officialEvidence.label}
            </Link>
            {story.officialEvidence.date ? `, ${storyDate(story.officialEvidence.date)}` : ''}.
          </p>
        )}
        <div className="grid grid-cols-2 gap-[var(--spacing-system-sf)] content-md:grid-cols-4">
          <StatTile value={String(story.stats.voices)} label="accounts on X covering it" />
          <StatTile value={`${story.stats.outlets}+`} label="outlets and security firms" />
          <StatTile
            value={story.trend ? SECURITY_STORY_TREND_LABELS[story.trend] : 'New'}
            label="new reports this month vs last"
          />
          <StatTile value={checked ?? 'Not yet'} label="last rechecked" />
        </div>
      </div>
    </div>
  );
}

function StatTile({ value, label }: { value: string; label: string }) {
  return (
    <div className={cn(CARD_CLASS, 'flex flex-col gap-[var(--spacing-system-xxs)]')}>
      <b className="text-ods-text-primary text-h3">{value}</b>
      <span className="text-ods-text-secondary text-h6">{label}</span>
    </div>
  );
}

/** "Details for your IT person": the technical facts and the CVE ids, folded. */
export function StoryItDetails({ story }: { story: Pick<SecurityStory, 'itDetails' | 'cveIds'> }) {
  if (story.itDetails.length === 0 && story.cveIds.length === 0) return null;
  return (
    <details className="rounded-md border border-ods-border bg-ods-card">
      <summary className="cursor-pointer p-[var(--spacing-system-mf)] text-ods-text-primary text-h4">
        Details for your IT person
      </summary>
      <div className="px-[var(--spacing-system-mf)] pb-[var(--spacing-system-mf)]">
        <table className="w-full border-collapse text-ods-text-secondary text-h6">
          <tbody>
            {story.cveIds.length > 0 && (
              <tr className="border-t border-ods-border">
                <td className="w-1/3 py-[var(--spacing-system-xsf)] pr-[var(--spacing-system-sf)] align-top">
                  <b className="text-ods-text-primary">Official names</b>
                </td>
                <td className="py-[var(--spacing-system-xsf)] text-code">{story.cveIds.join(', ')}</td>
              </tr>
            )}
            {story.itDetails.map(d => (
              <tr key={d.label} className="border-t border-ods-border">
                <td className="w-1/3 py-[var(--spacing-system-xsf)] pr-[var(--spacing-system-sf)] align-top">
                  <b className="text-ods-text-primary">{d.label}</b>
                </td>
                <td className="py-[var(--spacing-system-xsf)]">{d.value}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </details>
  );
}
