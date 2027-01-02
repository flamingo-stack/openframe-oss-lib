import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { SecurityStory, SecurityStoryCve } from '../../../../types/security-story';
import type { PageShare } from '../../../../utils/social-platforms';
import { AgentIdentityProvider } from '../../../agent-identity';
import { SecurityStoryCvePage } from '../security-story-cve-page';
import { SecurityStoryDetailPage } from '../security-story-detail-page';
import { STORY } from './fixtures';

const SHARE: PageShare = {
  networks: [{ platform: 'whatsapp', name: 'WhatsApp', urlPattern: 'https://wa.me/?text={title}%20{url}' }],
  feed: { platform: 'rss', label: 'Stories RSS', href: '/stories/rss.xml' },
};
const WHATSAPP = { name: 'Share on WhatsApp' };

const story = (data: SecurityStory, share?: PageShare) => (
  <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo' } }}>
    <SecurityStoryDetailPage
      initialData={data}
      host={{ downloadUrl: 'https://f.test/download', sourceTag: 'site-a', share }}
      relatedContent={<p>Related</p>}
    />
  </AgentIdentityProvider>
);

const CVE: SecurityStoryCve = {
  cveId: 'CVE-2020-15175',
  words: {
    title: 'CVE-2020-15175 in GLPI: who is affected',
    description: '',
    heading: 'CVE-2020-15175',
    lead: 'An outsider can delete a file.',
    software: 'GLPI',
    assigner: null,
    fix: 'Update GLPI.',
    affected: [],
    fixedIn: [],
    notAffected: null,
    advisories: [],
    lastChecked: null,
  },
  listings: [],
  stories: [],
  storyCount: 0,
  inRecap: [],
  record: null,
  epss: null,
  nvd: null,
};
const cve = (data: SecurityStoryCve, share?: PageShare) => (
  <SecurityStoryCvePage initialData={data} share={share} relatedContent={<p>Related</p>} />
);

/** Whether `a` comes before `b` on the page. */
const before = (a: Element, b: Element) =>
  (a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING) === Node.DOCUMENT_POSITION_FOLLOWING;

describe('sharing a story', () => {
  it('stands right under the fix card, before the next section', () => {
    render(story(STORY, SHARE));
    const card = screen.getByRole('complementary', { name: 'What to do now' });
    const button = screen.getByRole('button', WHATSAPP);
    expect(card).not.toContainElement(button);
    expect(before(card, button)).toBe(true);
    expect(before(button, screen.getByRole('heading', { name: /Who this affects/ }))).toBe(true);
    expect(screen.getByRole('link', { name: 'Stories RSS' })).toHaveAttribute('href', '/stories/rss.xml');
  });

  it('is not offered on a host that does not share, or for a withdrawn story', () => {
    const { rerender } = render(story(STORY));
    expect(screen.queryByRole('button', WHATSAPP)).toBeNull();
    rerender(story({ ...STORY, withdrawn: true }, SHARE));
    expect(screen.getByText('Withdrawn.')).toBeInTheDocument();
    expect(screen.queryByRole('button', WHATSAPP)).toBeNull();
  });
});

describe('sharing a CVE', () => {
  afterEach(() => void vi.unstubAllGlobals());

  it('stands between the fix, or the lead where there is none, and how serious it is', () => {
    const { rerender } = render(cve(CVE, SHARE));
    const serious = screen.getByRole('heading', { name: /How serious it is/ });
    expect(before(screen.getByText('Update GLPI.'), screen.getByRole('button', WHATSAPP))).toBe(true);
    expect(before(screen.getByRole('button', WHATSAPP), serious)).toBe(true);
    rerender(cve({ ...CVE, words: { ...CVE.words, fix: null } }, SHARE));
    expect(before(screen.getByText(CVE.words.lead), screen.getByRole('button', WHATSAPP))).toBe(true);
    expect(before(screen.getByRole('button', WHATSAPP), serious)).toBe(true);
  });

  it('shares the title that names the software, not the bare number of the heading', () => {
    const open = vi.fn<typeof window.open>(() => null);
    vi.stubGlobal('open', open);
    render(cve(CVE, SHARE));
    fireEvent.click(screen.getByRole('button', WHATSAPP));
    expect(new URL(String(open.mock.calls[0][0])).searchParams.get('text')).toContain(CVE.words.title);
  });

  it('is not offered on a host that does not share, or for a rejected CVE', () => {
    const { rerender } = render(cve(CVE));
    expect(screen.queryByRole('button', WHATSAPP)).toBeNull();
    const rejected: SecurityStoryCve['record'] = {
      state: 'rejected',
      publishedAt: null,
      updatedAt: null,
      assigner: null,
      description: null,
      cvss: [],
      ssvc: null,
      weaknesses: [],
      affected: [],
      references: [],
    };
    rerender(cve({ ...CVE, record: rejected }, SHARE));
    expect(screen.queryByRole('button', WHATSAPP)).toBeNull();
  });
});
