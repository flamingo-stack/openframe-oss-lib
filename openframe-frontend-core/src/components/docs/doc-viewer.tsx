'use client';

import type React from 'react';
import { useMemo, useState } from 'react';
import { useRouter } from '../../embed-shims/next-navigation';
import type { DocContent, DocNode, DocRenderHandlers, DocSourceId } from '../../types/doc-source';
import { cn } from '../../utils/cn';
import {
  documentPageTitle,
  findDocumentNode,
  isOwnDocument,
  isSelectedDocument,
  withoutTitleHeading,
} from '../../utils/doc-page-title';
import { findDocNodeByPath, rootDocumentPath } from '../../utils/doc-tree-nav';
import { PageShell } from '../layout/article-detail-layout';
import { PageLayout } from '../layout/page-layout';
import { MultiLevelNavigation, MobileNavigationDropdown } from '../navigation/multi-level-navigation';
import { StickySectionNav } from '../navigation/sticky-section-nav';
import { PersistentSidebar, PersistentMobileDropdown } from '../persistent-filter-controls';
import { DocSearchBar, useDocSearch } from '../shared/doc-search';
import { DataSyncLine } from '../ui/data-attribution';
import { LoadingScope } from '../ui/loading-scope';
import { useDocNavigation } from './doc-navigation-context';
import { useDocsResolveLink } from './use-docs-resolve-link';
import { useDocumentTree } from './use-document-tree';
import { useScrollSpy } from './use-scroll-spy';

/** Color tokens for the doc-viewer chrome. Hub-side `DocViewer` callers share
 *  this constant; no need to override per source — the palette is intentionally
 *  uniform across knowledge-base + data-room (both use ODS dark tokens). */
export const DEFAULT_DOC_VIEWER_PALETTE = {
  background: 'bg-ods-bg',
  containerBackground: 'transparent',
  headerText: 'text-ods-text-primary',
  primaryText: 'text-ods-text-primary',
  secondaryText: 'text-ods-text-secondary',
  accent: 'var(--ods-accent)',
  border: 'border-ods-border',
  cardBackground: 'bg-ods-card',
} as const;

export interface DocViewerProps {
  /**
   * Registry source id (`'openframe-docs'`, `'data-room-docs'`, …). Flowed through
   * `renderContent`'s handlers for `/api/docs/resolve-link` POSTs.
   */
  sourceId: DocSourceId;

  /**
   * Render the content body. The page shell owns this — it picks the markdown
   * renderer, dispatches PDF/Figma/Sheets/file branches, etc. No renderer
   * interface in between.
   */
  renderContent: (content: DocContent, handlers: DocRenderHandlers) => React.ReactNode;

  /**
   * Chat-source identifier — passed in by the page shell from server-side
   * `currentPlatform()`. Lib has no platform context; the page shell is the
   * trusted boundary that wires this. NEVER pass user input here.
   */
  chatSource: string;

  /** Page title — rendered as the inline hero `<h1>` (same DOM
   *  `<DevSectionView>`'s hero uses) so the doc-viewer chrome matches the
   *  dev-section pages. ReactNode is intentionally not supported here —
   *  every consumer renders the same typography. */
  title?: string;
  /** Optional icon rendered inline before the title text — same slot
   *  `<DevSectionView>`'s hero uses (Map for Roadmap, Rocket for Releases,
   *  etc.). Pass a pre-rendered React element styled with
   *  `SECTION_HERO_ICON_CLASS` (`h-10 w-10 text-ods-accent`) for visual
   *  parity with other lib pages. */
  titleIcon?: React.ReactNode;
  /** Subtitle (h6, secondary text) rendered beneath the title. */
  subtitle?: string;
  /**
   * The heading of the document at `docPath`, when the host read it on the server (its first level-1 heading, else
   * the docs tree's name for it: `documentPageTitle`). A page that shows a document is headed with that document's
   * title and `title` moves under it; the host's value is the heading the page is served with, before the viewer
   * has read the document.
   */
  documentTitle?: string;
  /** Render a yellow accent dot (`.`) after the title — same flag as
   *  the hub's legacy `<AdminPageHeader accentDot>` so the docs-hub
   *  surface keeps its existing accent styling after the migration. */
  accentDot?: boolean;
  /** Override the default ODS palette. Optional — most callers should omit. */
  colorPalette?: typeof DEFAULT_DOC_VIEWER_PALETTE;
  className?: string;
  /** Render the standalone `<PageShell>` (own `<main>` + bg + max-width). Default
   *  true. Pass false when the host layout already provides the page container —
   *  only the padding box renders, avoiding a nested `<main>`. */
  shell?: boolean;

