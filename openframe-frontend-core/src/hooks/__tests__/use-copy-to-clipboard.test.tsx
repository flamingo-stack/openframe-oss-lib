import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { useCopyToClipboard } from '../use-copy-to-clipboard';

const toast = vi.fn();
vi.mock('../use-toast', () => ({ useToast: () => ({ toast }) }));

const writeText = vi.fn<(text: string) => Promise<void>>();

beforeEach(() => {
  toast.mockReset();
  writeText.mockReset().mockResolvedValue(undefined);
  vi.stubGlobal('navigator', { clipboard: { writeText } });
  vi.stubGlobal('ClipboardItem', undefined);
});

afterEach(() => vi.unstubAllGlobals());

describe('useCopyToClipboard', () => {
  it('says what was copied, per copy, and flags it copied', async () => {
    const { result } = renderHook(() => useCopyToClipboard());
    let ok = false;
    await act(async () => {
      ok = await result.current.copy('test-5017@flamingo.cx', { successTitle: 'User copied' });
    });
    expect(ok).toBe(true);
    expect(writeText).toHaveBeenCalledWith('test-5017@flamingo.cx');
    expect(toast).toHaveBeenCalledWith(expect.objectContaining({ title: 'User copied', variant: 'success' }));
    expect(result.current.copied).toBe(true);
  });

  it("says the value's own error when the value could not be read", async () => {
    const { result } = renderHook(() => useCopyToClipboard({ errorTitle: 'Password not copied' }));
    let ok = true;
    await act(async () => {
      ok = await result.current.copy(Promise.reject(new Error('The test account is not readable yet')));
    });
    expect(ok).toBe(false);
    expect(toast).toHaveBeenCalledWith({
      title: 'Password not copied',
      description: 'The test account is not readable yet',
      variant: 'destructive',
    });
  });

  it('says the error description when the browser refused', async () => {
    writeText.mockRejectedValue(new DOMException('Document is not focused', 'NotAllowedError'));
    const { result } = renderHook(() => useCopyToClipboard({ errorDescription: 'Click the page, then try again.' }));
    await act(async () => {
      await result.current.copy('x');
    });
    expect(toast).toHaveBeenCalledWith(
      expect.objectContaining({ description: 'Click the page, then try again.', variant: 'destructive' }),
    );
  });
});
