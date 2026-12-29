/**
 * Escape in the "+N" list of a tag field closes that list and never the dialog the field is in. The list was a plain
 * box with no rule for the key, so the dialog took it and closed with the choices that were not saved (CU-17tkuw6jezp).
 */

import { act, fireEvent, render, screen } from '@testing-library/react';
import { type ReactNode, useState } from 'react';
import { describe, expect, it } from 'vitest';
import { Autocomplete } from '../autocomplete';
import { Dialog, DialogContent, DialogDescription, DialogTitle } from '../dialog';
import { HiddenTagsPopup } from '../hidden-tags-popup';
import { ModalV2, ModalV2Content, ModalV2Header, ModalV2Title } from '../modal-v2';
import { SearchInput } from '../search-input';
import { TagSearchInput } from '../tag-search-input';

const NAMES = ['Northwind', 'Contoso', 'Fabrikam', 'Globex'];
const OPTIONS = [...NAMES, 'Initech'].map(label => ({ label, value: label }));

const FIELDS = {
  Autocomplete: function AutocompleteField() {
    const [value, setValue] = useState(NAMES);
    return <Autocomplete multiple limitTags={1} options={OPTIONS} value={value} onChange={setValue} />;
  },
  TagSearchInput: function TagSearchField() {
    const [value, setValue] = useState(NAMES);
    return (
      <TagSearchInput
        limitTags={1}
        tags={value.map(label => ({ label, value: label }))}
        searchValue=""
        onSearchChange={() => {}}
        onTagRemove={removed => setValue(value.filter(name => name !== removed))}
      />
    );
  },
  SearchInput: function SearchField() {
    const [value, setValue] = useState(NAMES);
    return (
      <SearchInput
        limitTags={1}
        filterChips={value.map(label => ({ label, id: label }))}
        onFilterRemove={removed => setValue(value.filter(name => name !== removed))}
        results={[{ id: 'printer', title: 'Printer' }]}
        minQueryLength={0}
      />
    );
  },
};

const DIALOGS = {
  ModalV2: function InModal({ children }: { children: ReactNode }) {
    const [open, setOpen] = useState(false);
    return (
      <>
        <button type="button" onClick={() => setOpen(true)}>
          Edit
        </button>
        <output data-testid="dialog">{open ? 'open' : 'closed'}</output>
        <ModalV2 isOpen={open} onClose={() => setOpen(false)}>
          <ModalV2Header>
            <ModalV2Title>Customers</ModalV2Title>
          </ModalV2Header>
          <ModalV2Content>{children}</ModalV2Content>
        </ModalV2>
      </>
    );
  },
  Dialog: function InDialog({ children }: { children: ReactNode }) {
    const [open, setOpen] = useState(false);
    return (
      <>
        <button type="button" onClick={() => setOpen(true)}>
          Edit
        </button>
        <output data-testid="dialog">{open ? 'open' : 'closed'}</output>
        <Dialog open={open} onOpenChange={setOpen}>
          <DialogContent>
            <DialogTitle>Customers</DialogTitle>
            <DialogDescription>The customers to list</DialogDescription>
            {children}
          </DialogContent>
        </Dialog>
      </>
    );
  },
};

/** Lets React commit the layer stack's update: a dialog re-renders when a layer opens above it. */
const settle = () => act(() => new Promise<void>(resolve => setTimeout(resolve, 0)));

/** The "+N" button: its text, or the name `SearchInput` gives it. */
const more = (hidden: number) =>
  screen.getByRole('button', { name: new RegExp(`^(\\+${hidden}|${hidden} more selected filters)$`) });
const list = () => screen.queryByRole('button', { name: 'Remove Globex' });
/** What the host was told, not what is drawn: `ModalV2` stays on the page while it fades out. */
const dialog = () => screen.getByTestId('dialog').textContent;

/** Escape on the element that has the focus. True when the key was marked as handled. */
async function pressEscape(focused: HTMLElement) {
  const handled = !fireEvent.keyDown(focused, { key: 'Escape' });
  await settle();
  return handled;
}

async function openDialog() {
  fireEvent.click(screen.getByRole('button', { name: 'Edit' }));
  await settle();
  expect(dialog()).toBe('open');
}

