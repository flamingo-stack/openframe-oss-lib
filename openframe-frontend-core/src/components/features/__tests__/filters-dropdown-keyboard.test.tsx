/**
 * Pins how the filter dropdown is used from the keyboard (CU-17tkuw69x1n): the panel is a named dialog the trigger
 * says is open or closed, focus moves into it on open and back to the trigger's own button when the panel is closed
 * by Escape, Apply, Reset or Tab, and an outside click still closes it without moving focus. Inside a `ModalV2` the
 * panel is portalled outside the modal's panel: the modal must leave focus in it, and its Escape closes only the
 * filter.
 *
 * Every panel is opened with `fireEvent.click`, which does not focus the button it clicks: Safari and WKWebView do not
 * either, so "give focus back to whatever had it" would land on <body> there.
 */

import { act, fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { ModalV2 } from '../../ui/modal-v2';
import { type FilterSection, FiltersDropdown } from '../filters-dropdown';

const SECTIONS: FilterSection[] = [
  {
    id: 'status',
    title: 'Status',
    type: 'checkbox',
    allowSelectAll: true,
    options: [
      { id: 'paid', label: 'Paid', value: 'paid' },
      { id: 'open', label: 'Open', value: 'open' },
    ],
  },
];

/** A table header's filter trigger: a real button, as `DataTableColumnFilter` draws it. */
const BUTTON_TRIGGER = (
  <button type="button" aria-label="Filter by Status">
    STATUS
  </button>
);

function renderDropdown({ onApply = vi.fn(), onReset = vi.fn(), floating = true } = {}) {
  render(
    <>
      <button type="button">Before</button>
      <FiltersDropdown
        triggerElement={BUTTON_TRIGGER}
        sections={SECTIONS}
        onApply={onApply}
        onReset={onReset}
        floating={floating}
      />
      <button type="button">After</button>
    </>,
  );
  return { trigger: screen.getByRole('button', { name: 'Filter by Status' }), onApply, onReset };
}

function open(trigger: HTMLElement): HTMLElement {
  fireEvent.click(trigger);
  return screen.getByRole('dialog', { name: 'Status' });
}

/** Lets the outside-click listener register: the dropdown adds it on the next task, so the opening click is not one. */
async function nextTask() {
  await act(() => new Promise<void>(resolve => setTimeout(resolve, 0)));
}

describe('FiltersDropdown keyboard', () => {
  it('names the panel as a dialog and says on the trigger whether it is open', () => {
    const { trigger } = renderDropdown();
    expect(trigger).toHaveAttribute('aria-haspopup', 'dialog');
    expect(trigger).toHaveAttribute('aria-expanded', 'false');

    const panel = open(trigger);
    expect(trigger).toHaveAttribute('aria-expanded', 'true');
    expect(trigger).toHaveAttribute('aria-controls', panel.id);

    fireEvent.keyDown(screen.getByRole('button', { name: /Paid/ }), { key: 'Escape' });
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
  });

  it('moves focus to the first option when it opens, also when the click did not focus the trigger', () => {
    const { trigger } = renderDropdown();
    expect(trigger).not.toHaveFocus();
    open(trigger);
    expect(screen.getByRole('button', { name: /Paid/ })).toHaveFocus();
  });

  it('moves focus into a panel that is not floating as well', () => {
    const { trigger } = renderDropdown({ floating: false });
    open(trigger);
    expect(screen.getByRole('button', { name: /Paid/ })).toHaveFocus();
  });

  it('closes on Escape and gives focus to the trigger', () => {
    const { trigger } = renderDropdown();
    open(trigger);
    fireEvent.keyDown(screen.getByRole('button', { name: /Paid/ }), { key: 'Escape' });
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    expect(trigger).toHaveFocus();
  });

  it('applies, closes and gives focus to the trigger', () => {
    const { trigger, onApply } = renderDropdown();
    open(trigger);
    fireEvent.click(screen.getByRole('button', { name: /Paid/ }));
    fireEvent.click(screen.getByRole('button', { name: 'Apply' }));
    expect(onApply).toHaveBeenCalledWith({ status: ['paid'] });
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    expect(trigger).toHaveFocus();
  });

  it('resets, closes and gives focus to the trigger', () => {
    const { trigger, onReset } = renderDropdown();
    open(trigger);
    fireEvent.click(screen.getByRole('button', { name: 'Reset' }));
    expect(onReset).toHaveBeenCalled();
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    expect(trigger).toHaveFocus();
  });

  it('closes when Tab leaves its last control, and gives focus to the trigger', () => {
    const { trigger } = renderDropdown();
    open(trigger);
    const apply = screen.getByRole('button', { name: 'Apply' });
    apply.focus();
    fireEvent.keyDown(apply, { key: 'Tab' });
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    expect(trigger).toHaveFocus();
  });

  it('closes when Shift+Tab leaves its first control, and gives focus to the trigger', () => {
    const { trigger } = renderDropdown();
    open(trigger);
    const selectAll = screen.getByRole('button', { name: 'Select All' });
    selectAll.focus();
    fireEvent.keyDown(selectAll, { key: 'Tab', shiftKey: true });
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    expect(trigger).toHaveFocus();
  });

  it('keeps Tab inside the panel between its controls', () => {
    const { trigger } = renderDropdown();
    open(trigger);
    const paid = screen.getByRole('button', { name: /Paid/ });
    fireEvent.keyDown(paid, { key: 'Tab' });
    expect(trigger).toHaveAttribute('aria-expanded', 'true');
  });

  it('closes on a second click of the trigger and gives it the focus the panel held', () => {
    const { trigger } = renderDropdown();
    open(trigger);
    expect(screen.getByRole('button', { name: /Paid/ })).toHaveFocus();
    fireEvent.click(trigger);
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    expect(trigger).toHaveFocus();
  });

  it('closes on an outside click without moving focus to the trigger', async () => {
    const { trigger } = renderDropdown();
    open(trigger);
    await nextTask();
    fireEvent.mouseDown(screen.getByRole('button', { name: 'After' }));
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    expect(trigger).not.toHaveFocus();
  });

  it('accepts a trigger that is not an element', () => {
    render(<FiltersDropdown triggerElement="Status filter" sections={SECTIONS} onApply={vi.fn()} />);
    fireEvent.click(screen.getByText('Status filter'));
    expect(screen.getByRole('dialog', { name: 'Status' })).toBeInTheDocument();
  });

  it('marks its own trigger button as opening a dialog', () => {
    render(<FiltersDropdown triggerLabel="Filters" sections={SECTIONS} onApply={vi.fn()} />);
    const trigger = screen.getByRole('button', { name: 'Filters' });
    expect(trigger).toHaveAttribute('aria-haspopup', 'dialog');
    fireEvent.click(trigger);
    expect(screen.getByRole('dialog', { name: 'Filters' })).toBeInTheDocument();
  });

  it('gives its own trigger button the focus when a second click closes it', () => {
    render(<FiltersDropdown triggerLabel="Filters" sections={SECTIONS} onApply={vi.fn()} />);
    const trigger = screen.getByRole('button', { name: 'Filters' });
    fireEvent.click(trigger);
    expect(screen.getByRole('button', { name: /Paid/ })).toHaveFocus();
    fireEvent.click(trigger);
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    expect(trigger).toHaveFocus();
  });
});

describe('FiltersDropdown inside a ModalV2', () => {
  function renderInModal() {
    const onClose = vi.fn();
    render(
      <ModalV2 isOpen onClose={onClose}>
        <button type="button">Cancel</button>
        <FiltersDropdown triggerElement={BUTTON_TRIGGER} sections={SECTIONS} onApply={vi.fn()} floating />
      </ModalV2>,
    );
    const trigger = screen.getByRole('button', { name: 'Filter by Status', hidden: true });
    return { trigger, onClose };
  }

  it('leaves focus in the panel the modal portals outside its own', async () => {
    const { trigger } = renderInModal();
    // The modal takes focus a frame after it opens; nobody opens a filter in it sooner than that.
    await act(() => new Promise<void>(resolve => requestAnimationFrame(() => resolve())));
    fireEvent.click(trigger);
    const paid = screen.getByRole('button', { name: /Paid/, hidden: true });
    expect(paid).toHaveFocus();
    // The modal re-asserts its focus for half a second after it opens.
    await act(() => new Promise<void>(resolve => setTimeout(resolve, 600)));
    expect(paid).toHaveFocus();
  });

  it('closes only the filter on Escape', () => {
    const { trigger, onClose } = renderInModal();
    fireEvent.click(trigger);
    fireEvent.keyDown(screen.getByRole('button', { name: /Paid/, hidden: true }), { key: 'Escape' });
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    expect(onClose).not.toHaveBeenCalled();
    expect(trigger).toHaveFocus();
  });
});
