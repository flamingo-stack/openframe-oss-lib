/**
 * Where the focus goes when a Radix panel (drawer, dialog, sheet, alert dialog) closes: back to the control that opened
 * it (WAI-ARIA APG, "Dialog (Modal)"), also when the page opens it by its own state, with no Trigger inside. Radix alone
 * gives the focus only to a Trigger, and without one it fell to <body> (CU-17tkuw6je0r).
 */

import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { type FC, type ReactNode, StrictMode, useState } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AppLayoutDrawer, AppLayoutDrawerContent, AppLayoutDrawerTitle } from '../../navigation/app-layout-drawer';
import { ActionsMenuDropdown } from '../actions-menu';
import { AlertDialog, AlertDialogCancel, AlertDialogContent, AlertDialogTitle } from '../alert-dialog';
import { Dialog, DialogClose, DialogContent, DialogTitle, DialogTrigger } from '../dialog';
import { Drawer, DrawerContent, DrawerTitle } from '../drawer';
import { Sheet, SheetContent, SheetTitle } from '../sheet';

/** AppLayout's main area, where its drawer opens. The page's own buttons are outside it, as the header's bell is. */
const main = document.createElement('main');

beforeEach(() => {
  document.body.append(main);
  // jsdom has no layout; a zero-sized trigger is detached to Floating UI, which then hides its menu.
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue(new DOMRect(100, 100, 200, 48));
  vi.spyOn(document.documentElement, 'clientWidth', 'get').mockReturnValue(1024);
  vi.spyOn(document.documentElement, 'clientHeight', 'get').mockReturnValue(768);
});
afterEach(() => {
  main.remove();
  vi.restoreAllMocks();
});

interface PanelProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onCloseAutoFocus?: (event: Event) => void;
  children?: ReactNode;
}

const NO_DESCRIPTION = { 'aria-describedby': undefined };

const DrawerPanel: FC<PanelProps> = ({ children, onCloseAutoFocus, ...root }) => (
  <Drawer {...root}>
    <DrawerContent {...NO_DESCRIPTION} onCloseAutoFocus={onCloseAutoFocus}>
      <DrawerTitle>Panel</DrawerTitle>
      {children}
    </DrawerContent>
  </Drawer>
);
const DialogPanel: FC<PanelProps> = ({ children, onCloseAutoFocus, ...root }) => (
  <Dialog {...root}>
    <DialogContent {...NO_DESCRIPTION} onCloseAutoFocus={onCloseAutoFocus}>
      <DialogTitle>Panel</DialogTitle>
      {children}
    </DialogContent>
  </Dialog>
);
const SheetPanel: FC<PanelProps> = ({ children, onCloseAutoFocus, ...root }) => (
  <Sheet {...root}>
    <SheetContent {...NO_DESCRIPTION} onCloseAutoFocus={onCloseAutoFocus}>
      <SheetTitle>Panel</SheetTitle>
      {children}
    </SheetContent>
  </Sheet>
);
const AlertDialogPanel: FC<PanelProps> = ({ children, onCloseAutoFocus, ...root }) => (
  <AlertDialog {...root}>
    <AlertDialogContent {...NO_DESCRIPTION} onCloseAutoFocus={onCloseAutoFocus}>
      <AlertDialogTitle>Panel</AlertDialogTitle>
      {children}
      <AlertDialogCancel>Close</AlertDialogCancel>
    </AlertDialogContent>
  </AlertDialog>
);
const AppLayoutDrawerPanel: FC<PanelProps> = ({ children, onCloseAutoFocus, ...root }) => (
  <AppLayoutDrawer {...root}>
    <AppLayoutDrawerContent container={main} onCloseAutoFocus={onCloseAutoFocus}>
      <AppLayoutDrawerTitle>Panel</AppLayoutDrawerTitle>
      {children}
    </AppLayoutDrawerContent>
  </AppLayoutDrawer>
);

const PANELS: [string, FC<PanelProps>][] = [
  ['Drawer', DrawerPanel],
  ['Dialog', DialogPanel],
  ['Sheet', SheetPanel],
  ['AlertDialog', AlertDialogPanel],
  ['AppLayoutDrawer', AppLayoutDrawerPanel],
];

