/**
 * Shared document path utilities.
 * Single source of truth for path/slug operations used by all doc-source viewers
 * (knowledge base, data room, future), and for the ONE way a doc's tree path is carried in a route, a host's own docs
 * route included: encoded segment by segment (`docRoutePath`, read back by `docTreePathOfRoute`). The hub's doc mappers and the lib's resolvers import them from
 * here.
 */

import { DEFAULT_FOLDER_INDEX_FILE, stripFolderIndexFromPath } from './doc-tree-nav';
import { titleCaseFromSlug } from './format';

/**
 * Convert a document name to a URL-safe path slug.
 * Used when creating, moving, or renaming documents.
 * e.g., "Investor Thesis" → "investor-thesis"
 */
export function toDocSlug(name: string): string {
  return name.trim().toLowerCase().replace(/\s+/g, '-');
}

/**
 * Convert a full document path to a DOM-safe node ID.
 * Used for tree node IDs and sidebar expand/collapse state.
 * e.g., "legal/cap-table/safe.md" → "legal-cap-table-safe.md"
 */
export function pathToNodeId(path: string): string {
  return path.replace(/[/\s]/g, '-').toLowerCase();
}

/**
 * Normalize a raw URL path from a route handler.
 * Strips folder-index suffixes (default README.md) and lowercases segments.
 * Used by both data-room and knowledge-base [...path] route handlers.
 */
export function normalizeDocPath(segments: string[], folderIndexFile: string = DEFAULT_FOLDER_INDEX_FILE): string {
  // A route hands its segments over as the address carries them, still encoded (`execution%20history%20tests`),
  // while the tree keys the decoded name: read them back the way `docRoutePath` wrote them, or every document whose
  // name holds a space answers 404.
  // Lowercase BOTH sides BEFORE comparison so paths from URL segments
  // (`readme.md`) and the canonical folder-index constant (`README.md`)
  // strip uniformly. Lowercasing only at the end (the previous shape) left
  // lowercase URL inputs unstripped → bogus content lookups.
  const lowerPath = decodeDocRoutePath(segments?.join('/') || '').toLowerCase();
  const lowerIndex = folderIndexFile.toLowerCase();

  const suffix = `/${lowerIndex}`;
  if (lowerPath.endsWith(suffix)) return lowerPath.slice(0, -suffix.length);
  if (lowerPath === lowerIndex) return '';
  return lowerPath;
}

/** A path segment as an address carries it: `encodeURI`, the exact inverse of the `decodeURI` that
 *  `docTreePathOfRoute` reads it back with (`encodeURIComponent` would leave `@ & + , : = $ ;` encoded there, and the
 *  document would miss its tree node). `?` and `#` would start a query or a fragment, so they are written out too. */
function encodeDocPathSegment(segment: string): string {
  return encodeURI(segment).replace(/[?#]/g, char => encodeURIComponent(char));
}

/**
 * `/a/b` from `a`, `/a/`, `a/b/`: a viewer route and a doc's tree path joined into the doc's address, with no regex (a
 * slash-trimming regex is CodeQL's js/polynomial-redos). A doc's path is data: each segment is encoded, and one that
 * would climb out of the route goes.
 */
export function docRoutePath(...parts: string[]): string {
  const segments = parts
    .flatMap(part => part.split('/'))
    .filter(segment => segment && segment !== '.' && segment !== '..');
  return `/${segments.map(encodeDocPathSegment).join('/')}`;
}

/** The tree path a route's tail names (`docRoutePath`'s inverse): no query or fragment, and decoded as the tree keys it. */
export function docTreePathOfRoute(tail: string): string {
  return decodeDocRoutePath(tail.split(/[?#]/, 1)[0]);
}

/** A route path decoded as `encodeDocPathSegment` encoded it (`decodeURI`); a malformed escape is kept as written. */
function decodeDocRoutePath(path: string): string {
  try {
    return decodeURI(path);
  } catch {
    return path;
  }
}

/** A folder as a reader sees it: `getting-started` is "Getting Started". */
export function docFolderName(segment: string): string {
  return titleCaseFromSlug(segment.replace(/[-_\s]+/g, '-'), '-');
}

/**
 * The folders a document sits in, outermost first, each with its own page: the levels between the docs' landing and the
 * document in its breadcrumbs. A folder's own page (its README, or a document named as its folder, `cli/cli.md`) IS
 * that folder, so it is not a level above itself.
 */
export function docFolderLevels(
  path: string,
  baseRoute: string,
  folderIndexFile = DEFAULT_FOLDER_INDEX_FILE,
): { label: string; href: string }[] {
  const folders = stripFolderIndexFromPath(path, folderIndexFile).split('/').filter(Boolean);
  const own = folders.pop();
  if (own !== undefined && own === `${folders[folders.length - 1]}.md`) folders.pop();
  return folders.map((folder, i) => ({
    label: docFolderName(folder),
    href: docRoutePath(baseRoute, ...folders.slice(0, i + 1)),
  }));
}
