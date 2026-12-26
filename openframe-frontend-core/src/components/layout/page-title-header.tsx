'use client';

import type { ReactNode } from 'react';

import type { TextLinesByBreakpoint } from '../loading/unified-skeleton';
import { PageBreadcrumbs, type PageBreadcrumbParent } from '../navigation/page-breadcrumbs';
import { useLoadingScope } from '../ui/loading-scope';
import { SectionHeading } from './page-heading';

/** The bar of a short title: most of a phone's line, a part of a wide one. */
const SHORT_TITLE_WIDTH = 'w-2/3 content-md:w-1/3';
/** A sentence that wraps once on a phone. */
const ONE_SENTENCE: TextLinesByBreakpoint = { phone: 2, md: 1, lg: 1 };

export interface PageTitleHeaderProps {
  /** The levels above the page, outermost first ("Home"). */
  parents: readonly PageBreadcrumbParent[];
  /** The page's name in the trail ("Contact"), often shorter than its title. */
  current: string;
  /** The page's title. It closes with the accent full stop, unless it ends in a mark of its own. */
  title: ReactNode;
  /** One line that says what the page is for. */
  line?: ReactNode;
  /** The page's name, title and line are still read (a person's page): bars in their places. */
  loading?: boolean;
  /** How many lines the title usually takes, per width, for its loading form. Default one short line. */
  titleLines?: TextLinesByBreakpoint;
  /** How many lines `line` usually takes, per width, for its loading form (`null`: the page has none). */
  lineLines?: TextLinesByBreakpoint | null;
  className?: string;
}

/**
 * THE top of a page that sits under others: where it is (`PageBreadcrumbs`, instead of a back link), its title (the
 * page's one `<h1>`) and one line on what it is for. The page keeps its own width and margins.
 */
export function PageTitleHeader({
  parents,
  current,
  title,
  line,
  loading: loadingProp,
  titleLines,
  lineLines = ONE_SENTENCE,
  className,
}: PageTitleHeaderProps) {
  const loading = useLoadingScope() || !!loadingProp;
  return (
    <header className={className}>
      <PageBreadcrumbs
        size="page"
        parents={parents}
        current={current}
        currentLoading={loading}
        className="mb-[var(--spacing-system-m)]"
      />
      <SectionHeading
        level="title"
        title={title}
        intro={line}
        loading={loading && { titleLines, titleWidth: SHORT_TITLE_WIDTH, intro: lineLines ?? undefined }}
      />
    </header>
  );
}
