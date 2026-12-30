'use client';

/**
 * LegalDocumentPage — unified UI for privacy-policy, terms-of-service,
 * and any other markdown-backed legal document.
 *
 * Replaces two near-identical hub components (`PrivacyPolicyPage` +
 * `TermsOfServicePage`) that differed only in title, contact email,
 * and copy strings. Caller passes those as props.
 *
 * Markdown rendering: defaults to lib's `SimpleMarkdownRenderer`
 * (sufficient for plain-markdown legal docs). Embedders that need
 * richer markdown (embeds, video, OG previews) pass their own via
 * the `MarkdownRenderer` prop — same injection pattern as
 * `ReleaseDetailPage`.
 *
 * Endpoint configuration: forwarded to `useLegalDocs(docType, { apiEndpoint })`.
 */

import type { ComponentType } from 'react';
import { useHelpCenterTitleSize } from '../../../contexts/help-center-title-size-context';
import Link from '../../../embed-shims/next-link';
import { useRouter } from '../../../embed-shims/next-navigation';
import { mailtoHref } from '../../../utils/mailto';
import { SharedPageFaq } from '../../faq/faq-section';
import { LoadingRegion } from '../../loading/loading-region';
import { PageShell, PageLayout } from '../../ui';
import { DataSyncLine } from '../../ui/data-attribution';
import { useLoadingScope } from '../../ui/loading-scope';
import { MarkdownEngine, RichMarkdownRenderer } from '../../ui/markdown';
import { P } from '../../ui/typography';
import { useLegalDocs, type LegalDocument } from './use-legal-docs';
import { useLegalDocuments } from './use-legal-documents';

export interface LegalDocumentMarkdownRendererProps {
  content: string;
  sectionIds?: Array<{ id: string; title: string; level: number }>;
  demoteMarkdownH1ToH2?: boolean;
}

export interface LegalDocumentPageProps {
  /** Document type identifier — drives the default API endpoint
   *  `/api/legal/<docType>` AND the error-log prefix. One of the types the
   *  host's list answers (`useLegalDocuments`). */
  docType: string;
  /** Heading text. Default: the title the served document carries, so a host
   *  that shows whatever the list holds states no per-document copy. */
  title?: string;
  /** Subtitle shown when the document states neither a version nor a date. */
  fallbackDescription?: string;
  /** Email shown in the error + empty-state copy. Absent: no contact line. */
  contactEmail?: string;
  /** Prompt shown above the contact link in the error state.
   *  Default "For questions about this document, please contact:". */
  errorContactPrompt?: string;
  /** Title for the error block. Default "Unable to load <title>". */
  errorTitle?: string;
  /** Sentence shown when the API returns no document.
   *  Default "<title> is not available at this time.". */
  emptyStateMessage?: string;
  /** SSR-prepared document, if available. */
  initialData?: LegalDocument | null;
  /** Override the default `/api/legal/<docType>` endpoint
   *  (reverse-proxy embedders, alternate API paths). */
  apiEndpoint?: string;
  /** Override the default markdown renderer. */
  MarkdownRenderer?: ComponentType<LegalDocumentMarkdownRendererProps>;
  /** Back-button config — same pattern as `DevSectionPage`. Pass `false`
   *  to hide. Default `{ label: 'Back to home', href: '/' }`. */
  backButton?: { label?: string; href?: string } | false;
  /**
   * The hub's list of legal documents (`GET /api/legal`). Given it, the page
   * takes the document's title from the list, so a host passes
   * only the type and its endpoints and states nothing per document; the title
   * then names the document even when its text fails to load.
   */
  documentsEndpoint?: string;
  /** Render the standalone `<PageShell>`. Default true. Pass false when the host
   *  layout already provides the page container — only the padding box renders,
   *  avoiding a nested `<main>`. */
  shell?: boolean;
}

/**
 * "Version 1.0 · Effective October 14, 2026" for a document that states them;
 * null for one that states neither. One wording for every legal surface.
 */
export function legalDocumentStampLabel(
  doc: Pick<LegalDocument, 'version' | 'effectiveDate'> | null | undefined,
): string | null {
  const parts = [
    doc?.version ? `Version ${doc.version}` : null,
    doc?.effectiveDate ? `Effective ${doc.effectiveDate}` : null,
  ].filter((part): part is string => part !== null);
  return parts.length > 0 ? parts.join(' \u00b7 ') : null;
}

/**
 * Sections a legal document's skeleton draws: its first fold. One section at the rendered `article` type is about
 * 290px (a 32px heading with its rule and margins, then a three-line and a two-line paragraph at 20px / 1.6) from
 * desktop and about 260px on a phone, so three fill the screen under the page title at 1440 and at 390; a long
 * document is drawn no further.
 */
export const LEGAL_DOCUMENT_SKELETON_SECTIONS = 3;

/**
 * A legal document's body while it is read: the markdown engine's own loading form (`MarkdownEngine loading`, at the
 * `article` type the page renders with), opening with the document's own title row, then its first fold of sections.
 */
