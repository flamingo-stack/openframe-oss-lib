'use client';

/**
 * `<SecurityStoryDetailPage>`: one security story, the full page, driven only by `SecurityStory` data. It fetches its
 * own story (`${endpoint}/${slug}`, via `useSelfFetch`, like `<ReleaseDetailPage>`), or takes the server's
 * `initialData`, so every host mounts it the same way. What only the host knows comes as one prop (`host`): the download page,
 * its source tag, its price line, its disclosure and where else the Mingo prompt runs (`mcpLine`). The lib names no
 * site.
 *
 * Layout: ONE centred column, so no side column is left empty for the article's length. The meta row every card leads
 * with (`SecurityStoryMetaRow`), the title and its lead on one measure, then "Does this affect you?" (its answer, and
 * who is and is not affected as its help); what happened, what it could cost, what to do, then the fix card (the fix,
 * the email of the steps and `FixWithMingoButton`, equal secondaries, and `FixWithMingoNote`), and everything else
 * folded under one "Details" list (THE shared FAQ accordion). The page is the article layout every detail page uses (`ArticleDetailLayout`, the blog post's). On a phone a bottom
 * bar (`PhoneActionBar`) carries the stage's one action while neither the check nor the fix card is on screen. The
 * common `BackButton` leads back to the list. A highlight's `[n]` opens the sources and scrolls to the one it
 * rests on. A withdrawn story says so first, an archived one that it is no longer updated (the lib's `Alert`). The
 * host's disclosure (every step works without OpenFrame) closes the fix card's note.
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
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryBody } from './security-story-body';
import { EMPTY_SECURITY_STORY } from './security-story-empty';
import {
  securityStoryBackHref,
  securityStoryBackLabel,
  type SecurityStoryBackButton,
  type SecurityStoryHostFacts,
} from './security-story-host-facts';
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
  /** The page's way back to the list. Default `{ label: 'All stories', href: '/stories' }`; `false` hides it. */
  backButton?: SecurityStoryBackButton;
  /** Render the standalone `<ArticleDetailLayout>`. Default true. */
  shell?: boolean;
  /** Host slot below the page (related content, FAQ rail). */
  relatedContent?: ReactNode;
}

export function SecurityStoryDetailPage({
  slug,
  initialData,
  endpoint = DEFAULT_ENDPOINT,
  backButton,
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
      <SecurityStoryLoadError message="Failed to load the story." onRetry={reload} backButton={backButton} />,
    );
  }
  if (!loading && (error || !story)) {
    return renderShell(
      <EmptyState
        type="generic"
        title="Story not found"
        description="This story does not exist, or it is not published yet."
        ctaText={securityStoryBackLabel(backButton)}
        ctaHref={securityStoryBackHref(backButton)}
        ctaVariant="secondary"
      />,
    );
  }
  const page = (
    <SecurityStoryBody
      story={story ?? EMPTY_SECURITY_STORY}
      backButton={backButton}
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
