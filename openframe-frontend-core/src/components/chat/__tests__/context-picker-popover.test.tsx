import { createEvent, fireEvent, render, screen } from '@testing-library/react';
import { createRef } from 'react';
import { describe, expect, it } from 'vitest';
import { ContextPickerPopover } from '../context-picker-popover';

function pressed(target: Element): boolean {
  const event = createEvent.mouseDown(target);
  fireEvent(target, event);
  return event.defaultPrevented;
}

describe('ContextPickerPopover', () => {
  it('leaves the focus where it is on a press on its chrome or a row, and lets only the field take it', () => {
    render(
      <ContextPickerPopover label="Choose: device" rootRef={createRef<HTMLDivElement>()} onClose={() => {}}>
        <div data-testid="heading" role="presentation">
          Devices
        </div>
        <input aria-label="Search for device" />
        <button type="button">
          <span>Laptop</span>
        </button>
      </ContextPickerPopover>,
    );
    expect(pressed(screen.getByRole('dialog', { name: 'Choose: device' }))).toBe(true);
    expect(pressed(screen.getByTestId('heading'))).toBe(true);
    expect(pressed(screen.getByRole('textbox', { name: 'Search for device' }))).toBe(false);
    expect(pressed(screen.getByRole('button', { name: 'Laptop' }))).toBe(true);
    expect(pressed(screen.getByText('Laptop'))).toBe(true);
  });
});
