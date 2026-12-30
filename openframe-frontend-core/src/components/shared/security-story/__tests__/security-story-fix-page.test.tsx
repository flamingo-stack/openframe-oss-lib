import { fireEvent, render, screen, within } from '@testing-library/react';
import { beforeAll, describe, expect, it, vi } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../../contexts/chat-runtime-context';
import type { SecurityStoryFixExample } from '../../../../types/security-story';
import { AgentIdentityProvider } from '../../../agent-identity';
import { SecurityStoryFixPage } from '../security-story-fix-page';
import { FIX_EXAMPLES, STORY } from './fixtures';

// The chat plays only on screen; a test's page has no screen.
vi.mock('../../../../hooks/ui/use-in-view', () => ({ useInView: () => ({ ref: () => undefined, inView: true }) }));

/** The window opens OpenFrame through the host's navigation. */
const RUNTIME = { endpoints: {}, navigation: { mode: 'host' } } as unknown as ChatRuntime;

const draw = (examples: readonly SecurityStoryFixExample[] = FIX_EXAMPLES) =>
  render(
    <ChatRuntimeContext.Provider value={RUNTIME}>
      <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo' } }}>
        <SecurityStoryFixPage
          story={STORY}
          storyHref="/stories/a"
          examples={examples}
          host={{ downloadUrl: 'https://f.test/download', sourceTag: 'site-a', disclosure: 'Works without it.' }}
        />
      </AgentIdentityProvider>
    </ChatRuntimeContext.Provider>,
  );

describe('SecurityStoryFixPage', () => {
  // The chat's own code loads on demand: fetched here, so no test waits on it.
  beforeAll(async () => void (await import('../../../chat/demo-conversation-player')));

  it('names the story’s first product, says the examples are examples, and leads back to the story', () => {
    draw();
    const [product] = STORY.softwareNames;
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(`How Mingo fixes ${product}`);
    expect(screen.getByRole('link', { name: product })).toHaveAttribute('href', '/stories/a');
    expect(screen.getByText('These are examples, not real customers.')).toBeInTheDocument();
    expect(screen.getByText(/^Three examples of what you can ask/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to the story' })).toHaveAttribute('href', '/stories/a');
  });

  it('leads on with the accent button, after the outlined way back', () => {
    draw();
    const back = screen.getByRole('link', { name: 'Back to the story' });
    const on = screen.getByRole('button', { name: 'Try Mingo in OpenFrame' });
    expect(on).toHaveClass('bg-ods-accent');
    expect(back).not.toHaveClass('bg-ods-accent');
    expect(back.compareDocumentPosition(on)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
  });

  it('opens the Fix window from "Try Mingo in OpenFrame"', () => {
    draw();
    fireEvent.click(screen.getByRole('button', { name: 'Try Mingo in OpenFrame' }));
    expect(within(screen.getByRole('dialog')).getByRole('link', { name: 'Try OpenFrame free' })).toBeInTheDocument();
  });

  it('opens an example with the arrows, Home and End, one stop for Tab, and names the panel by it', () => {
    draw();
    const tabs = () => screen.getAllByRole('tab');
    const open = () => tabs().findIndex(tab => tab.getAttribute('aria-selected') === 'true');
    expect(open()).toBe(0);
    fireEvent.keyDown(tabs()[0], { key: 'ArrowDown' });
    expect(open()).toBe(1);
    expect(tabs()[1]).toHaveFocus();
    fireEvent.keyDown(tabs()[1], { key: 'End' });
    expect(open()).toBe(2);
    fireEvent.keyDown(tabs()[2], { key: 'Home' });
    expect(open()).toBe(0);
    expect(tabs().map(tab => tab.tabIndex)).toEqual([0, -1, -1]);
    expect(screen.getByRole('tabpanel')).toHaveAttribute('aria-labelledby', tabs()[0].id);
  });

  it('plays only the open example, and says by name who asked and who said yes', async () => {
    draw();
    const panel = within(screen.getByRole('tabpanel'));
    expect(
      panel.getByText('6 minutes. Asked by Nora Quill, office manager. Approved by Theo Marsh, IT lead.'),
    ).toBeInTheDocument();
    // Mingo opens, then the person asks.
    expect(await panel.findByText('Hi Nora, I am Mingo.')).toBeInTheDocument();
    fireEvent.click(screen.getAllByRole('tab')[1]);
    // Nobody was asked, so nobody said yes.
    expect(panel.getByText('2 minutes. Asked by Ines Calder, practice manager.')).toBeInTheDocument();
    expect(panel.queryByText('Hi Nora, I am Mingo.')).not.toBeInTheDocument();
    expect(await panel.findByText(FIX_EXAMPLES[1].conversation.request ?? '')).toBeInTheDocument();
  });
});
