/**
 * What a docs page is headed with: the open document's own title. A page that shows a document is that document's
 * page, so its heading is the document's first level-1 heading, else the name the docs tree shows it under. The
 * source's own name heads only its landing page. The host states the same rule on the server (the first heading,
 * else the tree's name), so the heading a page is served with is the one the viewer keeps.
 *
 * A document whose title IS its leading `# heading` would say it twice, as the page heading and again at the top
 * of its body: the body leaves that line out (`withoutTitleHeading`).
 */

import type { DocContent, DocNode } from '../types/doc-source';
import { findDocNodeByPath } from './doc-tree-nav';
import { scanHeadings } from './markdown-heading-id';

/** The document's first level-1 heading, as its section list states it. */
function firstLevelOneTitle(content: Pick<DocContent, 'sections'>): string | undefined {
  return content.sections?.find(section => section.level === 1)?.title?.trim() || undefined;
}

/** A path's last segment without its extension, lowercased. */
function stemOf(path: string): string {
  const name = path.split('/').filter(Boolean).pop() ?? '';
  return name.replace(/\.[^.]+$/, '').toLowerCase();
}

/** A path compared as an address: no trailing slash, no document extension, case ignored. */
const addressOf = (path: string): string =>
  path
    .replace(/\/+$/, '')
    .replace(/\.(md|mmd)$/i, '')
    .toLowerCase();

/**
 * Whether the document shown is the node's OWN: the node itself, or a folder's index (`README`) or the document named
 * after it (`x/x.md`). A folder with neither shows its first document's body, which is not the folder's page. The
 * folder's index may be served under the folder's own path (the docs API answers `repo` for `repo/README.md`).
 */
export function isOwnDocument(node: Pick<DocNode, 'type' | 'path'> | null | undefined, contentPath: string): boolean {
  if (!node || node.type !== 'folder') return true;
  const folder = node.path.replace(/\/+$/, '');
  if (addressOf(contentPath) === addressOf(folder)) return true;
  if (!contentPath.toLowerCase().startsWith(`${folder.toLowerCase()}/`)) return false;
  const rest = contentPath.slice(folder.length + 1);
  if (rest.includes('/')) return false;
  const stem = stemOf(rest);
  return stem === 'readme' || stem === stemOf(folder);
}

/**
 * Whether the content read is the selected node's: the node itself, or (for a folder) any document under it. Right
 * after a click the selection has moved and the previous document is still loaded; its heading is not the new page's.
 */
export function isSelectedDocument(
  node: Pick<DocNode, 'type' | 'path'> | null | undefined,
  contentPath: string,
): boolean {
  if (!node) return true;
  const selected = addressOf(node.path);
  const shown = addressOf(contentPath);
  return shown === selected || (node.type === 'folder' && shown.startsWith(`${selected}/`));
}

/**
 * A docs page's heading: the document's first level-1 heading, else the tree's name for the node. A folder that
 * shows another document's body (`isOwnDocument` false) is headed with its own name.
 */
export function documentPageTitle(
  content: Pick<DocContent, 'sections' | 'path'> | null | undefined,
  node: Pick<DocNode, 'type' | 'path' | 'name'> | null | undefined,
): string | undefined {
  const own = content && isOwnDocument(node, content.path) ? firstLevelOneTitle(content) : undefined;
  return own ?? (node?.name?.trim() || undefined);
}

/**
 * The tree node an address names: the node at that path, else the markdown file it names without its extension (a
 * document is stored as `quick-start.md` and addressed as `quick-start`).
 */
export function findDocumentNode(path: string | null | undefined, structure: DocNode[]): DocNode | null {
  if (!path || structure.length === 0) return null;
  return findDocNodeByPath(path, structure) ?? findDocNodeByPath(`${path}.md`, structure);
}

/** The line a leading YAML frontmatter block ends on (0 when there is none). */
function frontmatterEnd(lines: string[]): number {
  if (lines[0]?.trim() !== '---') return 0;
  const close = lines.findIndex((line, index) => index > 0 && line.trim() === '---');
  return close === -1 ? 0 : close + 1;
}

/**
 * The document without the `# heading` that opens it, when that heading is its title: nothing but frontmatter and
 * blank lines before it, written as an ATX heading on one line. Anything else is returned as it is.
 */
export function withoutTitleHeading(content: DocContent): DocContent {
  const title = firstLevelOneTitle(content);
  if (!title || !content.content) return content;
  const [first] = scanHeadings(content.content);
  if (!first || first.level !== 1) return content;
  const lines = content.content.split('\n');
  const index = first.line - 1;
  if (!/^ {0,3}#\s/.test(lines[index] ?? '')) return content;
  if (lines.slice(frontmatterEnd(lines), index).some(line => line.trim() !== '')) return content;
  const firstSection = content.sections.findIndex(section => section.level === 1);
  return {
    ...content,
    content: [...lines.slice(0, index), ...lines.slice(index + 1)].join('\n'),
    sections: content.sections.filter((_, i) => i !== firstSection),
  };
}
