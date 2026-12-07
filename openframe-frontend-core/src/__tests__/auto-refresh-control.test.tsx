import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AUTO_REFRESH_OFF, AutoRefreshControl } from '../components/ui/auto-refresh-control';

/**
 * The table's auto-refresh picker: its caption keeps an interval's lowercase unit (the design's "original case"
 * caption) while Off keeps the caps, and a tooltip says what it does. jsdom draws no CSS, so the casing is locked on
 * the class that sets it; that "30s" really renders lowercase is checked in the browser. jsdom's `:focus-visible` is
 * true for the first focus only, so each focus here says which kind it is: keyboard focus (visible) or the focus the
 * menu hands back after a mouse pick (not visible).
 */

function trigger(name: RegExp = /^Auto-refresh:/) {
  return screen.getByRole('button', { name });
}

type FocusKind = 'keyboard' | 'after a mouse pick' | 'after a touch pick';

function focusComesFrom(kind: FocusKind) {
  const matches = Element.prototype.matches;
  vi.spyOn(Element.prototype, 'matches').mockImplementation(function (this: Element, selector: string) {
    return selector === ':focus-visible' ? kind === 'keyboard' : matches.call(this, selector);
  });
}

function focusAs(kind: FocusKind, element: HTMLElement = trigger()) {
  focusComesFrom(kind);
  act(() => element.focus());
}

/** The pointer leaves the button for the menu, clicks a row, and the menu hands focus back to the button. */
function pickWithMouse(name: string) {
  focusComesFrom('after a mouse pick');
  fireEvent.pointerLeave(trigger(), { pointerType: 'mouse' });
  fireEvent.click(screen.getByRole('menuitemradio', { name }));
  act(() => {
    vi.advanceTimersByTime(400);
  });
}

function hover() {
  fireEvent.pointerMove(trigger(), { pointerType: 'mouse' });
  // The tooltip's open delay.
  act(() => {
    vi.advanceTimersByTime(400);
  });
}

afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('AutoRefreshControl caption', () => {
  it.each(['10s', '30s', '1m', '5m'])('keeps the lowercase unit of %s', value => {
    render(<AutoRefreshControl value={value} onChange={vi.fn()} />);

    expect(within(trigger()).getByText(value)).toHaveClass('normal-case');
  });

  it('keeps Off in the caption caps', () => {
    render(<AutoRefreshControl value={AUTO_REFRESH_OFF} onChange={vi.fn()} />);

    expect(within(trigger()).getByText('Off')).not.toHaveClass('normal-case');
  });

  it('keeps its accessible name', () => {
    render(<AutoRefreshControl value="30s" onChange={vi.fn()} />);

    expect(trigger()).toHaveAccessibleName('Auto-refresh: 30s');
  });

  it('lists the intervals in the menu as they are written', () => {
    render(<AutoRefreshControl value="30s" onChange={vi.fn()} />);
    fireEvent.pointerDown(trigger(), { button: 0, pointerType: 'mouse' });

    for (const label of ['Off', '10s', '30s', '1m', '5m']) {
      expect(screen.getByRole('menuitemradio', { name: label })).toBeInTheDocument();
    }
  });

  it('closes an open menu when it becomes disabled', async () => {
    const onChange = vi.fn();
    const { rerender } = render(<AutoRefreshControl value="30s" onChange={onChange} />);
    fireEvent.pointerDown(trigger(), { button: 0, pointerType: 'mouse' });
    await screen.findByRole('menu');

    rerender(<AutoRefreshControl value="30s" onChange={onChange} disabled />);

    expect(screen.queryByRole('menu')).toBeNull();
  });

  it('does not open while disabled', () => {
    render(<AutoRefreshControl value="30s" onChange={vi.fn()} disabled />);
    fireEvent.pointerDown(trigger(), { button: 0, pointerType: 'mouse' });

    expect(screen.queryByRole('menu')).toBeNull();
  });
});

