'use client';

/**
 * `<SecurityStoriesListPage>`: the full Latest page of security stories, the page chrome (`PageShell` + `PageLayout`)
 * around the levels above the page (`PageTrail`), the page's heading (`SectionHeading`, whose intro wraps on every width) and the
 * self-contained `<SecurityStoriesView>`. Hosts configure the api route and an optional SSR
 * first page; a card opens the address the server answers for its story. A host with its own page chrome
 * composes `<SecurityStoriesView>` directly.
 */

import type { ReactNode } from 'react';
import type { SecurityStoryListResponse } from '../../types/security-story';
import { SharedPageFaq } from '../faq/faq-section';
import { PageShell } from '../layout/article-detail-layout';
import { SectionHeading } from '../layout/page-heading';
import { PageLayout } from '../layout/page-layout';
import { PageTrail } from '../layout/page-trail';
import type { PageBreadcrumbParent } from '../navigation/page-breadcrumbs';
import { SecurityStoriesView } from '../shared/security-story';

export const SECURITY_STORIES_LIST_TITLE = 'Latest in software security';
export const SECURITY_STORIES_LIST_SUBTITLE =
  'Only problems that affect businesses, ranked by how soon you should act. We skip the thousands of technical notices that never matter to you.';

export interface SecurityStoriesListPageProps {
  /** GET list endpoint. Default `/api/stories`. */
  storiesEndpoint?: string;
  /** Optional SSR hydrate for the first page. */
  initialData?: SecurityStoryListResponse;
  /** The levels above the page, outermost first (`Home`): where it sits. In an app shell its header draws them. Omitted: no trail. */
  breadcrumbs?: readonly PageBreadcrumbParent[];
  title?: string;
  subtitle?: string;
  /** Optional slot rendered below the list, inside the page chrome. */
  belowContent?: ReactNode;
  /** Render the standalone `<PageShell>`. Default true. Pass false when the host's layout already is the page. */
  shell?: boolean;
}

export function SecurityStoriesListPage({
  storiesEndpoint,
  initialData,
  breadcrumbs,
  title = SECURITY_STORIES_LIST_TITLE,
  subtitle = SECURITY_STORIES_LIST_SUBTITLE,
  belowContent,
  shell = true,
}: SecurityStoriesListPageProps) {
  const page = (
    <PageLayout>
      <div className="flex flex-col gap-[var(--spacing-system-l)]">
        {breadcrumbs && <PageTrail parents={breadcrumbs} current={title} />}
        <SectionHeading level="page" title={title} intro={subtitle} />
        <SecurityStoriesView endpoint={storiesEndpoint} initialData={initialData} />
        {belowContent}
      </div>
      <SharedPageFaq />
    </PageLayout>
  );
  return shell ? <PageShell>{page}</PageShell> : <div className="page-shell-content">{page}</div>;
}
