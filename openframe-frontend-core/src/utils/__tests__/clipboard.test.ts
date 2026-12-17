import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ClipboardUnavailableError, writeClipboard } from '../clipboard';

const writeText = vi.fn<(text: string) => Promise<void>>();
const write = vi.fn<(items: ClipboardItem[]) => Promise<void>>();

class FakeClipboardItem {
  constructor(readonly items: Record<string, Promise<Blob>>) {}
}

beforeEach(() => {
  writeText.mockReset().mockResolvedValue(undefined);
  write.mockReset().mockImplementation(async items => {
    // A browser reads the pending item; a rejected value fails the write.
    await (items[0] as unknown as FakeClipboardItem).items['text/plain'];
  });
  vi.stubGlobal('navigator', { clipboard: { writeText, write } });
  vi.stubGlobal('ClipboardItem', FakeClipboardItem);
});

afterEach(() => vi.unstubAllGlobals());

describe('writeClipboard', () => {
  it('writes known text as text', async () => {
    await writeClipboard('test-5017@flamingo.cx');
    expect(writeText).toHaveBeenCalledWith('test-5017@flamingo.cx');
    expect(write).not.toHaveBeenCalled();
  });

  it('hands a value still being read to the clipboard at once, as a pending item', async () => {
    let resolve!: (text: string) => void;
    const value = new Promise<string>(r => (resolve = r));
    const done = writeClipboard(value);
    expect(write).toHaveBeenCalledTimes(1); // before the value arrived: inside the click
    resolve('secret');
    await done;
    const blob = await (write.mock.calls[0][0][0] as unknown as FakeClipboardItem).items['text/plain'];
    const text = await new Promise<string>(read => {
      const reader = new FileReader();
      reader.onload = () => read(String(reader.result));
      reader.readAsText(blob);
    });
    expect(text).toBe('secret');
  });

  it("answers the value's own error, not the browser's, when the value could not be read", async () => {
    await expect(writeClipboard(Promise.reject(new Error('No account yet')))).rejects.toThrow('No account yet');
  });

  it('writes the text once read where the browser has no pending items', async () => {
    vi.stubGlobal('ClipboardItem', undefined);
    await writeClipboard(Promise.resolve('later'));
    expect(writeText).toHaveBeenCalledWith('later');
  });

  it('rejects where there is no clipboard at all', async () => {
    vi.stubGlobal('navigator', {});
    await expect(writeClipboard('x')).rejects.toBeInstanceOf(ClipboardUnavailableError);
  });
});
