'use client';

import { useState } from 'react';
import type { DocContent, DocNode } from '../../types/doc-source';
import { documentPageTitle, isSelectedDocument } from '../../utils/doc-page-title';

interface HeldDocumentPageInput {
  content: DocContent | null;
  selectedNode: DocNode | null;
  selectedPath: string;
  isLoadingContent: boolean;
  isLoadingStructure: boolean;
  error: string | null;
  /** The page's own document (the URL's), its heading read by the host on the server. */
  docPath?: string;
  documentTitle?: string;
  /** The source's own name and subtitle: its landing's heading. */
  title?: string;
  subtitle?: string;
}

export interface HeldDocumentPage {
  /** A document is on screen while another is read: the page keeps it whole until the next one arrives. */
  holding: boolean;
  /** A document is read with nothing held: the page draws its loading form. */
  isLoadingDocument: boolean;
  /** The node the document on screen belongs to: the selected one, or while held the one it was opened as. */
  pageNode: DocNode | null;
  pageTitle?: string;
  pageSubtitle?: string;
  /** The heading draws its loading form. */
  headingLoading: boolean;
}

/**
 * What a docs page shows while a document is opened. A document is on screen and another is being opened from the
 * tree, a link or a search: the page on screen is held whole (its heading, its body, its "On this page") until the
 * next one is read, then both change in one frame. A heading and a body that each dropped to their loading form and
 * came back flashed on every click. Only a page with nothing to show yet (its first document, or one after an error)
 * draws the loading form.
 *
 * A page that shows a document or a folder is headed with ITS title (`documentPageTitle`), and the source's own name
 * moves under it; the source's landing keeps the source's name and subtitle. With nothing held, until the document
 * being opened is read the heading is the host's (the page's own document, read on the server) or its loading form:
 * never a guess such as the tree's name, which then changed to the document's own title and flashed.
 */
export function useHeldDocumentPage({
  content,
  selectedNode,
  selectedPath,
  isLoadingContent,
  isLoadingStructure,
  error,
  docPath,
  documentTitle,
  title,
  subtitle,
}: HeldDocumentPageInput): HeldDocumentPage {
  // Opening a document: it is read, or the previous one is still held right after a click.
  const opening =
    isLoadingContent || isLoadingStructure || (!!content && !isSelectedDocument(selectedNode, content.path));
  const holding = opening && !isLoadingStructure && !!content && !error;
  // The node the document on screen was opened as: what heads it while it is held (the selection has moved on).
  const [shownNode, setShownNode] = useState(selectedNode);
  if (!opening && shownNode !== selectedNode) setShownNode(selectedNode);
  const pageNode = holding ? shownNode : selectedNode;

  const showsDocument = !!(selectedPath || docPath);
  const hostsTitle = !selectedPath || selectedPath === docPath ? documentTitle : undefined;
  const headingOpening = opening && !holding;
  const headingLoading = showsDocument && headingOpening && !hostsTitle;
  const pageTitle = !showsDocument
    ? title
    : ((headingOpening ? hostsTitle : (documentPageTitle(content, pageNode) ?? hostsTitle)) ?? title);
  const pageSubtitle = headingLoading ? title : showsDocument && pageTitle !== title ? title : subtitle;

  return {
    holding,
    isLoadingDocument: (isLoadingContent || isLoadingStructure) && !holding,
    pageNode,
    pageTitle,
    pageSubtitle,
    headingLoading,
  };
}
