'use client';

/**
 * The parts of a security story page, each driven only by its `SecurityStory` data. Every part that shows read data
 * switches itself on the page's loading scope (its heading is static copy, drawn for real; its body is a skeleton of
 * its usual size). A part a story may not have is left out while loading and marked `data-loading-optional`.
 *
 * The page's sections are the lib's `SectionHeading` over their body; the folded details are the lib's `Accordion`;
 * a figure is `SecurityStoryFigureTile`; a number of a step is `StepNumber`; a count is `DashboardInfoCard`.
 */

import type { ReactNode } from 'react';
import { useState } from 'react';

import Link from '../../../embed-shims/next-link';
import {
  INLINE_LINK_CLASS,
  SECURITY_STORY_AT_RISK_LABEL,
  SECURITY_STORY_IMPACT_LABELS,
  securityStoryMoneyFigure,
  type SecurityStory,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { ContentCardFrame } from '../../chat/entity-cards/content-card-frame';
import { SectionHeading } from '../../layout/page-heading';
import { TextLineSkeleton, TextLinesByBreakpointSkeleton } from '../../loading/unified-skeleton';
import { FilterPill } from '../../ui/filter-pill';
import { useLoadingScope } from '../../ui/loading-scope';
import { StepNumber } from '../../ui/numbered-step';
import { SECURITY_STORY_SECONDARY_CLASS, SecurityStoryFigureTile, storyDate } from './security-story-display';

const BODY_CLASS = 'text-ods-text-primary text-h4';
const ROW_CLASS =
  'flex flex-col gap-[var(--spacing-system-xsf)] border-b border-ods-border py-[var(--spacing-system-mf)] last:border-b-0';
/** A story's typical steps, drawn while it is read. */
const STORY_STEPS_SKELETON_COUNT = 4;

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

/** The figure tiles every story's cost grid draws, in order. */
const IMPACT_TILE_LABELS = [
  SECURITY_STORY_IMPACT_LABELS.money,
  SECURITY_STORY_IMPACT_LABELS.time,
  SECURITY_STORY_IMPACT_LABELS.law,
] as const;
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
          <span className="text-ods-text-secondary text-h5">{SECURITY_STORY_AT_RISK_LABEL}</span>
          <TextLineSkeleton type="h3" className="w-3/4" />
        </ContentCardFrame>
        <div className={IMPACT_GRID_CLASS}>
          {IMPACT_TILE_LABELS.map(label => (
            <SecurityStoryFigureTile key={label} caption={label} loading />
          ))}
        </div>
        <TextLineSkeleton type="h6" className="w-full" />
      </div>
    );
  }
  const money = securityStoryMoneyFigure(impact, bandKey);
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
          <span className="text-ods-text-secondary text-h5">{SECURITY_STORY_AT_RISK_LABEL}</span>
          <p className="text-ods-text-primary text-h3">{impact.data.value}</p>
        </ContentCardFrame>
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
              selected={(bandKey ?? impact.revenueBands[0]?.key) === b.key}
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

/** In "Related software", the open-source tools that can help. */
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