interface PageProps {
  Panel: FC<PanelProps>;
  opener?: (open: () => void) => ReactNode;
  onCloseAutoFocus?: (event: Event) => void;
  /** The page renders the panel only while it is open, so closing takes the whole panel off the page. */
  unmounts?: boolean;
  children?: ReactNode;
}

const openButton = (open: () => void) => (
  <button type="button" onClick={open}>
    Edit
  </button>
);

/** A page that opens one panel by its own state, with no Trigger inside the panel. */
function Page({ Panel, opener = openButton, onCloseAutoFocus, unmounts = false, children }: PageProps) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button type="button">Before</button>
      {opener(() => setOpen(true))}
      <input aria-label="Search" />
      {(open || !unmounts) && (
        <Panel open={open} onOpenChange={setOpen} onCloseAutoFocus={onCloseAutoFocus}>
          <button type="button" onClick={() => setOpen(false)}>
            Cancel
          </button>
          {children}
        </Panel>
      )}
    </>
  );
}

const button = (name: string) => screen.getByRole('button', { name, hidden: true });
const panel = () => screen.queryByRole('dialog') ?? screen.queryByRole('alertdialog');

/** Opens the panel as the keyboard does: the opener has the focus when it is pressed. */
async function openBy(opener: HTMLElement) {
  opener.focus();
  fireEvent.click(opener);
  await waitFor(() => expect(panel()).toBeInTheDocument());
  await waitFor(() => expect(opener).not.toHaveFocus());
}

/** Radix gives the focus back in a timeout after the panel is gone. */
async function closeBy(close: () => void) {
  close();
  await waitFor(() => expect(panel()).not.toBeInTheDocument());
  await act(() => new Promise(resolve => setTimeout(resolve, 20)));
}

const pressEscape = () => fireEvent.keyDown(document.body, { key: 'Escape' });

const CLOSINGS: [string, () => void][] = [
  ['Esc', pressEscape],
  ['Cancel', () => fireEvent.click(button('Cancel'))],
  ['the close button', () => fireEvent.click(button('Close'))],
];

describe.each(PANELS)('the focus after a %s closes', (_name, Panel) => {
  it.each(CLOSINGS)('goes to the button that opened it, closed by %s', async (_closing, close) => {
    render(<Page Panel={Panel} />);
    await openBy(button('Edit'));
    await closeBy(close);
    expect(button('Edit')).toHaveFocus();
  });

  it.each(CLOSINGS)('goes there when the page takes the whole panel away, closed by %s', async (_closing, close) => {
    render(<Page Panel={Panel} unmounts />);
    await openBy(button('Edit'));
    await closeBy(close);
    expect(button('Edit')).toHaveFocus();
  });

  it.each([false, true])('goes there in StrictMode (the page takes the panel away: %s)', async unmounts => {
    render(
      <StrictMode>
        <Page Panel={Panel} unmounts={unmounts} />
      </StrictMode>,
    );
    await openBy(button('Edit'));
    await closeBy(pressEscape);
    expect(button('Edit')).toHaveFocus();
  });

  it('goes to the control that opened it last', async () => {
    render(
      <Page
        Panel={Panel}
        opener={open => (
          <>
            <button type="button" onClick={open}>
              First
            </button>
            <button type="button" onClick={open}>
              Second
            </button>
          </>
        )}
      />,
    );
    await openBy(button('First'));
    await closeBy(pressEscape);
    await openBy(button('Second'));
    await closeBy(pressEscape);
    expect(button('Second')).toHaveFocus();
  });

  // Mounted already open, the page drawer draws its field in the same commit: the field has the focus before any layout
  // effect of the root runs.
  it.each([false, true])(
    'goes to the button also when a field in the panel takes the focus by itself (the page takes the panel away: %s)',
    async unmounts => {
      render(
        <Page Panel={Panel} unmounts={unmounts}>
          <input aria-label="Name" autoFocus />
        </Page>,
      );
      await openBy(button('Edit'));
      expect(screen.getByRole('textbox', { name: 'Name' })).toHaveFocus();
      await closeBy(pressEscape);
      expect(button('Edit')).toHaveFocus();
    },
  );

  it.each(CLOSINGS.flatMap(([closing, close]) => [false, true].map(unmounts => [closing, unmounts, close] as const)))(
    'goes to the menu button when a menu row opened it, closed by %s (the page takes the panel away: %s)',
    async (_closing, unmounts, close) => {
      render(
        <Page
          Panel={Panel}
          unmounts={unmounts}
          opener={open => (
            <ActionsMenuDropdown
              triggerAriaLabel="More actions"
              groups={[{ items: [{ id: 'edit', label: 'Edit', onClick: open }] }]}
            />
          )}
        />,
      );
      button('More actions').focus();
      fireEvent.keyDown(button('More actions'), { key: 'Enter' });
      const row = await screen.findByRole('menuitem', { name: 'Edit' });
      await waitFor(() => expect(row).toHaveFocus());
      fireEvent.keyDown(row, { key: 'Enter' });
      await waitFor(() => expect(panel()).toBeInTheDocument());
      await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
      // Settled: the menu's own hand-back of the focus is over.
      await act(() => new Promise(resolve => setTimeout(resolve, 50)));
      await closeBy(close);
      expect(button('More actions')).toHaveFocus();
    },
  );

  it("does not go back when the host's own onCloseAutoFocus prevents it", async () => {
    render(<Page Panel={Panel} onCloseAutoFocus={event => event.preventDefault()} />);
    await openBy(button('Edit'));
    await closeBy(pressEscape);
    expect(document.body).toHaveFocus();
  });

  it("goes back when the host's own onCloseAutoFocus lets it", async () => {
    const onCloseAutoFocus = vi.fn();
    render(<Page Panel={Panel} onCloseAutoFocus={onCloseAutoFocus} />);
    await openBy(button('Edit'));
    await closeBy(pressEscape);
    expect(onCloseAutoFocus).toHaveBeenCalledOnce();
    expect(button('Edit')).toHaveFocus();
  });

  it('is not taken from where the page put it as the panel closed', async () => {
    render(<Page Panel={Panel} />);
    await openBy(button('Edit'));
    await closeBy(() => {
      fireEvent.click(button('Cancel'));
      screen.getByRole('textbox', { name: 'Search' }).focus();
    });
    expect(screen.getByRole('textbox', { name: 'Search' })).toHaveFocus();
  });

  it('stays on the page when the control that opened it is gone', async () => {
    const { rerender } = render(<Page Panel={Panel} />);
    await openBy(button('Edit'));
    rerender(<Page Panel={Panel} opener={() => null} />);
    await closeBy(pressEscape);
    expect(document.body).toHaveFocus();
  });
});

