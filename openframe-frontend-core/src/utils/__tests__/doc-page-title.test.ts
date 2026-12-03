import { describe, expect, it } from 'vitest';
import type { DocContent } from '../../types/doc-source';
import { documentPageTitle, frontmatterTitle, isOwnDocument, withoutTitleHeading } from '../doc-page-title';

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

  it('is the title a Mermaid diagram states in its frontmatter', () => {
    const diagram = doc(
      '---\ntitle: "Architecture Diagram"\n---\ngraph TB\n  A --> B',
      'repo/diagrams/architecture-diagram.mmd',
    );
    const node = {
      type: 'file' as const,
      path: 'repo/diagrams/architecture-diagram.mmd',
      name: 'Architecture diagram',
    };
    expect(documentPageTitle(diagram, node)).toBe('Architecture Diagram');
  });

  it('prefers the frontmatter title to the first heading', () => {
    const content = doc('---\ntitle: Getting Started\n---\n# Welcome', file.path, [
      { id: 'a', title: 'Welcome', level: 1 },
    ]);
    expect(documentPageTitle(content, file)).toBe('Getting Started');
  });

  it('is nothing before anything is known', () => {
    expect(documentPageTitle(null, null)).toBeUndefined();
  });
});

describe('a document whose leading heading heads the page', () => {
  it('leaves that heading out of its body and its section list', () => {
    const content = doc('---\ndescription: x\n---\n\n# Set up\n\n## Install\n', file.path, [
      { id: 'set-up', title: 'Set up', level: 1 },
      { id: 'install', title: 'Install', level: 2 },
    ]);
    const shown = withoutTitleHeading(content);
    expect(shown.content).toBe('---\ndescription: x\n---\n\n\n## Install\n');
    expect(shown.sections.map(s => s.id)).toEqual(['install']);
  });

  it('keeps a heading that does not open the document', () => {
    const content = doc('Intro text\n\n# Set up\n', file.path, [{ id: 'set-up', title: 'Set up', level: 1 }]);
    expect(withoutTitleHeading(content)).toBe(content);
  });
});

describe('a frontmatter title', () => {
  it('is read from a leading block, quotes removed', () => {
    expect(frontmatterTitle("---\nconfig:\n  theme: dark\ntitle: 'Data Flow'\n---\ngraph TB")).toBe('Data Flow');
  });

  it('is nothing without a leading block or a title in it', () => {
    expect(frontmatterTitle('graph TB\ntitle: x')).toBeUndefined();
    expect(frontmatterTitle('---\nconfig: {}\n---\n# x')).toBeUndefined();
    expect(frontmatterTitle('---\ntitle: x')).toBeUndefined();
  });

  it('keeps a different first heading in the body', () => {
    const content = doc('---\ntitle: Getting Started\n---\n# Welcome\n\nText', file.path, [
      { id: 'a', title: 'Welcome', level: 1 },
    ]);
    expect(withoutTitleHeading(content)).toBe(content);
  });
});
