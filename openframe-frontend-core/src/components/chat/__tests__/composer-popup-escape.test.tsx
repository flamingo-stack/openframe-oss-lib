/**
 * Esc in a composer popup (the `/` list, the record picker, the `+` picker) closes that popup and never the drawer the
 * chat sits in. A Radix drawer reads Esc on the document before the popup's own handler; the popup's `EscapeLayer`
 * puts it above the drawer on Radix's layer stack. Without it one Esc closed the drawer and lost the draft.
 *
 * Each popup opens after the drawer, as it does in use (React registers a child's effects before its parent's, so a
 * popup mounted together with the drawer would sit below it), and React settles before the key is pressed.
 */

import { act, fireEvent, render, screen } from '@testing-library/react';
import { createRef, type ReactNode } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { Drawer, DrawerContent, DrawerDescription, DrawerTitle } from '../../ui/drawer';
import { ChatContextPicker } from '../chat-context-picker';
import { ChatInput } from '../chat-input';
import type { ChatInputRef, SlashCommandsProp } from '../types/component.types';
import { typeDraft } from './type-draft';

const slashCommands: SlashCommandsProp = {
  fetchCommands: () =>
    Promise.resolve([
      {
        id: 'devices',
        description: 'Device playbooks',
        actions: [],
        label: 'Devices',
        section: { key: 'playbooks', label: 'Playbooks' },
      },
    ]),
};

/** Lets React commit the stack's update (the drawer re-renders when a layer opens above it). */
const settle = () => act(() => new Promise<void>(resolve => setTimeout(resolve, 0)));

function InDrawer({ onOpenChange, children }: { onOpenChange: (open: boolean) => void; children: ReactNode }) {
  return (
    <Drawer open onOpenChange={onOpenChange}>
      <DrawerContent side="right">
        <DrawerTitle>Chat</DrawerTitle>
        <DrawerDescription>The chat</DrawerDescription>
        {children}
      </DrawerContent>
    </Drawer>
  );
}

describe('Esc in a composer popup inside a drawer', () => {
  it('the / list: the first Esc closes the list, the next one the drawer', async () => {
    const onOpenChange = vi.fn();
    const ref = createRef<ChatInputRef>();
    render(
      <InDrawer onOpenChange={onOpenChange}>
        <ChatInput ref={ref} onSend={vi.fn()} slashCommands={slashCommands} />
      </InDrawer>,
    );
    const editor = screen.getByRole('textbox', { name: 'Enter your Request...' });
    act(() => editor.focus());
    typeDraft(editor, '/de');
    await screen.findByRole('menuitem');
    await settle();

    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(screen.queryByRole('menuitem')).toBeNull();
    expect(onOpenChange).not.toHaveBeenCalled();
    expect(ref.current?.getValue()).toBe('/de');
    await settle();

    fireEvent.keyDown(editor, { key: 'Escape' });
    expect(onOpenChange).toHaveBeenCalledWith(false);
  });

  it('a picker: Esc closes the picker and leaves the drawer open', async () => {
    const onOpenChange = vi.fn();
    const onClose = vi.fn();
    const picker = (open: boolean) => (
      <InDrawer onOpenChange={onOpenChange}>
        <ChatContextPicker
          open={open}
          config={{ entityTypes: [{ type: 'device', label: 'Device' }], renderItems: () => null }}
          selectedItems={[]}
          onToggleItem={vi.fn()}
          onClose={onClose}
        />
      </InDrawer>
    );
    const { rerender } = render(picker(false));
    await settle();
    rerender(picker(true));
    await settle();

    fireEvent.keyDown(screen.getByRole('dialog', { name: 'Add context' }), { key: 'Escape' });
    expect(onClose).toHaveBeenCalled();
    expect(onOpenChange).not.toHaveBeenCalled();
  });
});
