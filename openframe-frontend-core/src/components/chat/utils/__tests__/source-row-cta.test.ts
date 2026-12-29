import { describe, expect, it, vi } from 'vitest';
import type { ComposeContentUrl } from '../../../../utils/content-href';
import { resolveSourceRowCTA } from '../source-row-cta';

/**
 * Every row's address is the server's (`externalUrl`), or the host's own rule for it (`composeContentUrl`: the hub's).
 * The lib builds none, so a record on the platform the chat runs on cannot open another deployment of it
 * (CU-17tkuw61kfy: a doc card on the openframe preview opened production hub.openframe.ai).
 */
describe('resolveSourceRowCTA: where a row opens', () => {
  const recordRow = {
    documentType: 'blog_post',
    id: '42',
    title: 'A post',
    externalUrl: 'https://www.flamingo.run/blog/a-post',
    targetPlatform: 'flamingo',
  };
  const docRow = {
    documentType: 'markdown',
    id: 'getting-started/install.md',
    title: 'Install guide',
    path: 'getting-started/install.md',
    externalUrl: 'https://hub.openframe.ai/knowledge-base/getting-started/install.md',
  };

  it("is the server's address, for a record and a document alike, naming no platform", () => {
    expect(resolveSourceRowCTA(recordRow, {})).toMatchObject({ href: recordRow.externalUrl, targetPlatform: null });
    expect(resolveSourceRowCTA(docRow, {})).toMatchObject({ href: docRow.externalUrl, targetPlatform: null });
  });

  it("asks the host's own rule, by the canonical type", () => {
    const composeContentUrl = vi.fn<ComposeContentUrl>(() => ({ href: '/blog/a-post', targetPlatform: 'flamingo' }));
    const post = resolveSourceRowCTA({ ...recordRow, documentType: 'blog_post_existing' }, { composeContentUrl });
    expect(composeContentUrl).toHaveBeenCalledWith({
      type: 'blog_post',
      identifier: '42',
      externalUrl: recordRow.externalUrl,
      targetPlatform: 'flamingo',
    });
    expect(post).toMatchObject({ href: '/blog/a-post', targetPlatform: 'flamingo' });
  });

  it('a row with no address has no link, whatever the host has, and is still askable', () => {
    const composeContentUrl = vi.fn<ComposeContentUrl>();
    for (const ctx of [{}, { composeContentUrl }]) {
      expect(resolveSourceRowCTA({ ...docRow, externalUrl: null }, ctx)).toMatchObject({ href: null, askable: true });
    }
    expect(composeContentUrl).not.toHaveBeenCalled();
  });
});
