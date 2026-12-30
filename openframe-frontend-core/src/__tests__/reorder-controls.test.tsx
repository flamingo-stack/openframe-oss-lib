/**
 * A reorderable row on a page the server renders. The server knows neither the pointer nor the width, and the browser
 * paints its HTML before the app starts: the row carries both reorder controls there and CSS shows one, so a mouse user
 * never sees the up/down pair turn into the drag handle. Once the device has answered, only its control is rendered.
 */
import { act, render, renderHook, within } from '@testing-library/react';
import type { ReactNode } from 'react';
import { hydrateRoot, type Root } from 'react-dom/client';
import { renderToString } from 'react-dom/server';
import { FormProvider, useForm } from 'react-hook-form';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { ScheduleFormData } from '../components/features/scripts/schedule-form/schedule-form-types';
import { EMPTY_SCHEDULE_SCRIPT_ROW } from '../components/features/scripts/schedule-form/schedule-form-types';
import { ScheduleScriptsField } from '../components/features/scripts/schedule-form/schedule-scripts-field';
import { TicketStatusConfigList } from '../components/features/ticket-status-config-list/ticket-status-config-list';
import { TicketStatusConfigRow } from '../components/ui/ticket-status-config-row';
import { DRAG_AND_DROP_MEDIA_QUERY, useReorderControls } from '../hooks/ui/use-drag-and-drop-enabled';

/** A device: can it drag, and is the window at least a tablet wide. */
interface Device {
  canDrag: boolean;
  wide: boolean;
}
const MOUSE: Device = { canDrag: true, wide: true };
const PHONE: Device = { canDrag: false, wide: false };
const TABLET: Device = { canDrag: false, wide: true };

/** What each test leaves behind, undone after it. */
const cleanups: (() => void)[] = [];

/** The four classes the two forms are hidden by, as the stylesheet resolves them on this device. */
function paintOn({ canDrag, wide }: Device) {
  const hidden = [canDrag ? 'can-drag' : 'no-drag', wide ? 'content-md' : 'content-max-md'];
  const style = document.createElement('style');
  style.textContent = hidden.map(variant => `.${variant}\\:hidden { display: none; }`).join('\n');
  document.head.append(style);
  cleanups.push(() => style.remove());
}

/** The same device's answers to the app. */
function answerOn({ canDrag, wide }: Device) {
  window.matchMedia = (query: string) =>
    ({
      matches: query === DRAG_AND_DROP_MEDIA_QUERY ? canDrag : wide,
      media: query,
      addEventListener: () => {},
      removeEventListener: () => {},
    }) as unknown as MediaQueryList;
}

const originalMatchMedia = window.matchMedia;
afterEach(() => {
  for (const cleanup of cleanups.splice(0).reverse()) cleanup();
  window.matchMedia = originalMatchMedia;
});

function StatusList({ loading }: { loading?: boolean }) {
  return (
    <TicketStatusConfigList
      items={
        loading
          ? []
          : [
              { id: 'a', name: 'Waiting' },
              { id: 'b', name: 'Parts' },
            ]
      }
      loading={loading}
      skeletonRows={2}
      onReorder={() => {}}
      getItemLabel={index => `status ${index}`}
      renderRow={(item, args) => (
        <TicketStatusConfigRow
          variant="custom"
          statusKey={item.id}
          name={item.name}
          dragHandleProps={args.dragHandleProps}
          moveButtons={args.moveButtons}
        />
      )}
    />
  );
}

function ScheduleScripts() {
  const form = useForm<ScheduleFormData>({
    defaultValues: {
      supportedPlatforms: [],
      scripts: [EMPTY_SCHEDULE_SCRIPT_ROW, EMPTY_SCHEDULE_SCRIPT_ROW],
    } as unknown as ScheduleFormData,
  });
  return (
    <FormProvider {...form}>
      <ScheduleScriptsField showErrors={false} renderScriptSearch={() => <input aria-label="Select Script" />} />
    </FormProvider>
  );
}

