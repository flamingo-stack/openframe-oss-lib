/**
 * A name an answer links once is a link everywhere the answer names it. A model asked to link every mention still leaves
 * about one in twenty as plain text, so the message links the rest itself, from the links the answer already holds:
 * nothing is guessed, and a name nobody linked stays text.
 *
 * Only the exact name counts, as whole words and in its own case, so an answer that links the customer "Default" leaves
 * "by default" alone. Code blocks and existing links are never touched; inline code that is exactly the name is.
 */
import type { Link, Nodes, Parent, PhrasingContent, Root } from 'mdast';
import { visit } from 'unist-util-visit';

export interface LinkedName {
  name: string;
  href: string;
}

/** Around a mention, what would make it part of a longer word, address or path: `web-01` is not in `web-010`. Read
 *  apart from the pattern: a lookbehind in it is a syntax error in Safari before 16.4. */
const CONTINUES_BEFORE = /(?:[\p{L}\p{N}_@/\\-]|[\p{L}\p{N}]\.)$/u;
const AFTER = String.raw`(?![\p{L}\p{N}_@/\\-])(?!\.[\p{L}\p{N}])`;

const escapeForPattern = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, String.raw`\$&`);

/** The longest name first, so "Acme North" is never read as "Acme". */
function patternOf(names: Iterable<string>): RegExp {
  const longestFirst = [...names].sort((a, b) => b.length - a.length).map(escapeForPattern);
  return new RegExp(`(?:${longestFirst.join('|')})${AFTER}`, 'gu');
}

const linkTo = (href: string, name: string): Link => ({
  type: 'link',
  url: href,
  children: [{ type: 'text', value: name }],
});

/** A text with its mentions as links, or null when it holds none. */
function linkMentions(text: string, pattern: RegExp, hrefs: ReadonlyMap<string, string>): PhrasingContent[] | null {
  const nodes: PhrasingContent[] = [];
  let cursor = 0;
  for (const { 0: name, index } of text.matchAll(pattern)) {
    if (CONTINUES_BEFORE.test(text.slice(Math.max(0, index - 2), index))) continue;
    if (index > cursor) nodes.push({ type: 'text', value: text.slice(cursor, index) });
    nodes.push(linkTo(hrefs.get(name) as string, name));
    cursor = index + name.length;
  }
  if (nodes.length === 0) return null;
  if (cursor < text.length) nodes.push({ type: 'text', value: text.slice(cursor) });
  return nodes;
}

const isLinkOpening = (node: Nodes) => node.type === 'html' && /^<a[\s>]/i.test(node.value);
const HOLDS_NO_MENTION: ReadonlySet<string> = new Set(['link', 'linkReference', 'image', 'definition', 'code', 'html']);

export function remarkLinkRepeatedNames({ names }: { names: readonly LinkedName[] }) {
  const hrefs = new Map(names.map(({ name, href }) => [name, href]));
  const pattern = hrefs.size > 0 ? patternOf(hrefs.keys()) : null;
  return (tree: Root) => {
    if (!pattern) return;
    const replacements: Array<{ parent: Parent; index: number; nodes: PhrasingContent[] }> = [];
    visit(tree, (node: Nodes, index, parent) => {
      if (HOLDS_NO_MENTION.has(node.type)) return 'skip';
      if (!parent || index === undefined) return undefined;
      // A link written as raw HTML is three nodes: its words sit beside its tags.
      if ((parent.children as Nodes[]).some(isLinkOpening)) return undefined;
      if (node.type === 'text') {
        const nodes = linkMentions(node.value, pattern, hrefs);
        if (nodes) replacements.push({ parent, index, nodes });
      } else if (node.type === 'inlineCode') {
        const href = hrefs.get(node.value);
        if (href) replacements.push({ parent, index, nodes: [linkTo(href, node.value)] });
      }
      return undefined;
    });
    // Last first, so no replacement moves an index still to be used.
    for (const { parent, index, nodes } of replacements.reverse())
      parent.children.splice(index, 1, ...(nodes as never[]));
  };
}