  /** Initial doc path (URL `[...path]`). */
  docPath?: string;

  /**
   * The type of the document at `docPath`, when the page knows it before the tree is read (the host read it on the
   * server). The content's loading state takes its shape from it on a page's first load (a Figma deck draws the embed
   * skeleton, not a text page); once the tree is read, the selected node's own type decides.
   */
  initialDocumentType?: DocNode['documentType'];

  /** Sidebar header copy (`'DOCUMENTATION'`, `'DATA ROOM'`). */
  sidebarLabel?: string;

  /**
   * API endpoint for fetching the document tree structure. Defaults to the
   * dispatcher path `/api/docs/sources/${sourceId}/structure`. Override only
   * if hosting the viewer behind a different route.
   */
  structureEndpoint?: string;
  /** Same shape as `structureEndpoint`. Defaults to `/api/docs/sources/${sourceId}/content`. */
  contentEndpoint?: string;
  /** RAG-search endpoint that backs the in-source search bar (when `showAIChat`
   *  is on). Defaults to `/api/docs/search`. Override for proxy-prefix embeds —
   *  same injectability pattern as `structureEndpoint` / `contentEndpoint`. */
  searchEndpoint?: string;
  /** POST internal-link resolver. The viewer threads an async `onResolveLink`
   *  into `renderContent`'s `handlers` that posts `{ link, currentPath, source }`
   *  here. Defaults to `/api/docs/resolve-link`. Override for proxy-prefix embeds —
   *  same injectability pattern as `structureEndpoint` / `contentEndpoint` /
   *  `searchEndpoint`, with `ChatRuntime.endpoints.docsResolveLinkUrl` as a
   *  runtime fallback (prop → runtime → default). */
  resolveLinkEndpoint?: string;
  /** Base route path for URL navigation. */
  baseRoute: string;

  /** What the viewer says when the source holds no documents yet (default "No documents yet."). */
  emptyStateText?: string;

  /** Whether to render the doc-search bar (bound to chat). */
  showAIChat?: boolean;

  /** This source's documents are mirrored from another system and carry a `sync` (the knowledge base, from GitHub):
   *  the page then states it in the first row under its title, holding the row with a skeleton while a document
   *  loads. Default false: a source nothing syncs (the data room) never draws the row. */
  synced?: boolean;

  /** Folder-index filename (default `'README.md'`). */
  folderIndexFile?: string;

  /** Back-button shown above the title. Mirrors `<DevSectionPage>` /
   *  `<HelpCenterList>` / `<LegalDocumentPage>` so every embeddable surface
   *  shares the same chrome. Defaults to `{ label: 'Back to home', href: '/' }`.
   *  Pass `false` to hide; pass `{ href: '/docs' }` etc. when the embed's
   *  home isn't `/`. */
  backButton?: { label?: string; href?: string } | false;
}

export function DocViewer(props: DocViewerProps) {
  return <DocViewerContent {...props} />;
}

/** The "On this page" column's heading: static copy, drawn for real loaded and loading. */
const ON_THIS_PAGE_LABEL = 'ON THIS PAGE';
/** The loading section list's click handler: it has no sections to click. */
const NO_SECTION_CLICK = () => {};
const ON_THIS_PAGE_HEADING_CLASS = 'mb-4 font-semibold text-ods-text-secondary text-h5';