function LegalDocumentSkeleton({ sections = LEGAL_DOCUMENT_SKELETON_SECTIONS }: { sections?: number }) {
  return (
    <LoadingRegion label="Loading the document" className="w-full">
      <MarkdownEngine loading content="" skeletonTitle skeletonSections={sections} textSize="article" />
    </LoadingRegion>
  );
}

export function LegalDocumentPage({
  docType,
  title: titleProp,
  fallbackDescription = '',
  contactEmail,
  errorContactPrompt = 'For questions about this document, please contact:',
  errorTitle: errorTitleProp,
  emptyStateMessage: emptyStateMessageProp,
  initialData = null,
  apiEndpoint,
  MarkdownRenderer = RichMarkdownRenderer,
  documentsEndpoint,
  backButton,
  shell = true,
}: LegalDocumentPageProps) {
  const titleSize = useHelpCenterTitleSize();
  const router = useRouter();
  const { data, isLoading: fetching, error } = useLegalDocs(docType, { initialData, apiEndpoint });
  // In a page's loading state the document is read: the page draws its skeleton (and fetches nothing).
  const isLoading = useLoadingScope() || fetching;

  // Back-button config — mirrors DevSectionPage's `{ label: 'Back to home',
  // onClick: () => router.push('/') }`. Hide entirely when caller passes
  // `false` (e.g. embed-mode where the host owns navigation chrome).
  const backCfg =
    backButton === false
      ? undefined
      : {
          label: backButton?.label ?? 'Back to home',
          onClick: () => router.push(backButton?.href ?? '/'),
        };

  const { documents } = useLegalDocuments({ apiEndpoint: documentsEndpoint, enabled: Boolean(documentsEndpoint) });
  const listed = documents.find(doc => doc.docType === docType);
  const knownTitle = titleProp ?? data?.title ?? listed?.title;
  // Until the document or the list names it, the heading draws its loading form: a stand-in such as "Legal document"
  // changed to the document's own title a moment later and flashed at the top of the page.
  const headingLoading = isLoading && !knownTitle;
  const title = knownTitle ?? 'Legal document';
  const errorTitle = errorTitleProp ?? `Unable to load ${title}`;
  const emptyStateMessage = emptyStateMessageProp ?? `${title} is not available at this time.`;

  // Subtitle routes through the frozen `PageLayout` `TitleBlock` (text-h2 title
  // + subtitle) — unified header across all help-center pages. A document that
  // states its own version and effective date shows those (they are what a
  // reader agreed to), else the fallback description. When it was last read from
  // its repository is the shared sync line under the title.
  // While it is read the stamp is unknown: its line is held (never the fallback description).
  const subtitle = isLoading ? undefined : (legalDocumentStampLabel(data) ?? fallbackDescription);

  const inner = (
    <PageLayout
      title={title}
      subtitle={subtitle}
      subtitleRow={isLoading ? 'always' : undefined}
      backButton={backCfg}
      titleSize={titleSize}
      titleWrap
      loading={headingLoading}
    >
      <DataSyncLine sync={data ? { source: 'github', syncedAt: data.lastSynced } : null} loading={isLoading} />

      <div className="flex flex-1 flex-col items-start gap-6 lg:flex-row lg:gap-10">
        {/* The row is `items-start` on a phone, so the column states its width: with none, a loading column has no text
            to size it, and a loaded one grows with a wide table and scrolls the page sideways. */}
        <div className="w-full min-w-0 flex-1">
          <div className="w-full">
            <article className="space-y-2">
              {isLoading ? (
                <LegalDocumentSkeleton />
              ) : error ? (
                <div className="space-y-4 text-center">
                  <div className="rounded-lg border border-ods-error bg-ods-error-secondary p-6">
                    <P size="inherit" tone="error" className="mb-2">
                      {errorTitle}
                    </P>
                    <P tone="error">{error}</P>
                  </div>
                  {contactEmail && (
                    <div className="text-ods-text-secondary">
                      <p>{errorContactPrompt}</p>
                      <Link href={mailtoHref({ to: contactEmail })} className="text-ods-accent hover:underline">
                        {contactEmail}
                      </Link>
                    </div>
                  )}
                </div>
              ) : data ? (
                <MarkdownRenderer content={data.content} sectionIds={data.sections || []} demoteMarkdownH1ToH2 />
              ) : (
                <div className="py-16 text-center text-ods-text-secondary">
                  <P size="h4" tone="inherit">
                    {emptyStateMessage}
                  </P>
                  {contactEmail && (
                    <p className="mt-2">
                      Please contact{' '}
                      <Link href={mailtoHref({ to: contactEmail })} className="text-ods-accent hover:underline">
                        {contactEmail}
                      </Link>{' '}
                      for more information.
                    </p>
                  )}
                </div>
              )}
            </article>
          </div>
        </div>
      </div>
      <SharedPageFaq />
    </PageLayout>
  );

  return shell ? <PageShell>{inner}</PageShell> : <div className="page-shell-content">{inner}</div>;
}
