import { fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { SecurityStoryFixExample } from '../../../../types/security-story';
import { AgentIdentityProvider } from '../../../agent-identity';
import { SecurityStoryFixPage } from '../security-story-fix-page';
import { FIX_EXAMPLES, STORY } from './fixtures';

const draw = (examples: readonly SecurityStoryFixExample[] = FIX_EXAMPLES) =>
  render(
    <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo' } }}>
      <SecurityStoryFixPage
        story={STORY}
        storyHref="/stories/a"
        examples={examples}
        host={{ downloadUrl: 'https://f.test/download', sourceTag: 'site-a', disclosure: 'Works without it.' }}
      />
    </AgentIdentityProvider>,
  );

describe('SecurityStoryFixPage', () => {
  it('names the story’s first product, says the examples are examples, and leads back to the story', () => {
    draw();
    const [product] = STORY.softwareNames;
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(`How Mingo fixes ${product}`);
    expect(screen.getByRole('link', { name: product })).toHaveAttribute('href', '/stories/a');
    expect(screen.getByText('These are examples, not real customers.')).toBeInTheDocument();
    expect(screen.getByText(/^Three examples of what you can ask/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to the story' })).toHaveAttribute('href', '/stories/a');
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

  it('keeps every conversation in the page, the closed ones out of reach', () => {
    draw();
    const conversations = within(screen.getByRole('tabpanel')).getAllByTestId('fix-example');
    expect(conversations.map(conversation => conversation.hasAttribute('inert'))).toEqual([false, true, true]);
  });

  it('says who asked and who said yes by their role, and nobody when nobody was asked', () => {
    draw();
    expect(screen.getByText('6 minutes. Asked by the office manager, approved by the IT lead')).toBeInTheDocument();
    expect(screen.getByText('2 minutes. Asked by the practice manager')).toBeInTheDocument();
  });
});
