import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../../contexts/chat-runtime-context';
import { makeEmbedderComposeContentUrl } from '../../../../utils/content-href';
import { StorySoftware } from '../security-story-software';
import { STORY } from './fixtures';

describe('StorySoftware', () => {
  it('names each product, and nothing else', () => {
    const { container } = render(<StorySoftware software={STORY.software} />);
    expect(screen.getByRole('heading', { name: 'SharePoint Server' })).toBeInTheDocument();
    expect(container).toHaveTextContent(/^SharePoint Server$/);
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
  });

  it("links a product the directory lists to its page, through the host's own navigation", () => {
    const openExternal = vi.fn();
    const runtime = {
      endpoints: {},
      source: 'site-a',
      navigation: { mode: 'host', navigate: vi.fn(() => true), openExternal },
      composeContentUrl: makeEmbedderComposeContentUrl({ contentOrigin: 'https://hub.test', routes: {} }),
    } as unknown as ChatRuntime;
    const url = 'https://directory.test/vendor/keycloak';
    render(
      <ChatRuntimeContext.Provider value={runtime}>
        <StorySoftware software={[...STORY.software, { vendorId: 2, name: 'Keycloak', url }]} />
      </ChatRuntimeContext.Provider>,
    );
    const link = screen.getByRole('link', { name: 'Keycloak' });
    expect(screen.getAllByRole('link')).toEqual([link]);
    expect(link).toHaveAttribute('href', url);
    expect(link).toHaveAttribute('target', '_blank');
    expect(fireEvent.click(link)).toBe(false);
    expect(openExternal).toHaveBeenCalledWith(url);
  });
});
