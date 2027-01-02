/**
 * A menu whose button sits in a popup (the colour picker's format menu, in its popover): Tab moves on among the popup's
 * own controls, as it does with no menu open (CU-17tkuw6g7yc).
 */

import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { type ReactNode, useState } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Popover, PopoverContent, PopoverTrigger } from '../../popover';
import { ActionsMenuDropdown } from '../actions-menu';
import { ColorPickerInput } from '../color-preset-select';
import { PortalContainerContext } from '../portal-container';

async function openMenu(name: string) {
  const button = screen.getByRole('button', { name });
  button.focus();
  fireEvent.keyDown(button, { key: 'Enter' });
  const [first] = await screen.findAllByRole('menuitem');
  if (!first) throw new Error('the menu has no rows');
  await waitFor(() => expect(first).toHaveFocus());
  return first;
}

async function tab(from: HTMLElement, shiftKey = false) {
  fireEvent.keyDown(from, { key: 'Tab', shiftKey });
  await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
}

beforeEach(() => {
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue(new DOMRect(100, 100, 200, 48));
});
afterEach(() => vi.restoreAllMocks());

describe('Tab out of the colour format menu', () => {
  async function openPicker(format: 'HEX' | 'RGB' | 'HSL' = 'HEX') {
    render(
      <>
        <button type="button">Before</button>
        <ColorPickerInput value="#f0c674" onChange={() => undefined} />
        <button type="button">After</button>
      </>,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Pick custom color' }));
    await screen.findByRole('button', { name: 'Color format: HEX' });
    if (format !== 'HEX') {
      await openMenu('Color format: HEX');
      fireEvent.click(screen.getByRole('menuitem', { name: format }));
      await waitFor(() => {
        if (screen.queryByRole('menu')) throw new Error('the format menu is still open');
      });
    }
    return openMenu(`Color format: ${format}`);
  }

  it.each([
    ['HEX', 'Hex color value', '#f0c674'],
    ['RGB', 'Red', '240'],
    ['HSL', 'Hue', '40'],
  ] as const)('%s: Tab moves to the value field with its text selected', async (format, label, value) => {
    await tab(await openPicker(format));
    const field = screen.getByRole<HTMLInputElement>('textbox', { name: label });
    expect(field).toHaveFocus();
    // Selected, as by the browser's own Tab: the next character typed replaces the value.
    expect([field.selectionStart, field.selectionEnd]).toEqual([0, value.length]);
  });

  it('Shift+Tab moves to the hue slider and leaves the picker open', async () => {
    await tab(await openPicker(), true);
    expect(screen.getByRole('slider', { name: 'Hue' })).toHaveFocus();
    expect(screen.getByRole('button', { name: 'Color format: HEX' })).toBeInTheDocument();
  });
});

describe('Tab out of a menu in or beside a popover', () => {
  const Menu = () => (
    <ActionsMenuDropdown
      triggerAriaLabel="More actions"
      groups={[{ items: [{ id: 'edit', label: 'Edit', onClick: () => undefined }] }]}
    />
  );
  const Panel = ({ children }: { children: ReactNode }) => (
    <Popover open>
      <PopoverTrigger asChild>
        <button type="button">Panel</button>
      </PopoverTrigger>
      <PopoverContent onOpenAutoFocus={event => event.preventDefault()}>{children}</PopoverContent>
    </Popover>
  );

  it('wraps around inside the popover when the button is its last control', async () => {
    render(
      <>
        <Panel>
          <button type="button">First in panel</button>
          <Menu />
        </Panel>
        <button type="button">After</button>
      </>,
    );
    await tab(await openMenu('More actions'));
    expect(screen.getByRole('button', { name: 'First in panel' })).toHaveFocus();
  });

  it('skips the controls of a popover open between the button and the next control', async () => {
    const Page = () => {
      const [host, setHost] = useState<HTMLElement | null>(null);
      return (
        <>
          <Menu />
          <div ref={setHost} />
          <PortalContainerContext.Provider value={host}>
            <Panel>
              <button type="button">In panel</button>
            </Panel>
          </PortalContainerContext.Provider>
        </>
      );
    };
    render(<Page />);
    const inPanel = await screen.findByRole('button', { name: 'In panel' });
    const next = screen.getByRole('button', { name: 'Panel' });
    expect(inPanel.compareDocumentPosition(next)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
    await tab(await openMenu('More actions'));
    expect(next).toHaveFocus();
  });
});
