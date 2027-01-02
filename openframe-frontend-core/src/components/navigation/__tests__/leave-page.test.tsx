import { act, render } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { leavePage, type LeavePageOptions, useLeavePage } from '../leave-page';

const replace = vi.fn();
vi.mock('../../../embed-shims/next-navigation', () => ({ useRouter: () => ({ replace }) }));

/** The Navigation API with these pages behind, the last one on screen. */
function historyOf(...paths: string[]) {
  vi.stubGlobal('navigation', {
    currentEntry: { index: paths.length - 1 },
    entries: () => paths.map(path => ({ url: new URL(path, window.location.href).href })),
  });
}

/** Cancel, a save, a record just deleted: every page that is done with leaves by this one rule (CU-17tkuw6hyv9). */
describe('leavePage', () => {
  let go: ReturnType<typeof vi.spyOn>;
  const leave = (to: string, options?: LeavePageOptions) => leavePage({ replace }, to, options);

  beforeEach(() => {
    replace.mockReset();
    go = vi.spyOn(window.history, 'go').mockImplementation(() => undefined);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('goes back to the page this one was opened over, whichever it is', () => {
    historyOf('/scripts?search=disk', '/scripts/edit?id=1');
    leave('/scripts/details?id=1');
    expect(go).toHaveBeenCalledExactlyOnceWith(-1);
    expect(replace).not.toHaveBeenCalled();
  });

  it("goes past the entries the page added for itself (a paged table's pages)", () => {
    historyOf('/devices', '/devices/details?id=1', '/devices/details?id=1&page=2', '/devices/details/?id=1&page=3');
    leave('/devices');
    expect(go).toHaveBeenCalledExactlyOnceWith(-3);
  });

  it('takes another record of the same path for another page', () => {
    historyOf('/devices/details?id=1', '/devices/details?id=2');
    leave('/devices');
    expect(go).toHaveBeenCalledExactlyOnceWith(-1);
  });

  it.each([
    ['only this page is behind', ['/scripts/edit?id=1', '/scripts/edit?id=1&page=2']],
    ['nothing is behind', ['/scripts/edit?id=1']],
    ['the browser does not list its history', []],
    ["another site's page is behind", ['https://elsewhere.example/', '/scripts/edit?id=1']],
  ])('takes its place with the page given when %s', (_name, paths) => {
    if (paths.length > 0) historyOf(...paths);
    leave('/scripts/details?id=1');
    expect(replace).toHaveBeenCalledExactlyOnceWith('/scripts/details?id=1');
    expect(go).not.toHaveBeenCalled();
  });

  it('does not go back to a page it cannot read', () => {
    vi.stubGlobal('navigation', {
      currentEntry: { index: 1 },
      entries: () => [{ url: null }, { url: new URL('/scripts/new', window.location.href).href }],
    });
    leave('/scripts');
    expect(replace).toHaveBeenCalledExactlyOnceWith('/scripts');
  });

  it('exactly: goes back only when the page behind is the one named, any tab of it', () => {
    historyOf('/devices/details?id=1&tab=logs', '/devices/details/remote-desktop?id=1');
    leave('/devices/details?id=1', { exactly: true });
    expect(go).toHaveBeenCalledExactlyOnceWith(-1);

    historyOf('/tickets/dialog?id=7', '/devices/details/remote-desktop?id=1');
    leave('/devices/details?id=1', { exactly: true });
    historyOf('/devices/details?id=2', '/devices/details/remote-desktop?id=1');
    leave('/devices/details?id=1', { exactly: true });
    expect(go).toHaveBeenCalledOnce();
    expect(replace.mock.calls).toEqual([['/devices/details?id=1'], ['/devices/details?id=1']]);
  });

  it("tells a record from its list on the list's own path by the page's record param", () => {
    historyOf('/desk?page=2', '/desk?page=2&story=a');
    leave('/desk', { recordParam: 'story' });
    expect(go).toHaveBeenCalledExactlyOnceWith(-1);
  });

  it('is the same handler from render to render', () => {
    historyOf('/scripts', '/scripts/new');
    const handlers: (() => void)[] = [];
    function Page() {
      handlers.push(useLeavePage('/scripts'));
      return null;
    }
    const { rerender } = render(<Page />);
    rerender(<Page />);
    expect(typeof handlers[0]).toBe('function');
    act(() => handlers[0]());
    expect(go).toHaveBeenCalledExactlyOnceWith(-1);
  });
});
