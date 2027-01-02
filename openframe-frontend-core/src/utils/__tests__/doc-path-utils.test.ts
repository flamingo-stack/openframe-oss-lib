import { describe, expect, it } from 'vitest';
import { docFolderLevels, docRoutePath, docTreePathOfRoute, normalizeDocPath } from '../doc-path-utils';

describe('docFolderLevels', () => {
  it('names the folders above a document, each with its own page', () => {
    expect(docFolderLevels('openframe-cli/getting-started/quick-start.md', '/knowledge-base')).toEqual([
      { label: 'Openframe Cli', href: '/knowledge-base/openframe-cli' },
      { label: 'Getting Started', href: '/knowledge-base/openframe-cli/getting-started' },
    ]);
  });

  it("puts a folder's own page under the folders above it, never under itself", () => {
    const parent = [{ label: 'Docs', href: '/kb/docs' }];
    expect(docFolderLevels('docs/cli', '/kb')).toEqual(parent);
    expect(docFolderLevels('docs/cli/README.md', '/kb')).toEqual(parent);
    expect(docFolderLevels('docs/cli/cli.md', '/kb')).toEqual(parent);
  });

  it('knows a folder page by the index file its host names', () => {
    expect(docFolderLevels('docs/cli/index.md', '/kb', 'index.md')).toEqual([{ label: 'Docs', href: '/kb/docs' }]);
  });

  it('has none for the landing and for a document at the root', () => {
    expect(docFolderLevels('README.md', '/kb')).toEqual([]);
    expect(docFolderLevels('setup.md', '/kb')).toEqual([]);
  });
});

describe('doc path rules', () => {
  it('a hostile tree path stays inside the docs route, and starts no query', () => {
    expect(docRoutePath('/kb', '../../etc/passwd?x=1')).toBe('/kb/etc/passwd%3Fx=1');
    expect(docRoutePath('/kb', 'docs/./setup guide.md')).toBe('/kb/docs/setup%20guide.md');
  });

  it("joins a viewer's route and a tree path into the doc's address, segment by segment", () => {
    expect(docRoutePath('/knowledge-base/', 'docs/setup.md')).toBe('/knowledge-base/docs/setup.md');
    expect(docRoutePath('/kb', 'a b/@c+d.md')).toBe('/kb/a%20b/@c+d.md');
    expect(docRoutePath('/kb', '../x/./y?#z')).toBe('/kb/x/y%3F%23z');
  });

  it('reads the tree path back from a route tail', () => {
    for (const path of ['docs/setup.md', 'a b/@c+d.md', 'ünï/çode.md']) {
      const route = docRoutePath('/kb', path);
      expect(docTreePathOfRoute(route.slice('/kb/'.length))).toBe(path);
    }
    expect(docTreePathOfRoute('docs/setup.md?tab=1#h')).toBe('docs/setup.md');
    expect(docTreePathOfRoute('bad%zz')).toBe('bad%zz');
  });

  it("reads a route handler's still-encoded segments back to the tree path its link was built from", () => {
    const route = docRoutePath('/kb', 'tests/Execution History Tests');
    const segments = route.slice('/kb/'.length).split('/');
    expect(normalizeDocPath(segments)).toBe('tests/execution history tests');
    expect(normalizeDocPath(['a%20b', 'README.md'])).toBe('a b');
    expect(normalizeDocPath(['bad%zz'])).toBe('bad%zz');
  });
});
