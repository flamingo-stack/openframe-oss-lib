'use client';

/**
 * `<SecurityStoryDetailPage>`: one security story, the full page, driven only by `SecurityStory` data. It fetches its
 * own story (`${endpoint}/${slug}`, via `useSelfFetch`, like `<ReleaseDetailPage>`), or takes the server's
 * `initialData`, so every host mounts it the same way. What only the host knows comes as one prop (`host`): the download page,
 * its source tag, its price line and its disclosure. The lib names no
 * site.
 *
 * Layout (`SecurityStoryBody`): the header, then the article beside the fix card, which stays in view while the article is
 * read; one column where there is no room for both. The page says where it stands with the levels the host gives
 * (`breadcrumbs`, `PageTrail`): a trail above it, or in the host's own header. A highlight's `[n]` scrolls to the source it rests on. A withdrawn story says so first, an archived one that it is no
 * longer updated.
 *
 * While the story is read the page draws itself in a loading scope: every part is its own skeleton.
 */

import type { ReactNode } from 'react';

import { recordHref } from '../../../chat-protocol/record-link';
import { PageRecord } from '../../../contexts/page-record';
import { useSelfFetch } from '../../../hooks/use-self-fetch';
import { SECURITY_STORY_DOCUMENT_TYPE, type SecurityStory } from '../../../types/security-story';
import { EmptyState } from '../../empty-state';
import { ArticleDetailLayout } from '../../layout/article-detail-layout';
import { LoadingFallback } from '../../loading/loading-fallback';
import type { PageBreadcrumbParent } from '../../navigation/page-breadcrumbs';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryBody } from './security-story-body';
import { EMPTY_SECURITY_STORY } from './security-story-empty';
import { securityStoryWayOut, type SecurityStoryHostFacts } from './security-story-host-facts';
import { SecurityStoryLoadError } from './security-story-load-error';

const DEFAULT_ENDPOINT = '/api/stories';

export interface SecurityStoryDetailPageProps {
  /** What only the host knows (its download page, source tag, price line, disclosure, MCP and PDF addresses). */
  host: SecurityStoryHostFacts;
  /** The story to fetch. Not needed when `initialData` is supplied. */
  slug?: string;
  /** The server's story (SSR, the desk's preview): skips the client fetch. */
  initialData?: SecurityStory | null;
  /** Base GET endpoint for one story; the slug is appended. Default `/api/stories`. */
  endpoint?: string;
  /** The levels above the page, outermost first (`Home`): where it sits. In an app shell its header draws them. Omitted: no trail. */
  breadcrumbs?: readonly PageBreadcrumbParent[];
  /** Render the standalone `<ArticleDetailLayout>`. Default true. */
  shell?: boolean;
  /** Host slot below the page (related content, FAQ rail). */
  relatedContent?: ReactNode;
}

export function SecurityStoryDetailPage({
  slug,
  initialData,
  endpoint = DEFAULT_ENDPOINT,
  breadcrumbs,
  shell = true,
  host,
  relatedContent,
}: SecurityStoryDetailPageProps) {
  const renderShell = (node: ReactNode) =>
    shell ? <ArticleDetailLayout>{node}</ArticleDetailLayout> : <div className="page-shell-content">{node}</div>;
  const seed = initialData == null ? undefined : initialData;
  const {
    data: story,
    isLoading,
    error,
    notFound,
    reload,
  } = useSelfFetch<SecurityStory>(slug ? `${endpoint}/${encodeURIComponent(slug)}` : null, { initialData: seed });
  const scoped = useLoadingScope();
  const loading = scoped || (isLoading && !story);

  if (!loading && error && !notFound) {
    return renderShell(
      <SecurityStoryLoadError message="Failed to load the story." onRetry={reload} breadcrumbs={breadcrumbs} />,
    );
  }
  if (!loading && (error || !story)) {
    const wayOut = securityStoryWayOut(breadcrumbs);
    return renderShell(
      <EmptyState
        type="generic"
        title="Story not found"
        description="This story does not exist, or it is not published yet."
        ctaText={wayOut.label}
        ctaHref={wayOut.href}
        ctaVariant="secondary"
      />,
    );
  }
  const page = (
    <SecurityStoryBody
      story={story ?? EMPTY_SECURITY_STORY}
      breadcrumbs={breadcrumbs}
      host={host}
      relatedContent={relatedContent}
    />
  );
  if (loading) return renderShell(<LoadingFallback label="Loading the story">{page}</LoadingFallback>);
  return renderShell(
    <>
      {/* The chat beside the page offers what can be run for this story: on a site's own page, and in a host with its
          own Mingo, whose layout is the shell. The desk's preview is about no page. */}
      {(shell || host.runInMingo) && story && <PageRecord uri={recordHref(SECURITY_STORY_DOCUMENT_TYPE, story.id)} />}
      {page}
    </>,
  );
}
