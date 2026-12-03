/**
 * What a docs page is headed with: the open document's own title. A page that shows a document is that document's
 * page, so its heading is the title the document states (`documentTitle`: its frontmatter `title`, else its first
 * level-1 heading), else the name the docs tree shows it under. The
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

/**
 * The `title` a leading YAML frontmatter block states, quotes removed. It is how a document with no markdown heading
 * names itself: a Mermaid diagram (`.mmd`) carries its title there, as Mermaid itself reads it.
 */
export function frontmatterTitle(text: string | null | undefined): string | undefined {
  if (!text) return undefined;
  const lines = text.replace(/^\uFEFF/, '').split('\n');
  const end = frontmatterEnd(lines);
  for (const line of lines.slice(1, Math.max(end - 1, 1))) {
    const match = /^title\s*:\s*(.*)$/.exec(line.trim());
    if (!match) continue;
    const value = match[1]
      .trim()
      .replace(/^(['"])(.*)\1$/, '$2')
      .trim();
    return value || undefined;
  }
  return undefined;
}

/** The title a document states itself: its frontmatter `title`, else its first level-1 heading. */
export function documentTitle(content: Pick<DocContent, 'sections' | 'content'>): string | undefined {
  return frontmatterTitle(content.content) ?? firstLevelOneTitle(content);
}

/** A path's last segment without its extension, lowercased. */
function stemOf(path: string): string {
  const name = path.split('/').filter(Boolean).pop() ?? '';
  return name.replace(/\.[^.]+$/, '').toLowerCase();
}

/**
 * Whether the document shown is the node's OWN: the node itself, or a folder's index (`README`) or the document named
 * after it (`x/x.md`). A folder with neither shows its first document's body, which is not the folder's page.
 */
export function isOwnDocument(node: Pick<DocNode, 'type' | 'path'> | null | undefined, contentPath: string): boolean {
  if (!node || node.type !== 'folder') return true;
  const folder = node.path.replace(/\/+$/, '');
  if (!contentPath.toLowerCase().startsWith(`${folder.toLowerCase()}/`)) return false;
  const rest = contentPath.slice(folder.length + 1);
  if (rest.includes('/')) return false;
  const stem = stemOf(rest);
  return stem === 'readme' || stem === stemOf(folder);
}

/**
 * A docs page's heading: the title the document states (`documentTitle`), else the tree's name for the node. A folder that
 * shows another document's body (`isOwnDocument` false) is headed with its own name.
 */
export function documentPageTitle(
  content: Pick<DocContent, 'sections' | 'path' | 'content'> | null | undefined,
  node: Pick<DocNode, 'type' | 'path' | 'name'> | null | undefined,
): string | undefined {
  const own = content && isOwnDocument(node, content.path) ? documentTitle(content) : undefined;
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
  // A frontmatter title heads the page instead; a different `# heading` is then part of the body.
  const stated = frontmatterTitle(content.content);
  if (stated && stated !== title) return content;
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