async function openList() {
  act(() => more(3).focus());
  fireEvent.click(more(3));
  await settle();
  expect(list()).toBeInTheDocument();
}

const CASES = Object.entries(DIALOGS).flatMap(([where, Where]) =>
  Object.entries(FIELDS).map(([name, Field]) => ({ where, Where, name, Field })),
);

describe.each(CASES)('Escape in the "+N" list of $name in $where', ({ Where, Field }) => {
  const open = async () => {
    render(
      <Where>
        <Field />
        <button type="button">After</button>
      </Where>,
    );
    await openDialog();
    await openList();
  };

  it('closes the list alone, with the focus back on "+N"; the next one closes the dialog', async () => {
    await open();

    expect(await pressEscape(more(3))).toBe(true);
    expect(list()).toBeNull();
    expect(dialog()).toBe('open');
    expect(more(3)).toHaveFocus();

    await pressEscape(more(3));
    expect(dialog()).toBe('closed');
  });

  it('does so when the focus went with a value removed in the list', async () => {
    await open();
    const remove = screen.getByRole('button', { name: 'Remove Contoso' });
    act(() => remove.focus());
    fireEvent.click(remove);
    await settle();
    expect(more(2)).not.toHaveFocus();
    expect(list()).toBeInTheDocument();

    await pressEscape(document.body);
    expect(list()).toBeNull();
    expect(dialog()).toBe('open');
    expect(more(2)).toHaveFocus();
  });

  it('is the dialog’s once the focus has left the field: the list closes with it', async () => {
    await open();
    const after = screen.getByRole('button', { name: 'After' });
    act(() => after.focus());
    expect(list()).toBeNull();

    await pressEscape(after);
    expect(dialog()).toBe('closed');
  });
});

describe('the "+N" list', () => {
  it.each(Object.entries(FIELDS))('closes on a press outside it, and not on one in it: %s', async (_, Field) => {
    render(<Field />);
    await openList();
    fireEvent.mouseDown(screen.getByText('Globex', { selector: '.top-full *' }));
    expect(list()).toBeInTheDocument();
    fireEvent.mouseDown(document.body);
    expect(list()).toBeNull();
  });

  it('stays while Tab passes the text box of a TagSearchInput: the way to the buttons in the list', async () => {
    const Field = FIELDS.TagSearchInput;
    render(<Field />);
    await openList();
    act(() => screen.getByRole('textbox').focus());
    expect(list()).toBeInTheDocument();
  });

  it('stays when the box around the field takes the focus, as Safari does on a press of a button', async () => {
    const Field = FIELDS.Autocomplete;
    render(
      <div tabIndex={-1} data-testid="panel">
        <Field />
      </div>,
    );
    await openList();
    act(() => screen.getByTestId('panel').focus());
    expect(list()).toBeInTheDocument();
  });

  it.each(Object.entries(FIELDS))('closes on a press of its own "+N": %s', async (_, Field) => {
    render(<Field />);
    await openList();
    fireEvent.mouseDown(more(3));
    fireEvent.click(more(3));
    expect(list()).toBeNull();
  });

  it.each(['Autocomplete', 'SearchInput'] as const)(
    'takes the place of what the text box of a field lists: %s',
    async name => {
      const Field = FIELDS[name];
      render(<Field />);
      act(() => screen.getByRole('textbox').focus());
      await settle();
      expect(screen.getByRole('listbox')).toBeInTheDocument();
      await openList();
      expect(screen.queryByRole('listbox')).toBeNull();
    },
  );

  it('leaves Escape to the dialog when its owner has no rule for the key', async () => {
    const Where = DIALOGS.Dialog;
    // Opened after the dialog, as in use: a layer mounted together with the dialog would sit below it on the stack.
    const Owner = () => {
      const [shown, setShown] = useState(false);
      return shown ? (
        <HiddenTagsPopup items={[{ label: 'Globex', value: 'Globex' }]} onRemove={() => {}} />
      ) : (
        <button type="button" onClick={() => setShown(true)}>
          Show
        </button>
      );
    };
    render(
      <Where>
        <Owner />
      </Where>,
    );
    await openDialog();
    fireEvent.click(screen.getByRole('button', { name: 'Show' }));
    await settle();
    expect(list()).toBeInTheDocument();
    await pressEscape(document.body);
    expect(dialog()).toBe('closed');
  });
});
