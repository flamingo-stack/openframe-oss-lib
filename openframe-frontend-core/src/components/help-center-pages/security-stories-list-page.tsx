'use client';

/**
 * `<SecurityStoriesListPage>`: the full Latest page of security stories, the page chrome (`PageShell` + `PageLayout`)
 * around the common back control (`BackButton`), the page's heading (`SectionHeading`, whose intro wraps on every width) and the
 * self-contained `<SecurityStoriesView>`. Hosts configure the api route, the detail `basePath` and an optional SSR
 * first page; story → detail navigation flows through `runtime.composeContentUrl`. A host with its own page chrome
 * composes `<SecurityStoriesView>` directly.
 */

import type { ReactNode } from 'react';
import type { SecurityStoryListResponse } from '../../types/security-story';
import { PageShell } from '../layout/article-detail-layout';
import { BackButton } from '../layout/back-button';
import { SectionHeading } from '../layout/page-heading';
import { PageLayout } from '../layout/page-layout';
import { SecurityStoriesView } from '../shared/security-story';

export const SECURITY_STORIES_LIST_TITLE = 'Latest in software security';
export const SECURITY_STORIES_LIST_SUBTITLE =
  'Only problems that affect businesses, ranked by how soon you should act. We skip the thousands of technical notices that never matter to you.';

export interface SecurityStoriesListPageProps {
  /** GET list endpoint. Default `/api/stories`. */
  storiesEndpoint?: string;
  /** The path of the records' pages, for a row the server answers with no address. Default `/stories`. */
  basePath?: string;
  /** Optional SSR hydrate for the first page. */
  initialData?: SecurityStoryListResponse;
  /** Back-button config. Default: none (the list is a top-level page). */
  backButton?: { label?: string; href?: string };
  title?: string;
  subtitle?: string;
  /** Optional slot rendered below the list, inside the page chrome. */
  belowContent?: ReactNode;
  /** Render the standalone `<PageShell>`. Default true. Pass false when the host's layout already is the page. */
  shell?: boolean;
}

export function SecurityStoriesListPage({
  storiesEndpoint,
  basePath,
  initialData,
  backButton,
  title = SECURITY_STORIES_LIST_TITLE,
  subtitle = SECURITY_STORIES_LIST_SUBTITLE,
  belowContent,
  shell = true,
}: SecurityStoriesListPageProps) {
  const page = (
    <PageLayout>
      <div className="flex flex-col gap-[var(--spacing-system-l)]">
        {/* The same back control a story page has (`BackButton`, a link that returns the way the browser's does). */}
        {backButton && <BackButton label={backButton.label ?? 'Back'} href={backButton.href ?? '/'} historyBack />}
        <SectionHeading level="page" title={title} intro={subtitle} />
        <SecurityStoriesView endpoint={storiesEndpoint} basePath={basePath} initialData={initialData} />
        {belowContent}
      </div>
    </PageLayout>
  );
  return shell ? <PageShell>{page}</PageShell> : <div className="page-shell-content">{page}</div>;
}
