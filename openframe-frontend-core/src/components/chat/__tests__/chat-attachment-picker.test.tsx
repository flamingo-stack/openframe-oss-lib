/**
 * `useChatAttachmentPicker` is the file picker behind every "add attachments" control (the icon-only `+` and the
 * ticket form's labelled "Attach files"): the concurrent-upload slot limit, the external disable, the open action and
 * the hidden input's change handling.
 */
import { fireEvent, render, renderHook, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  CHAT_ATTACHMENT_CONCURRENT_UPLOADS_PER_USER,
  CHAT_ATTACHMENT_MIME_TYPES,
} from '../../../chat-protocol/attachment';
import { useChatAttachmentPicker, type ChatAttachmentPickerOptions } from '../chat-attachment-bar';

const LIMIT = CHAT_ATTACHMENT_CONCURRENT_UPLOADS_PER_USER;

const canAddMore = (options: Omit<ChatAttachmentPickerOptions, 'onAddFiles'>) =>
  renderHook(() => useChatAttachmentPicker({ ...options, onAddFiles: vi.fn() })).result.current.canAddMore;

/** A control built on the hook: the hidden input (labelled so a query reaches it) and a button that opens it. */
function Picker(props: ChatAttachmentPickerOptions) {
  const { canAddMore: can, openPicker, inputProps } = useChatAttachmentPicker(props);
  return (
    <>
      <input {...inputProps} aria-label="Files" />
      <button type="button" onClick={openPicker}>
        {can ? 'Pick' : 'Full'}
      </button>
    </>
  );
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe('useChatAttachmentPicker', () => {
  it('can add more while a slot is free and nothing disables it', () => {
    expect(canAddMore({ attachmentsCount: 0 })).toBe(true);
    expect(canAddMore({ attachmentsCount: LIMIT - 1 })).toBe(true);
  });

  it('cannot add more once the count reaches the concurrent-upload limit', () => {
    expect(canAddMore({ attachmentsCount: LIMIT })).toBe(false);
    expect(canAddMore({ attachmentsCount: LIMIT + 1 })).toBe(false);
  });

  it('cannot add more while disabled, even with every slot free', () => {
    expect(canAddMore({ attachmentsCount: 0, disabled: true })).toBe(false);
  });

  it('hands the control a hidden, multiple file input on the chat MIME allow-list', () => {
    const { result } = renderHook(() => useChatAttachmentPicker({ attachmentsCount: 0, onAddFiles: vi.fn() }));
    const { type, multiple, accept, className } = result.current.inputProps;
    expect({ type, multiple, accept, className }).toEqual({
      type: 'file',
      multiple: true,
      accept: CHAT_ATTACHMENT_MIME_TYPES.join(','),
      className: 'hidden',
    });
  });

  it('opens the input from the control, and not at all when it cannot add more', () => {
    const click = vi.spyOn(HTMLInputElement.prototype, 'click').mockImplementation(() => {});
    const { rerender } = render(<Picker attachmentsCount={0} onAddFiles={vi.fn()} />);
    fireEvent.click(screen.getByRole('button', { name: 'Pick' }));
    expect(click).toHaveBeenCalledTimes(1);
    expect(click.mock.contexts[0]).toBe(screen.getByLabelText('Files'));

    rerender(<Picker attachmentsCount={LIMIT} onAddFiles={vi.fn()} />);
    fireEvent.click(screen.getByRole('button', { name: 'Full' }));
    rerender(<Picker attachmentsCount={0} disabled onAddFiles={vi.fn()} />);
    fireEvent.click(screen.getByRole('button', { name: 'Full' }));
    expect(click).toHaveBeenCalledTimes(1);
  });

  it('hands picked files to onAddFiles and clears the input so the same file can be picked again', () => {
    const onAddFiles = vi.fn<ChatAttachmentPickerOptions['onAddFiles']>();
    render(<Picker attachmentsCount={0} onAddFiles={onAddFiles} />);
    const input = screen.getByLabelText<HTMLInputElement>('Files');
    const file = new File(['x'], 'shot.png', { type: 'image/png' });

    fireEvent.change(input, { target: { files: [file] } });

    expect(onAddFiles).toHaveBeenCalledTimes(1);
    expect(Array.from(onAddFiles.mock.calls[0][0])).toEqual([file]);
    expect(input.value).toBe('');
  });

  it('ignores a change that picked nothing', () => {
    const onAddFiles = vi.fn<ChatAttachmentPickerOptions['onAddFiles']>();
    render(<Picker attachmentsCount={0} onAddFiles={onAddFiles} />);
    fireEvent.change(screen.getByLabelText('Files'), { target: { files: [] } });
    expect(onAddFiles).not.toHaveBeenCalled();
  });
});