describe('the focus after a dialog with more around it closes', () => {
  it('goes to a real Trigger, as Radix does', async () => {
    render(
      <Dialog>
        <DialogTrigger>Defaults</DialogTrigger>
        <DialogContent {...NO_DESCRIPTION}>
          <DialogTitle>Panel</DialogTitle>
        </DialogContent>
      </Dialog>,
    );
    await openBy(button('Defaults'));
    await closeBy(pressEscape);
    expect(button('Defaults')).toHaveFocus();
  });

  it.each([
    ['Dialog', Dialog, DialogContent, DialogTitle, DialogClose],
    ['AlertDialog', AlertDialog, AlertDialogContent, AlertDialogTitle, AlertDialogCancel],
  ])('goes to the button that put an open %s on the page', async (_name, Root, Content, Title, Close) => {
    render(
      <Page
        Panel={({ open }) =>
          open && (
            <Root defaultOpen>
              <Content {...NO_DESCRIPTION}>
                <Title>Panel</Title>
                <Close>Cancel</Close>
              </Content>
            </Root>
          )
        }
      />,
    );
    await openBy(button('Edit'));
    await closeBy(pressEscape);
    expect(button('Edit')).toHaveFocus();
  });

  it('goes to the button in the panel below when a dialog opened from that panel closes', async () => {
    render(
      <Page Panel={DrawerPanel}>
        <Page
          Panel={AlertDialogPanel}
          opener={open => (
            <button type="button" onClick={open}>
              Delete
            </button>
          )}
        />
      </Page>,
    );
    await openBy(button('Edit'));
    button('Delete').focus();
    fireEvent.click(button('Delete'));
    const confirm = await screen.findByRole('alertdialog');
    await waitFor(() => expect(button('Delete')).not.toHaveFocus());
    fireEvent.click(within(confirm).getByRole('button', { name: 'Close' }));
    await waitFor(() => expect(confirm).not.toBeInTheDocument());
    await waitFor(() => expect(button('Delete')).toHaveFocus());
  });
});