function DocViewerContent({
  sourceId,
  renderContent,
  chatSource,
  title,
  subtitle,
  documentTitle,
  colorPalette = DEFAULT_DOC_VIEWER_PALETTE,
  className = '',
  shell = true,
  docPath,
  initialDocumentType,
  sidebarLabel = 'DOCUMENTATION',
  structureEndpoint,
  contentEndpoint,
  searchEndpoint,
  resolveLinkEndpoint,
  baseRoute,
  emptyStateText,
  showAIChat = false,
  synced = false,
  folderIndexFile,
  backButton,
}: DocViewerProps) {
  // Default endpoints derived from sourceId. Hub callers omit the props in 99%
  // of cases; the override is for embed contexts where the doc-viewer sits
  // behind a non-standard route.
  const resolvedStructureEndpoint = structureEndpoint ?? `/api/docs/sources/${sourceId}/structure`;
  const resolvedContentEndpoint = contentEndpoint ?? `/api/docs/sources/${sourceId}/content`;
  // Resolve-link endpoint chain (prop → ChatRuntime.endpoints → hub default)
  // + the full fetch + JSON-parse pipeline live in `useDocsResolveLink`.
  // Keeping it factored out as a proper hook makes the contract reusable
  // by any embedder rendering doc content outside `<DocViewer>` (custom
  // markdown renderers, link-resolver previews, etc.) and keeps this
  // component focused on layout + state.
  const resolveLink = useDocsResolveLink(sourceId, resolveLinkEndpoint);
  const {
    structure,
    selectedPath,
    content,
    isLoadingStructure,
    isLoadingContent,
    error,
    expandedNodes,
    selectNode,
    toggleNode,
    navigateToDoc,
  } = useDocumentTree(
    {
      structureEndpoint: resolvedStructureEndpoint,
      contentEndpoint: resolvedContentEndpoint,
      baseRoute,
      folderIndexFile,
    },
    docPath,
  );

  const { activeSection, handleSectionClick } = useScrollSpy(content?.sections);

  const docNav = useDocNavigation();

  // Back-button config — mirrors `<DevSectionPage>` so the docs surface
  // matches every other embeddable page's chrome. Default target is `/`
  // (the embed's home); pass `backButton: false` to hide entirely, or
  // override the href when the embed's home isn't `/`.
  const router = useRouter();
  const backCfg =
    backButton === false
      ? null
      : {
          label: backButton?.label ?? 'Back to home',
          onClick: () => router.push(backButton?.href ?? '/'),
        };
  const docSearch = useDocSearch({
    source: chatSource,
    baseRoute,
    searchEndpoint,
    onInPageSwap: path => docNav.navigate(path),
  });

  // Selected node's documentType drives:
  //   - which skeleton the caller renders during fetch (markdown vs embed)
  //   - the article max-width + sticky-nav visibility (markdown only)
  // `undefined` documentType is treated as `'markdown'` (per the DocNode
  // discriminator's documented default).
  // Before the tree is read, the host's `initialDocumentType` (the page's own document) stands in. Once it is read, the
  // root takes the type of the document it shows (`rootDocumentPath`), so a root Figma or PDF never flips to the text
  // layout between the tree arriving and the document arriving.
  const selectedNodePath =
    structure.length > 0 && !selectedPath ? rootDocumentPath(structure, folderIndexFile) : selectedPath;
  const selectedNodeDocType =
    structure.length > 0
      ? selectedNodePath
        ? findDocNodeByPath(selectedNodePath, structure)?.documentType
        : undefined
      : initialDocumentType;
  const selectedNode = findDocumentNode(selectedNodePath, structure);

  // Opening a document: it is read, or the previous one is still held right after a click.
  const opening =
    isLoadingContent || isLoadingStructure || (!!content && !isSelectedDocument(selectedNode, content.path));
  // A document is on screen and another is being opened from the tree, a link or a search: the page on screen is held
  // whole (its heading, its body, its "On this page") until the next one is read, then both change in one frame. A
  // heading and a body that each dropped to their loading form and came back flashed on every click. Only a page with
  // nothing to show yet (its first document, or one after an error) draws the loading form.
  const holding = opening && !isLoadingStructure && !!content && !error;
  // The node the document on screen was opened as: what heads it while it is held (the selection has already moved on).
  const [shownNode, setShownNode] = useState(selectedNode);
  if (!opening && shownNode !== selectedNode) setShownNode(selectedNode);
  const pageNode = holding ? shownNode : selectedNode;

  // A page's own document whose leading `# heading` heads the page is rendered without it, so the title is not said
  // twice (a folder showing another document's body keeps that document's heading).
  const pageContent = useMemo(
    () => (content && isOwnDocument(pageNode, content.path) ? withoutTitleHeading(content) : content),
    [content, pageNode],
  );
  const renderedContent = useMemo(() => {
    if (!content || !pageContent) return null;
    return renderContent(pageContent, {
      onInternalLinkClick: navigateToDoc,
      // Relative-link base = the RENDERED document's path, NOT `selectedPath`.
      // They diverge for a no-README folder: selection stays on the folder
      // (e.g. `repo/diagrams`) while the body is its first descendant doc
      // (e.g. `repo/diagrams/architecture/README.md`, via `findFirstDocPath`).
      // Resolving `./sibling.mmd` against the folder would 404; resolving it
      // against `content.path` lands in the descendant's directory. The DAL
      // sets `content.path` to the served doc in all cases (file / README
      // folder / first-child fallback), so this is correct everywhere.
      currentPath: content.path,
      sourceId,
      onResolveLink: resolveLink,
    });
  }, [content, pageContent, renderContent, navigateToDoc, sourceId, resolveLink]);

  // A document is read with nothing held on screen: the page draws its loading form, laid out as the document being
  // opened (its type decides the "On this page" column and the article width, so a Figma deck's skeleton never sits
  // beside a text page's column). A held page keeps its own layout, the content's type.
  const isLoadingDocument = (isLoadingContent || isLoadingStructure) && !holding;
  // While a document loads: its renderer with an EMPTY document of its type (the selected node's, or the host's
  // `initialDocumentType` before the tree is read), drawn in a loading scope, so every renderer shows its own loading
  // form.
  const loadingContent = isLoadingDocument
    ? renderContent(
        { content: '', sections: [], path: selectedPath ?? '', documentType: selectedNodeDocType },
        { onInternalLinkClick: navigateToDoc, currentPath: selectedPath ?? '', sourceId },
      )
    : null;
  const activeDocType = isLoadingDocument ? selectedNodeDocType : (content?.documentType ?? selectedNodeDocType);
  const isMarkdownContent = !activeDocType || activeDocType === 'markdown';
  const showStickyNav = isMarkdownContent;

  const stickyNavSections = pageContent?.sections?.map(s => ({ id: s.id, label: s.title })) ?? [];

  // A page that shows a document or a folder is headed with ITS title (`documentPageTitle`), and the source's own name
  // moves under it; the source's landing keeps the source's name and subtitle. A held page keeps its own heading with
  // its body. With nothing held, until the document being opened is read the heading is the host's (the page's own
  // document, read on the server) or its loading form: never a guess such as the tree's name, which then changed to the
  // document's own title and flashed.
  const showsDocument = !!(selectedPath || docPath);
  const openingHostsDocument = !selectedPath || selectedPath === docPath;
  const hostsTitle = openingHostsDocument ? documentTitle : undefined;
  const headingOpening = opening && !holding;
  const headingLoading = showsDocument && headingOpening && !hostsTitle;
  const pageTitle = !showsDocument
    ? title
    : ((headingOpening ? hostsTitle : (documentPageTitle(content, pageNode) ?? hostsTitle)) ?? title);
  const pageSubtitle = showsDocument && pageTitle !== title ? title : subtitle;

  const isColorValue =
    colorPalette.background.startsWith('#') ||
    colorPalette.background.startsWith('rgb') ||
    colorPalette.background.startsWith('var(');

  const bgStyle = isColorValue ? { backgroundColor: colorPalette.background } : {};
  const bgClass = !isColorValue ? colorPalette.background : '';
  const containerBgStyle =
    colorPalette.containerBackground !== 'transparent' ? { backgroundColor: colorPalette.containerBackground } : {};

  // A source with documents and none open asks for one; an empty source says so in the host's words (a reader may
  // not be the one who adds documents, so the default names no admin screen).
  const resolvedEmptyText =
    structure.length > 0 ? 'Select a document from the sidebar to view' : emptyStateText || 'No documents yet.';

  // Unified header: title/subtitle route through the canonical (frozen)
  // `PageLayout` `TitleBlock` (text-h2) — same as every other help-center page —
  // so the docs hub shares one header. The `gap-10` column then holds the search
  // bar + content grid. `colorPalette` / `className` / `bgStyle` flow through the
  // shell's contentClassName + an inner style-passthrough wrapper.
  const inner = (
    <div style={{ ...bgStyle, ...containerBgStyle }}>
      <PageLayout
        title={pageTitle}
        subtitle={headingLoading ? title : pageSubtitle}
        titleSize="h1"
        titleWrap
        loading={headingLoading}
        backButton={backCfg ?? undefined}
      >
        <div className="flex w-full flex-col gap-10">
          {/* Where the document is mirrored from: the first row under the title, as on every synced page. */}
          {/* Loading until the document is here: the structure read comes first, so the server's HTML holds the line too. */}
          {synced && (
            <DataSyncLine sync={content?.sync} loading={!content && (isLoadingContent || isLoadingStructure)} />
          )}
          {showAIChat && (
            <DocSearchBar
              placeholder={`Search ${sidebarLabel?.toLowerCase() || 'documents'}...`}
              query={docSearch.query}
              onQueryChange={docSearch.setQuery}
              results={docSearch.results}
              isLoading={docSearch.isLoading}
              onResultSelect={docSearch.handleResultSelect}
              showDropdown={docSearch.keepDropdownOpen}
            />
          )}

          {error && (
            <div className="flex justify-center">
              <div className="max-w-md rounded-lg border border-ods-border bg-ods-card p-8 text-center">
                <h2 className="text-ods-text-primary text-h3">Error Loading Documents</h2>
                <p className="mt-2 text-ods-text-secondary">{error}. Please try again later.</p>
              </div>
            </div>
          )}

          {!error && (
            <div className="flex flex-1 flex-col items-start gap-6 content-lg:flex-row content-lg:gap-10">
              <div className="w-full content-lg:w-[320px] content-lg:shrink-0">
                <div className="content-lg:sticky content-lg:top-20">
                  {/* While the tree is read, the dropdown and the sidebar are their own skeletons (`isLoading`), each at
                      its breakpoint, so the loading state is the loaded tree's frame. */}
                  <PersistentMobileDropdown isLoading={false}>
                    <MobileNavigationDropdown
                      nodes={structure}
                      selectedPath={selectedPath}
                      expandedNodes={expandedNodes}
                      onNodeClick={selectNode}
                      onToggleExpand={toggleNode}
                      isLoading={isLoadingStructure}
                      folderIndexFile={folderIndexFile}
                    />
                  </PersistentMobileDropdown>

                  <PersistentSidebar isLoading={false}>
                    <div className="hidden content-lg:block">
                      <div className="space-y-4">
                        <h3 className="font-semibold text-ods-text-secondary text-h5">{sidebarLabel}</h3>
                        <MultiLevelNavigation
                          nodes={structure}
                          selectedPath={selectedPath}
                          expandedNodes={expandedNodes}
                          onNodeClick={selectNode}
                          onToggleExpand={toggleNode}
                          isLoading={isLoadingStructure}
                          folderIndexFile={folderIndexFile}
                        />
                      </div>
                    </div>
                  </PersistentSidebar>
                </div>
              </div>

              <div className="w-full min-w-0 flex-1">
                <div
                  className={`grid grid-cols-1 ${
                    // "On this page" right column only makes sense for
                    // MARKDOWN content (PDFs / Sheets / Figma / file have no
                    // sections to navigate to). Gating the grid template on
                    // `isMarkdownContent` also suppresses the section-skeleton
                    // bars during embed loads — the user-reported "skeleton
                    // shouldn't be on file pages" bug.
                    isMarkdownContent && ((showStickyNav && stickyNavSections.length > 0) || isLoadingDocument)
                      ? 'content-lg:grid-cols-[1fr_280px]'
                      : ''
                  } gap-8`}
                >
                  {/* min-w-0: grid items default to min-width:auto, which would
                      let a long unbreakable token push this column past the
                      track width. Pair with the inherited overflow-wrap:anywhere
                      (app-globals.css) so content wraps instead of overflowing. */}
                  <div className={`w-full min-w-0 ${isMarkdownContent ? 'mx-auto max-w-4xl' : ''}`}>
                    {/* A held page dims once the next document takes longer than half a second, and lifts at once: a
                        fast answer swaps the page without a flash. */}
                    <article
                      aria-busy={holding}
                      className={cn(
                        'space-y-2 transition-opacity motion-reduce:transition-none',
                        holding && 'opacity-60 delay-500',
                      )}
                    >
                      {isLoadingDocument ? (
                        // The document being opened draws its own loading form: its renderer, in a loading scope,
                        // with an empty document of its type (no words, no address), never a skeleton picked here.
                        <LoadingScope>{loadingContent}</LoadingScope>
                      ) : !content ? (
                        <div className="py-16 text-center">
                          <p className="text-ods-text-secondary text-h4">{resolvedEmptyText}</p>
                        </div>
                      ) : (
                        renderedContent
                      )}
                    </article>
                  </div>

                  {isMarkdownContent && isLoadingDocument && (
                    <div className="hidden content-lg:block">
                      <div className="sticky top-24">
                        <h3 className={ON_THIS_PAGE_HEADING_CLASS}>{ON_THIS_PAGE_LABEL}</h3>
                        {/* The section list's own loading form (`StickySectionNav` with no sections, in a scope). */}
                        <LoadingScope>
                          <StickySectionNav
                            sections={[]}
                            activeSection=""
                            onSectionClick={NO_SECTION_CLICK}
                            ribbonPosition="left"
                            ribbonColor="var(--ods-accent)"
                          />
                        </LoadingScope>
                      </div>
                    </div>
                  )}

                  {showStickyNav && content && stickyNavSections.length > 0 && !isLoadingDocument && (
                    <div className="hidden content-lg:block">
                      <div className="sticky top-24">
                        <h3 className={ON_THIS_PAGE_HEADING_CLASS}>{ON_THIS_PAGE_LABEL}</h3>
                        <StickySectionNav
                          sections={stickyNavSections}
                          activeSection={activeSection}
                          onSectionClick={handleSectionClick}
                          ribbonPosition="left"
                          ribbonColor="var(--ods-accent)"
                        />
                      </div>
                    </div>
                  )}
                </div>
              </div>
            </div>
          )}
        </div>
      </PageLayout>
    </div>
  );

  // `shell` true → standalone `<PageShell>`; false → padding-only box (no nested
  // <main>) for hosts whose layout already provides the container. Both carry the
  // palette/className via the same `page-shell-content` styling hook.
  return shell ? (
    <PageShell contentClassName={`${bgClass} ${className}`}>{inner}</PageShell>
  ) : (
    <div className={`page-shell-content ${bgClass} ${className}`.trim()}>{inner}</div>
  );
}
