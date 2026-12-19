import { act, fireEvent, render, screen } from '@testing-library/react';
import { createRef, useState } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { beforeEach, expect, it, vi } from 'vitest';
import { ChipTextarea, type ChipTextareaProps, type ChipTextareaRef, type TextChip } from '../chip-textarea';
import { LoadingScope } from '../loading-scope';
import { TEXTAREA_BOX_CLASS } from '../textarea';

const write = (token: string) => `{${token}}`;
/** The text with every `{name}` of `chips` as that chip. */
const parseWith = (chips: readonly TextChip[]) => (text: string) =>
  text
    .split(/(\{\w+\})/)
    .filter(Boolean)
    .map(part => chips.find(chip => write(chip.token) === part) ?? part);

const device: TextChip = { token: 'device', label: 'device' };
const saved = vi.fn<(value: string) => void>();
beforeEach(() => void saved.mockClear());
function Host({
  start,
  chips,
  handle,
  ...rest
}: { start: string; chips: readonly TextChip[]; handle?: React.Ref<ChipTextareaRef> } & Partial<ChipTextareaProps>) {
  const [value, setValue] = useState(start);
  return (
    <ChipTextarea
      ref={handle}
      aria-label="Request"
      value={value}
      onChange={next => {
        saved(next);
        setValue(next);
      }}
      parse={parseWith(chips)}
      write={write}
      {...rest}
    />
  );
}
/** A chip is an element of its own, so it alone is found by its whole label. */
const chipsCalled = (label: string) => screen.queryAllByText(label).length;
/** The last text of the box, a chip's own included. */
function lastText(box: HTMLElement): Text {
  const texts = document.createTreeWalker(box, NodeFilter.SHOW_TEXT);
  while (texts.nextNode());
  return texts.currentNode as Text;
}

it('shows a token as its chip and leaves every other text as written', () => {
  render(<Host start="Check {device} as {json}" chips={[device]} />);
  expect(screen.getByRole('textbox')).toHaveTextContent('Check device as {json}');
  expect(chipsCalled('device')).toBe(1);
});

it('inserts a chip at the end, apart from the word before it, when the caret was never in the box', () => {
  const handle = createRef<ChipTextareaRef>();
  render(<Host start="Check" chips={[device]} handle={handle} />);
  act(() => handle.current?.insert(device));
  expect(saved).toHaveBeenLastCalledWith('Check {device}');
  expect(chipsCalled('device')).toBe(1);
});

it('keeps what is typed, new lines included, and never redraws it under the caret', () => {
  render(<Host start="" chips={[device]} placeholder="Write the request" />);
  expect(screen.getByText('Write the request')).toBeInTheDocument();
  const box = screen.getByRole('textbox');
  box.focus();
  const typed = document.createTextNode('First\u00a0line {device}');
  box.replaceChildren(typed, document.createElement('br'), document.createTextNode('second'));
  fireEvent.input(box);
  expect(saved).toHaveBeenLastCalledWith('First line {device}\nsecond');
  expect(typed.isConnected).toBe(true);
  expect(screen.queryByText('Write the request')).toBeNull();
});

it('leaves the caret a place after a chip that ends the box, and keeps it out of the value', () => {
  render(<Host start="Check {device}" chips={[device]} />);
  const box = screen.getByRole('textbox');
  lastText(box).data += ' now';
  fireEvent.input(box);
  expect(saved).toHaveBeenLastCalledWith('Check {device} now');
});

it('deletes the chip that ends the box with one press', () => {
  render(<Host start="Check {device}" chips={[device]} />);
  const box = screen.getByRole('textbox');
  window.getSelection()?.collapse(lastText(box), 1);
  fireEvent.keyDown(box, { key: 'Backspace' });
  expect(lastText(box).data).toBe('device');
});

it('reads the break a browser keeps at the very end as no line', () => {
  render(<Host start="" chips={[device]} />);
  const box = screen.getByRole('textbox');
  box.replaceChildren(document.createTextNode('First'), document.createElement('br'));
  fireEvent.input(box);
  expect(saved).toHaveBeenLastCalledWith('First');
});

it('draws a chip again when it is called something else, and as text once its token names none', () => {
  const { rerender } = render(<Host start="Check {device}" chips={[device]} />);
  rerender(<Host start="Check {device}" chips={[{ token: 'device', label: 'computer' }]} />);
  expect(chipsCalled('computer')).toBe(1);
  rerender(<Host start="Check {device}" chips={[]} />);
  expect(chipsCalled('computer')).toBe(0);
  expect(screen.getByRole('textbox')).toHaveTextContent('Check {device}');
});

it("loads as the textarea's own box", () => {
  const html = renderToStaticMarkup(
    <LoadingScope>
      <Host start="Check" chips={[]} rows={3} />
    </LoadingScope>,
  );
  for (const cls of TEXTAREA_BOX_CLASS.split(' ')) expect(html).toContain(cls);
  expect(html).toContain('aria-hidden="true"');
});
