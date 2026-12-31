'use client';

/**
 * FaqDocumentPage — the full `/faqs` page with chrome, so embedders drop in
 * ONE component instead of hand-assembling `PageShell` + `PageLayout` around
 * the bare `<FaqSection>`. Mirrors `LegalDocumentPage` / `DevSectionPage`: the
 * page-level layout lives in the lib, the host page is a thin wrapper that
 * passes only config + the SSR-resolved data.
 *
 * HERO: the title + subtitle route through the canonical (frozen) `PageLayout`
 * `TitleBlock`, sized by the host's `HelpCenterTitleSizeProvider` (default
 * `h1`, the hub's unified Help Center header; OpenFrame sets `h2`). The
 * `TitleBlock` element is always an `<h1>`; `titleSize` only sets its
 * typography. The page owns that `<h1>`, so `<FaqSection heading={null}>`
 * nests its category headings as `<h2>`/`<h3>` (the SEO-recommended FAQ document
 * outline).
 *
 * DATA: pass `initialFaqs` (SSR-resolved, platform-scoped) so `FaqSection`
 * skips its client self-fetch — the standalone page's static platform-only
 * contract. Omit it for embeds that want the self-fetching `/api/faqs`
 * suggestion-fill instead.
 */

import { useHelpCenterTitleSize } from '../../contexts/help-center-title-size-context';
import type { Faq } from '../../types/faq';
import type { PageBreadcrumbParent } from '../navigation/page-breadcrumbs';
import { PageShell, PageLayout } from '../ui';
import { FaqSection, type FaqSectionProps } from './faq-section';
import { FAQ_TITLE } from './json-ld';

export interface FaqDocumentPageProps {
  /** Page title (frozen `PageLayout` `TitleBlock`). Default "Frequently asked questions". */
  title?: string;
  /** Subtitle under the title. */
  subtitle?: string;
  /** The levels above the page, outermost first (`Home`): where it sits. In an app shell its header draws them. Omitted: no trail. */
  breadcrumbs?: readonly PageBreadcrumbParent[];
  /** Render the standalone `<PageShell>` (own `<main>` + bg + max-width). Default
   *  true. Pass false when the host layout already provides the page container
   *  (e.g. openframe-frontend's `AppLayout` `<main>`) — only the padding box
   *  renders, avoiding a nested `<main>`. */
  shell?: boolean;
  /** SSR-hydrate `FaqSection` (skips the client fetch — the platform-only
   *  contract for the standalone page). Omit for self-fetching embeds. */
  initialFaqs?: Faq[];
  /** Base URL `FaqSection` appends `/api/faqs` to (reverse-proxy embedders). */
  apiBaseUrl?: string;
  /** Optional entity scoping forwarded to `FaqSection`. */
  entityType?: string;
  entityId?: number | string;
  /** Minimum FAQ count before the section renders (forwarded to `FaqSection`). */
  minResults?: number;
  /** The "ask the assistant" card beside the questions (forwarded to `FaqSection`): `false` switches it off, an
   *  object states its wording and the chat it opens; its topic is the page's (`usePageTopic`). */
  ask?: FaqSectionProps['ask'];
  /** The FAQ's loading state, group by group (forwarded to `FaqSection`). */
  skeletonShape?: FaqSectionProps['skeletonShape'];
  /** The FAQ's loading state draws the category nav's row (forwarded to `FaqSection`): the host's list is categorised. */
  skeletonNav?: boolean;
}

/** The accent full stop that closes the title, as every page title has: drawn on the header's `<h1>`, whose component is frozen. */
const TITLE_MARK_CLASS = "[&>:first-child_h1]:after:text-ods-accent [&>:first-child_h1]:after:content-['.']";

export function FaqDocumentPage({
  title = FAQ_TITLE,
  subtitle,
  breadcrumbs,
  initialFaqs,
  apiBaseUrl,
  entityType,
  entityId,
  minResults,
  ask,
  skeletonShape,
  skeletonNav,
  shell = true,
}: FaqDocumentPageProps) {
  const titleSize = useHelpCenterTitleSize();

  const inner = (
    <PageLayout
      title={title}
      subtitle={subtitle}
      breadcrumbs={breadcrumbs}
      titleSize={titleSize}
      titleWrap
      className={TITLE_MARK_CLASS}
    >
      <FaqSection
        wholeList
        initialFaqs={initialFaqs}
        heading={null}
        apiBaseUrl={apiBaseUrl}
        entityType={entityType}
        entityId={entityId}
        minResults={minResults}
        ask={ask}
        skeletonShape={skeletonShape}
        skeletonNav={skeletonNav}
      />
    </PageLayout>
  );

  return shell ? <PageShell>{inner}</PageShell> : <div className="page-shell-content">{inner}</div>;
}
