import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { mockPush } from '../../../../vitest.setup';
import { PageBreadcrumbs } from '../../navigation/page-breadcrumbs';
import { useGuardedClose } from '../modal-guarded-close';

/** An editor page: its breadcrumbs ask before unsaved work is left. */
function Editor({ dirty }: { dirty: boolean }) {
  const { mayLeave, dialog } = useGuardedClose(dirty, () => undefined);
  return (
    <>
      <PageBreadcrumbs parents={[{ label: 'Products', href: '/admin/products' }]} current="Edit" onLeave={mayLeave} />
      {dialog}
    </>
  );
}

const leave = () => fireEvent.click(screen.getByRole('link', { name: 'Products' }));

describe('a page that asks before unsaved work is left', () => {
  it('lets the link go on at once with nothing unsaved', () => {
    render(<Editor dirty={false} />);
    // `true`: the click was not stopped, so the link opens its page itself.
    expect(leave()).toBe(true);
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('stays on Cancel and goes to the clicked level on Confirm', async () => {
    render(<Editor dirty />);
    leave();
    fireEvent.click(await screen.findByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Cancel' })).toBeNull());
    expect(mockPush).not.toHaveBeenCalled();

    leave();
    fireEvent.click(await screen.findByRole('button', { name: 'Confirm' }));
    await waitFor(() => expect(mockPush).toHaveBeenCalledExactlyOnceWith('/admin/products'));
  });
});
