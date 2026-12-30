/**
 * `SuggestionsDisplay` - the grouped prompt chips of a `data-suggestions` part.
 *
 * Pins: captions, chips and the note render; a chip hands its PROMPT (not its
 * label, when they differ) to `onPick`, else sends it in the chat panel around it; a chip whose icon has an image per
 * host theme draws the page's theme's (`data-theme` on `<html>`), and redraws when the page switches.
 */

import { act, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { ChatPanelContext } from '../chat-panel-context';
import { SuggestionsDisplay } from '../suggestions-display';

const data = {
  groups: [
    { label: 'Diagnose', prompts: [{ label: 'Why is my laptop slow?' }] },
    { label: 'Fix', prompts: [{ label: 'Free up space', prompt: 'My disk is almost full, can you free up space?' }] },
  ],
  note: 'A note under the chips.',
};

describe('SuggestionsDisplay', () => {
  it('renders each group caption, its chips and the note', () => {
    render(<SuggestionsDisplay data={data} />);

    expect(screen.getByText('Diagnose')).toBeInTheDocument();
    expect(screen.getByText('Fix')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Why is my laptop slow?' })).toBeInTheDocument();
    expect(screen.getByText('A note under the chips.')).toBeInTheDocument();
  });

  it("hands the chip's prompt to onPick", () => {
    const onPick = vi.fn();
    render(<SuggestionsDisplay data={data} onPick={onPick} />);

    fireEvent.click(screen.getByRole('button', { name: 'Free up space' }));
    expect(onPick).toHaveBeenCalledWith('My disk is almost full, can you free up space?', undefined);
    fireEvent.click(screen.getByRole('button', { name: 'Why is my laptop slow?' }));
    expect(onPick).toHaveBeenLastCalledWith('Why is my laptop slow?', undefined);
  });

  it('sends the words tapped with the playbook they start, never its instructions', () => {
    const onPick = vi.fn();
    const prompts = [{ label: 'Clean up', prompt: 'Clean my disk', playbook: '/disk-cleanup' }];
    render(<SuggestionsDisplay data={{ groups: [{ label: 'Fix', prompts }] }} onPick={onPick} />);
    fireEvent.click(screen.getByRole('button', { name: 'Clean up' }));
    expect(onPick).toHaveBeenCalledWith('Clean up', { ref: '/disk-cleanup', start: 'chip' });
  });

  it('falls back to sending in the chat panel', () => {
    const sendPrompt = vi.fn();
    render(
      <ChatPanelContext.Provider value={{ closeChat: vi.fn(), sendPrompt }}>
        <SuggestionsDisplay data={data} />
      </ChatPanelContext.Provider>,
    );

    fireEvent.click(screen.getByRole('button', { name: 'Why is my laptop slow?' }));
    expect(sendPrompt).toHaveBeenCalledWith('Why is my laptop slow?', undefined);
  });

  describe('a chip icon with an image per host theme', () => {
    const LIGHT = 'https://hub.example/api/icons/patching?theme=light';
    const DARK = 'https://hub.example/api/icons/patching?theme=dark';
    const themed = {
      groups: [
        {
          label: 'Fix',
          prompts: [{ label: 'Patching', icon: { url: DARK, themeUrls: { light: LIGHT, dark: DARK } } }],
        },
      ],
    };
    // The chip's icon is decorative (`alt=""`), so its role is `presentation`.
    const iconSrc = () => screen.getByRole('presentation').getAttribute('src');

    afterEach(() => document.documentElement.removeAttribute('data-theme'));

    it("draws the light theme's image on a light page", () => {
      document.documentElement.setAttribute('data-theme', 'light');
      render(<SuggestionsDisplay data={themed} />);
      expect(iconSrc()).toBe(LIGHT);
    });

    it("draws the dark theme's image on a dark page, and on a page that names no theme", () => {
      document.documentElement.setAttribute('data-theme', 'dark');
      const { unmount } = render(<SuggestionsDisplay data={themed} />);
      expect(iconSrc()).toBe(DARK);
      unmount();

      document.documentElement.removeAttribute('data-theme');
      render(<SuggestionsDisplay data={themed} />);
      expect(iconSrc()).toBe(DARK);
    });

    it('redraws when the page switches theme', async () => {
      render(<SuggestionsDisplay data={themed} />);
      expect(iconSrc()).toBe(DARK);
      await act(async () => {
        document.documentElement.setAttribute('data-theme', 'light');
        await Promise.resolve();
      });
      expect(iconSrc()).toBe(LIGHT);
    });

    it('falls back to the url when the page theme has no image of its own', () => {
      document.documentElement.setAttribute('data-theme', 'light');
      const darkOnly = {
        groups: [{ label: 'Fix', prompts: [{ label: 'Patching', icon: { url: DARK, themeUrls: { dark: DARK } } }] }],
      };
      render(<SuggestionsDisplay data={darkOnly} />);
      expect(iconSrc()).toBe(DARK);
    });
  });
});