describe('AutoRefreshControl tooltip', () => {
  it('names the selected interval on keyboard focus', async () => {
    render(<AutoRefreshControl value="30s" onChange={vi.fn()} />);
    focusAs('keyboard');

    expect(await screen.findByRole('tooltip')).toHaveTextContent('Auto-refresh every 30s');
  });

  it('says auto-refresh is off', async () => {
    render(<AutoRefreshControl value={AUTO_REFRESH_OFF} onChange={vi.fn()} />);
    focusAs('keyboard');

    expect(await screen.findByRole('tooltip')).toHaveTextContent('Auto-refresh is off');
  });

  it('opens on hover', () => {
    vi.useFakeTimers();
    render(<AutoRefreshControl value="1m" onChange={vi.fn()} />);
    hover();

    expect(screen.getByRole('tooltip')).toHaveTextContent('Auto-refresh every 1m');
  });

  it('builds the copy from the control name', async () => {
    render(<AutoRefreshControl value="10s" onChange={vi.fn()} label="Live tail" />);
    focusAs('keyboard', trigger(/^Live tail:/));

    expect(await screen.findByRole('tooltip')).toHaveTextContent('Live tail every 10s');
  });

  it('is gone while the menu is open, through the keyboard walk over its rows', async () => {
    render(<AutoRefreshControl value="30s" onChange={vi.fn()} />);
    focusAs('keyboard');
    await screen.findByRole('tooltip');

    fireEvent.keyDown(trigger(), { key: 'Enter' });
    await screen.findByRole('menu');
    expect(screen.queryByRole('tooltip')).toBeNull();

    fireEvent.keyDown(screen.getByRole('menuitemradio', { name: 'Off' }), { key: 'ArrowDown' });
    expect(screen.queryByRole('tooltip')).toBeNull();
  });

  it('is gone while the menu is open, with the pointer back on the button', async () => {
    render(<AutoRefreshControl value="30s" onChange={vi.fn()} />);
    fireEvent.pointerDown(trigger(), { button: 0, pointerType: 'mouse' });
    await screen.findByRole('menu');

    vi.useFakeTimers();
    hover();
    expect(screen.queryByRole('tooltip')).toBeNull();
  });

  it('stays hidden on the focus the menu hands back after a mouse pick', () => {
    vi.useFakeTimers();
    render(<AutoRefreshControl value="1m" onChange={vi.fn()} />);
    focusAs('after a mouse pick');
    act(() => {
      vi.advanceTimersByTime(400);
    });

    expect(screen.queryByRole('tooltip')).toBeNull();
  });

  it('stays hidden on the focus after a touch pick, a tap not counting as a hover', () => {
    vi.useFakeTimers();
    render(<AutoRefreshControl value="1m" onChange={vi.fn()} />);
    fireEvent.pointerMove(trigger(), { pointerType: 'touch' });
    focusAs('after a touch pick');
    act(() => {
      vi.advanceTimersByTime(400);
    });

    expect(screen.queryByRole('tooltip')).toBeNull();
  });

  it('stays hidden after a mouse pick made while it was showing', () => {
    vi.useFakeTimers();
    const onChange = vi.fn();
    render(<AutoRefreshControl value="30s" onChange={onChange} />);
    hover();
    expect(screen.getByRole('tooltip')).toBeInTheDocument();

    fireEvent.pointerDown(trigger(), { button: 0, pointerType: 'mouse' });
    pickWithMouse('10s');

    expect(onChange).toHaveBeenCalledWith('10s');
    expect(screen.queryByRole('tooltip')).toBeNull();
  });

  it('stays hidden after a mouse pick when the hover delay ran out with the menu open', () => {
    vi.useFakeTimers();
    render(<AutoRefreshControl value="30s" onChange={vi.fn()} />);
    fireEvent.pointerMove(trigger(), { pointerType: 'mouse' });
    fireEvent.pointerDown(trigger(), { button: 0, pointerType: 'mouse' });
    act(() => {
      vi.advanceTimersByTime(400);
    });

    pickWithMouse('1m');

    expect(screen.queryByRole('tooltip')).toBeNull();
  });

  it('stays hidden on a disabled control', () => {
    vi.useFakeTimers();
    render(<AutoRefreshControl value="30s" onChange={vi.fn()} disabled />);
    hover();

    expect(screen.queryByRole('tooltip')).toBeNull();
  });
});
