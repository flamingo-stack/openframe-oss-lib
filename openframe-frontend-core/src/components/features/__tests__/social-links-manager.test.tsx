import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { SocialLinksManager } from '../social-links-manager';

const platforms = [
  { id: '1', name: 'linkedin', display_name: 'LinkedIn', icon_name: 'LinkedInIcon', enabled: true },
  { id: '2', name: 'github', display_name: 'GitHub', icon_name: 'Github', enabled: true },
];
const links = [
  { platform: 'linkedin', url: 'me' },
  { platform: 'github', url: 'octocat', visibility: 'internal' as const },
];

describe('SocialLinksManager', () => {
  it('adds a link on the first network, changes one and removes one, leaving the others as they are', () => {
    const onChange = vi.fn();
    render(<SocialLinksManager links={links} onChange={onChange} platforms={platforms} />);
    fireEvent.click(screen.getByRole('button', { name: 'Add Social Link' }));
    expect(onChange).toHaveBeenLastCalledWith([...links, { platform: 'linkedin', url: '' }]);
    fireEvent.change(screen.getByLabelText('LinkedIn address'), { target: { value: 'you' } });
    expect(onChange).toHaveBeenLastCalledWith([{ platform: 'linkedin', url: 'you' }, links[1]]);
    fireEvent.click(screen.getByRole('button', { name: 'Remove LinkedIn' }));
    expect(onChange).toHaveBeenLastCalledWith([links[1]]);
  });

  it('asks who sees a link unless the host says every link is public', () => {
    const { rerender } = render(<SocialLinksManager links={links} onChange={() => {}} platforms={platforms} />);
    expect(screen.getAllByLabelText('Social link visibility')).toHaveLength(2);
    rerender(<SocialLinksManager links={links} onChange={() => {}} platforms={platforms} showVisibility={false} />);
    expect(screen.queryByLabelText('Social link visibility')).toBeNull();
  });

  it('says what is wrong with a link under it', () => {
    render(
      <SocialLinksManager
        links={links}
        onChange={() => {}}
        platforms={platforms}
        errorOf={link => (link.platform === 'github' ? 'Not a GitHub address' : undefined)}
      />,
    );
    expect(screen.getByText('Not a GitHub address')).toBeTruthy();
  });

  it("draws the network's own icon when the host names one we do not have", async () => {
    // An icon's drawing arrives after the first paint, so each is waited for.
    const drawn = async (icon_name: string) => {
      const list = platforms.map(p => ({ ...p, icon_name }));
      const { baseElement, unmount } = render(
        <SocialLinksManager links={links} onChange={() => {}} platforms={list} />,
      );
      const first = () => baseElement.innerHTML.match(/<svg.*?<\/svg>/)?.[0];
      await waitFor(() => expect(first()).toContain('<path'));
      const icon = first();
      unmount();
      return icon;
    };
    const own = await drawn('');
    expect(await drawn('NoSuchGlyph')).toBe(own);
    expect(await drawn('website')).not.toBe(own);
  });
});