const HANDLE = /^(Drag|Reorder)/;
const MOVE = /^Move .* (up|down)$/;
const REMOVE = /^Remove script/;
const FOLD = /^Edit Default/;
const ADD_PARAM = /^Add (Script Argument|Environment Var)/;

/** Buttons a visitor sees (`hidden: true` counts the ones in the HTML). */
const count = (page: HTMLElement, name: RegExp, hidden = false) =>
  within(page).queryAllByRole('button', { name, hidden }).length;

/** The page as the server sent it. */
function serve(page: ReactNode) {
  const container = document.createElement('div');
  container.innerHTML = renderToString(page);
  document.body.append(container);
  cleanups.push(() => container.remove());
  return container;
}

/** The app starting on the server's HTML; what React reported about it. */
async function hydrate(container: HTMLElement, page: ReactNode) {
  const reported: unknown[] = [];
  const errors = vi.spyOn(console, 'error').mockImplementation((...args) => reported.push(args));
  await act(async () => {
    const root: Root = hydrateRoot(container, page, { onRecoverableError: error => reported.push(error) });
    cleanups.push(() => act(() => root.unmount()));
    await Promise.resolve();
  });
  errors.mockRestore();
  return reported;
}

describe.each([
  ['ticket statuses', <StatusList key="rows" />],
  ['the scripts of a schedule', <ScheduleScripts key="cards" />],
])('%s', (_name, page) => {
  it.each([
    ['a mouse', MOUSE, { handles: 2, moves: 0 }],
    ['a phone', PHONE, { handles: 0, moves: 4 }],
    ['a tablet', TABLET, { handles: 0, moves: 4 }],
  ])('show %s its own control in the server HTML, and keep only it', async (_case, device, { handles, moves }) => {
    paintOn(device);
    const html = serve(page);
    expect([count(html, HANDLE), count(html, MOVE)]).toEqual([handles, moves]);

    answerOn(device);
    expect(await hydrate(html, page)).toEqual([]);
    expect([count(html, HANDLE), count(html, MOVE)]).toEqual([handles, moves]);
    expect([count(html, HANDLE, true), count(html, MOVE, true)]).toEqual([handles, moves]);
  });
});

it('ticket statuses that load carry both controls in the server HTML too', async () => {
  const html = serve(<StatusList loading />);
  expect([count(html, HANDLE, true), count(html, MOVE, true)]).toEqual([2, 4]);
  answerOn(MOUSE);
  expect(await hydrate(html, <StatusList loading />)).toEqual([]);
  expect([count(html, HANDLE, true), count(html, MOVE, true)]).toEqual([2, 0]);
});

describe('a schedule script card', () => {
  it.each([
    ['a mouse', MOUSE, { folds: 0, editors: 4 }],
    ['a phone', PHONE, { folds: 4, editors: 0 }],
    ['a tablet', TABLET, { folds: 0, editors: 4 }],
  ])('shows %s one remove button and one form of the parameters', async (_case, device, { folds, editors }) => {
    paintOn(device);
    const html = serve(<ScheduleScripts />);
    const seen = () => [count(html, REMOVE), count(html, FOLD), count(html, ADD_PARAM)];
    expect(seen()).toEqual([2, folds, editors]);

    answerOn(device);
    expect(await hydrate(html, <ScheduleScripts />)).toEqual([]);
    expect(seen()).toEqual([2, folds, editors]);
    expect([count(html, REMOVE, true), count(html, FOLD, true), count(html, ADD_PARAM, true)]).toEqual(seen());
  });
});

describe('useReorderControls', () => {
  it('never answers "both" in a render that was not HTML', () => {
    answerOn(MOUSE);
    const seen: string[] = [];
    const { result } = renderHook(() => {
      const controls = useReorderControls();
      seen.push(controls);
      return controls;
    });
    expect(seen).not.toContain('both');
    expect(result.current).toBe('drag');
  });

  it('draws the buttons where nothing answers', () => {
    const { container } = render(<StatusList />);
    expect([count(container, HANDLE, true), count(container, MOVE, true)]).toEqual([0, 4]);
  });
});
