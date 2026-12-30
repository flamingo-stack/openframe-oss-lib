/**
 * The value fields of `ColorPickerInput` commit what was typed, and nothing else. Moving through them with Tab must not
 * touch the colour: HSL channels are rounded, so a hex rebuilt from them is usually a different colour
 * (#f0c674 is hsl(40, 81, 70), which is #f0c775).
 */

import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ColorPickerInput } from '../color-preset-select';

type Format = 'HEX' | 'RGB' | 'HSL';

const FIELDS: Record<Format, string[]> = {
  HEX: ['Hex color value'],
  RGB: ['Red', 'Green', 'Blue'],
  HSL: ['Hue', 'Saturation', 'Lightness'],
};

const onChange = vi.fn<(color: string) => void>();

/** A form field: what the picker reports is what it is given back. */
function Host({ initial }: { initial: string }) {
  const [color, setColor] = useState(initial);
  return (
    <ColorPickerInput
      value={color}
      onChange={next => {
        onChange(next);
        setColor(next);
      }}
    />
  );
}

const field = (name: string) => screen.getByRole<HTMLInputElement>('textbox', { name });

async function openPicker(initial: string, format: Format) {
  render(<Host initial={initial} />);
  fireEvent.click(screen.getByRole('button', { name: 'Pick custom color' }));
  const formatButton = await screen.findByRole('button', { name: 'Color format: HEX' });
  if (format === 'HEX') return;
  fireEvent.keyDown(formatButton, { key: 'Enter' });
  fireEvent.click(await screen.findByRole('menuitem', { name: format }));
  await waitFor(() => expect(screen.queryByRole('menu')).not.toBeInTheDocument());
}

/** Focus each field in turn, then leave the last one: what Tab does, with real focus and blur events. */
function tabThrough(names: string[]) {
  for (const name of names) {
    act(() => field(name).focus());
    expect(field(name)).toHaveFocus();
  }
  for (const name of names.slice(-1)) leave(name);
}

function leave(name: string) {
  act(() => field(name).blur());
}

function type(name: string, text: string) {
  act(() => field(name).focus());
  fireEvent.change(field(name), { target: { value: text } });
}

beforeEach(() => {
  onChange.mockClear();
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue(new DOMRect(100, 100, 200, 48));
});
afterEach(() => vi.restoreAllMocks());

describe('ColorPickerInput fields, nothing typed', () => {
  it.each<[Format, string, string]>([
    ['HSL', '#f0c674', 'a colour its rounded channels cannot rebuild'],
    ['RGB', '#f0c674', 'a colour'],
    ['HEX', '#f0c674', 'a colour'],
    ['HSL', '#F0C674', 'an uppercase colour'],
    ['RGB', '#F0C674', 'an uppercase colour'],
    ['HEX', '#F0C674', 'an uppercase colour'],
    ['HSL', '', 'no colour yet'],
    ['RGB', '', 'no colour yet'],
    ['HEX', '', 'no colour yet'],
    ['HSL', '#abc', 'a short hex, which the channels cannot read'],
    ['RGB', '#abc', 'a short hex, which the channels cannot read'],
  ])('%s: moving through the fields of %j (%s) does not call onChange', async (format, color) => {
    await openPicker(color, format);
    tabThrough(FIELDS[format]);
    expect(onChange).not.toHaveBeenCalled();
  });

  it.each<[Format, string]>([
    ['HSL', 'Hue'],
    ['RGB', 'Red'],
    ['HEX', 'Hex color value'],
  ])('%s: Enter in %s does not call onChange', async (format, name) => {
    await openPicker('#f0c674', format);
    fireEvent.keyDown(field(name), { key: 'Enter' });
    expect(onChange).not.toHaveBeenCalled();
  });
});

describe('ColorPickerInput fields, the same value typed', () => {
  it.each<[Format, string, string, string, string]>([
    ['HSL', '#ff0000', 'Saturation', '150', '100'],
    ['HSL', '#f0c674', 'Hue', '040', '40'],
    ['RGB', '#ffc674', 'Red', '999', '255'],
    ['HEX', '#f0c674', 'Hex color value', 'F0C674', '#f0c674'],
  ])('%s of %s: %s given %s shows %s again and does not call onChange', async (format, color, name, text, shown) => {
    await openPicker(color, format);
    type(name, text);
    leave(name);
    expect(onChange).not.toHaveBeenCalled();
    expect(field(name)).toHaveValue(shown);
  });
});

describe('ColorPickerInput fields, a new value typed', () => {
  const CASES: [Format, string, string, string][] = [
    ['HSL', 'Hue', '200', '#75c7f0'],
    ['HSL', 'Saturation', '150', '#ffcc66'],
    ['HSL', 'Lightness', '0', '#000000'],
    ['RGB', 'Red', '10', '#0ac674'],
    ['RGB', 'Blue', '999', '#f0c6ff'],
    ['HEX', 'Hex color value', '4DB6AC', '#4db6ac'],
  ];

  it.each(CASES)('%s: %s given %s commits %s on blur', async (format, name, text, expected) => {
    await openPicker('#f0c674', format);
    type(name, text);
    expect(onChange).not.toHaveBeenCalled();
    leave(name);
    expect(onChange.mock.calls).toEqual([[expected]]);
  });

  it.each(CASES)('%s: %s given %s commits %s on Enter, once', async (format, name, text, expected) => {
    await openPicker('#f0c674', format);
    type(name, text);
    fireEvent.keyDown(field(name), { key: 'Enter' });
    expect(onChange.mock.calls).toEqual([[expected]]);
    leave(name);
    expect(onChange.mock.calls).toEqual([[expected]]);
  });

  it('HSL: a hue typed on a grey, which has none, does not wait in the field for the next Tab', async () => {
    await openPicker('#888888', 'HSL');
    type('Hue', '200');
    leave('Hue');
    expect(field('Hue')).toHaveValue('0');
    type('Saturation', '50');
    leave('Saturation');
    expect(onChange).toHaveBeenLastCalledWith('#c34b4b');
    onChange.mockClear();
    tabThrough(FIELDS.HSL);
    expect(onChange).not.toHaveBeenCalled();
  });

  it.each<[Format, string, string, string]>([
    ['HSL', 'Hue', '', '40'],
    ['RGB', 'Red', '', '240'],
    ['HEX', 'Hex color value', '#12', '#f0c674'],
  ])('%s: %s given %j goes back to %s', async (format, name, text, shown) => {
    await openPicker('#f0c674', format);
    type(name, text);
    leave(name);
    expect(onChange).not.toHaveBeenCalled();
    expect(field(name)).toHaveValue(shown);
  });
});
