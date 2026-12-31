import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { commandOf } from '../../../../app-links/command';
import { type AppLink, parseAppLink } from '../../../../app-links/link';
import { type ChatRuntime, ChatRuntimeContext } from '../../../../contexts/chat-runtime-context';
import { AgentIdentityProvider } from '../../../agent-identity';
import { FixWithMingoDialog } from '../fix-with-mingo-dialog';
import { STORY } from './fixtures';

function draw({ withRuntime = true } = {}) {
  const onClose = vi.fn();
  const openExternal = vi.fn();
  const runtime = { endpoints: {}, navigation: { mode: 'host', openExternal } } as unknown as ChatRuntime;
  render(
    <ChatRuntimeContext.Provider value={withRuntime ? runtime : null}>
      <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo' } }}>
        <FixWithMingoDialog
          open
          onClose={onClose}
          story={STORY}
          priceLine="Free for 14 days, then $1 per computer a month."
          trialDays={14}
          downloadUrl="https://f.test/download"
          sourceTag="site-a"
        />
      </AgentIdentityProvider>
    </ChatRuntimeContext.Provider>,
  );
  return { onClose, openExternal };
}

describe('FixWithMingoDialog', () => {
  it('offers getting OpenFrame and opening it side by side, each with its line', () => {
    draw();
    expect(screen.getByRole('link', { name: 'Try OpenFrame free' })).toBeInTheDocument();
    expect(
      screen.getByText('New to OpenFrame? Download it and set it up first. Free for 14 days.'),
    ).toBeInTheDocument();
    expect(screen.getByText(/^Already use OpenFrame\? Mingo opens with/)).toBeInTheDocument();
  });

  it('opens OpenFrame with one link on every device, the story’s command in it', () => {
    draw();
    const launch = screen.getByRole('link', { name: 'Launch OpenFrame' });
    const link = parseAppLink(launch.getAttribute('href')) as AppLink;
    expect(link.source).toBe('site-a');
    expect(commandOf(link)).toBe(STORY.script?.command);
    // The story stays open behind it.
    expect(launch).toHaveAttribute('target', '_blank');
  });

  it('is an ordinary link on a page with no chat runtime', () => {
    draw({ withRuntime: false });
    const launch = screen.getByRole('link', { name: 'Launch OpenFrame' });
    expect(parseAppLink(launch.getAttribute('href'))?.address).toMatch(/^\/ai\/playbook\?/);
    expect(launch).toHaveAttribute('target', '_blank');
  });

  it('hands the link to the host, which opens it in place inside OpenFrame', () => {
    const { openExternal } = draw();
    const launch = screen.getByRole('link', { name: 'Launch OpenFrame' });
    fireEvent.click(launch);
    expect(openExternal).toHaveBeenCalledWith(launch.getAttribute('href'));
  });

  it.each(['My IT provider runs our computers', 'Email these steps to my IT person', 'Send this check to my computer'])(
    'always offers: %s',
    name => {
      draw();
      expect(screen.getByRole('link', { name })).toBeInTheDocument();
    },
  );

  it('shows its close button on a phone, where nothing else in it closes it', () => {
    const { onClose } = draw();
    const button = screen.getByRole('button', { name: 'Close' });
    expect(button).not.toHaveClass('hidden');
    fireEvent.click(button);
    expect(onClose).toHaveBeenCalledOnce();
  });

  it('closes on Escape', () => {
    const { onClose } = draw();
    fireEvent.keyDown(document, { key: 'Escape' });
    expect(onClose).toHaveBeenCalledOnce();
  });
});
