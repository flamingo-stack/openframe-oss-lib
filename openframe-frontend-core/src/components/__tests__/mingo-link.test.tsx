import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { seeHowAgentFixesLabel } from '../../utils/security-story-copy';
import { AgentIdentityProvider } from '../agent-identity';
import { MingoLink } from '../mingo-link';
import { LoadingScope } from '../ui/loading-scope';

const identity = (agentName: string) => ({ mingo: { name: 'mingo', agentName } });

describe('MingoLink', () => {
  it('names the assistant as its identity does', () => {
    const { rerender } = render(
      <AgentIdentityProvider icons={identity('Mingo')}>
        <MingoLink href="/stories/a#story-agent">{seeHowAgentFixesLabel}</MingoLink>
      </AgentIdentityProvider>,
    );
    const link = screen.getByRole('link', { name: 'See how Mingo fixes it' });
    expect(link).toHaveAttribute('href', '/stories/a#story-agent');
    expect(link).toHaveAttribute('data-accent', 'mingo');
    // Its own width: a column stretches a link without one, and centres its words.
    expect(link).toHaveClass('w-fit');
    rerender(
      <AgentIdentityProvider icons={identity('Bingo')}>
        <MingoLink href="/stories/a#story-agent">{seeHowAgentFixesLabel}</MingoLink>
      </AgentIdentityProvider>,
    );
    expect(screen.getByRole('link', { name: 'See how Bingo fixes it' })).toBeInTheDocument();
  });

  it('draws the mark its identity holds: its glyph, another one, or an uploaded picture', async () => {
    const markup = async (icon: object, drawn: string) => {
      const { container, unmount } = render(
        <AgentIdentityProvider icons={{ mingo: { agentName: 'Mingo', ...icon } }}>
          <MingoLink href="/a">Launch OpenFrame</MingoLink>
        </AgentIdentityProvider>,
      );
      // A named glyph's code is loaded when it is first drawn.
      await waitFor(() => expect(container.innerHTML).toContain(drawn));
      const html = container.innerHTML;
      unmount();
      return html;
    };
    const glyph = await markup({ name: 'mingo' }, '<path');
    expect(await markup({ name: 'shield' }, '<path')).not.toBe(glyph);
    expect(await markup({ url: 'https://example.com/mingo.png' }, 'mingo.png')).not.toContain('<svg');
    expect(await markup({}, 'Launch OpenFrame')).not.toContain('<svg');
  });

  it('is a button when it only acts', () => {
    const launch = vi.fn();
    render(
      <AgentIdentityProvider icons={identity('Mingo')}>
        <MingoLink onClick={launch}>Launch OpenFrame</MingoLink>
      </AgentIdentityProvider>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Launch OpenFrame' }));
    expect(launch).toHaveBeenCalledOnce();
  });

  it('offers nothing to press until the name is read, or while its page loads', () => {
    render(
      <>
        <AgentIdentityProvider icons={{}}>
          <MingoLink href="/a">{seeHowAgentFixesLabel}</MingoLink>
        </AgentIdentityProvider>
        <AgentIdentityProvider icons={identity('Mingo')}>
          <LoadingScope loading>
            <MingoLink href="/b">Launch OpenFrame</MingoLink>
          </LoadingScope>
        </AgentIdentityProvider>
      </>,
    );
    expect(screen.queryByRole('link')).toBeNull();
    expect(screen.queryByText('Launch OpenFrame')).toBeNull();
  });
});
