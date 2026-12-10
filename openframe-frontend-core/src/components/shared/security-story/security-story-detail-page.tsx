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

import type { ReactNode } from 'react';

import { useSelfFetch } from '../../../hooks/use-self-fetch';
import type { SecurityStory } from '../../../types/security-story';
import { EmptyState } from '../../empty-state';
import { ArticleDetailLayout } from '../../layout/article-detail-layout';
import { LoadingFallback } from '../../loading/loading-fallback';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryBody } from './security-story-body';
import { EMPTY_SECURITY_STORY } from './security-story-empty';
import {
  securityStoryBackHref,
  type SecurityStoryBackButton,
  type SecurityStoryHostFacts,
} from './security-story-host-facts';

const DEFAULT_ENDPOINT = '/api/stories';

export interface SecurityStoryDetailPageProps extends SecurityStoryHostFacts {
  /** The story to fetch. Not needed when `initialData` is supplied. */
  slug?: string;
  /** The server's story (SSR, the desk's preview): skips the client fetch. */
  initialData?: SecurityStory | null;
  /** Base GET endpoint for one story; the slug is appended. Default `/api/stories`. */
  endpoint?: string;
  /** The breadcrumb's way back to the list. Default `{ label: 'Latest', href: '/stories' }`; `false` hides the link. */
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
  downloadUrl,
  sourceTag,
  marginReportHref,
  priceLine,
  disclosure,
  mcpLine,
  mcpUrl,
  mcpSetupHref,
  pdfUrl,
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
        ctaHref={securityStoryBackHref(backButton)}
        ctaVariant="secondary"
      />,
    );
  }
  const page = (
    <SecurityStoryBody
      story={story ?? EMPTY_SECURITY_STORY}
      backButton={backButton}
      host={{ downloadUrl, sourceTag, marginReportHref, priceLine, disclosure, mcpLine, mcpUrl, mcpSetupHref, pdfUrl }}
      relatedContent={relatedContent}
    />
  );
  return renderShell(loading ? <LoadingFallback label="Loading the story">{page}</LoadingFallback> : page);
}
