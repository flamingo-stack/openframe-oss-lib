import { describe, expect, it } from 'vitest';
import type { DocContent } from '../../types/doc-source';
import { documentPageTitle, isOwnDocument, isSelectedDocument, withoutTitleHeading } from '../doc-page-title';

const doc = (content: string, path = 'repo/guides/setup', sections: DocContent['sections'] = []): DocContent => ({
  content,
  path,
  sections,
});
const file = { type: 'file' as const, path: 'repo/guides/setup', name: 'Setup' };
const folder = { type: 'folder' as const, path: 'repo/reference/utils-latch', name: 'Utils Latch' };

describe("a docs page's heading", () => {
  it("is the document's first level-1 heading", () => {
    const content = doc('# Set up OpenFrame\n\nText', file.path, [{ id: 'a', title: 'Set up OpenFrame', level: 1 }]);
    expect(documentPageTitle(content, file)).toBe('Set up OpenFrame');
  });

  it("is the tree's name for a document with no level-1 heading", () => {
    const content = doc('## Quick Start', file.path, [{ id: 'a', title: 'Quick Start', level: 2 }]);
    expect(documentPageTitle(content, file)).toBe('Setup');
  });

  it("is a folder's own name when it shows another document's body", () => {
    const child = doc('# Child', 'repo/reference/utils-latch/sub/child', [{ id: 'a', title: 'Child', level: 1 }]);
    expect(documentPageTitle(child, folder)).toBe('Utils Latch');
  });

  it("is a folder's own document's heading (its README or the document named after it)", () => {
    const own = doc('# Latch', 'repo/reference/utils-latch/utils-latch', [{ id: 'a', title: 'Latch', level: 1 }]);
    expect(isOwnDocument(folder, own.path)).toBe(true);
    expect(isOwnDocument(folder, 'repo/reference/utils-latch/README.md')).toBe(true);
    expect(documentPageTitle(own, folder)).toBe('Latch');
  });

  it('is nothing before anything is known', () => {
    expect(documentPageTitle(null, null)).toBeUndefined();
  });
});

describe('a document whose leading heading heads the page', () => {
  it('leaves that heading out of its body and its section list', () => {
    const content = doc('---\ntitle: x\n---\n\n# Set up\n\n## Install\n', file.path, [
      { id: 'set-up', title: 'Set up', level: 1 },
      { id: 'install', title: 'Install', level: 2 },
    ]);
    const shown = withoutTitleHeading(content);
    expect(shown.content).toBe('---\ntitle: x\n---\n\n\n## Install\n');
    expect(shown.sections.map(s => s.id)).toEqual(['install']);
  });

  it('keeps a heading that does not open the document', () => {
    const content = doc('Intro text\n\n# Set up\n', file.path, [{ id: 'set-up', title: 'Set up', level: 1 }]);
    expect(withoutTitleHeading(content)).toBe(content);
  });
});

describe("a folder's own document", () => {
  it("is its index served under the folder's own path (the docs API answers `repo` for `repo/README.md`)", () => {
    const repo = { type: 'folder' as const, path: 'openframe-cli', name: 'OpenFrame CLI' };
    const readme = doc('# Project Documentation', 'openframe-cli', [
      { id: 'a', title: 'Project Documentation', level: 1 },
    ]);
    expect(isOwnDocument(repo, 'openframe-cli')).toBe(true);
    expect(documentPageTitle(readme, repo)).toBe('Project Documentation');
  });
});

describe('the content read', () => {
  const security = { type: 'file' as const, path: 'repo/security.md', name: 'Security' };

  it("is the selected node's when it is that document, addressed with or without its extension", () => {
    expect(isSelectedDocument(security, 'repo/security.md')).toBe(true);
    expect(isSelectedDocument(security, 'repo/security')).toBe(true);
  });

  it("is a folder's when it is the folder's own or any document under it", () => {
    expect(isSelectedDocument(folder, 'repo/reference/utils-latch')).toBe(true);
    expect(isSelectedDocument(folder, 'repo/reference/utils-latch/sub/child.md')).toBe(true);
  });

  it("is not the selected node's right after a click, while the previous document is still held", () => {
    expect(isSelectedDocument(security, 'repo/development/setup')).toBe(false);
    expect(isSelectedDocument(folder, 'repo/reference/other')).toBe(false);
  });

  it('is taken as the selection before the tree is read', () => {
    expect(isSelectedDocument(null, 'anything')).toBe(true);
  });
});
