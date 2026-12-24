import { render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Autocomplete } from '../autocomplete';
import { Field, type FieldRenderProps } from '../field';
import { TagsInput } from '../tags-input';

/** A control that draws its own input still takes `Field`'s props, so the visible label names the input itself. */
const CONTROLS: [string, (field: FieldRenderProps) => React.ReactNode][] = [
  ['Autocomplete', field => <Autocomplete {...field} options={[]} value={null} onChange={vi.fn()} />],
  [
    'Autocomplete, many values',
    field => <Autocomplete {...field} multiple options={[]} value={[]} onChange={vi.fn()} />,
  ],
  ['TagsInput', field => <TagsInput {...field} value={[]} onChange={vi.fn()} />],
];

describe.each(CONTROLS)('%s in a Field', (_name, control) => {
  it('is named by the label, and carries its required and error state', () => {
    render(
      <Field label="Command" required error="Pick one">
        {control}
      </Field>,
    );
    const input = screen.getByRole('textbox', { name: /^Command/ });
    expect(input).toHaveAttribute('aria-required', 'true');
    expect(input).toHaveAttribute('aria-invalid', 'true');
    expect(input).toHaveAccessibleDescription('Pick one');
  });
});

it('takes a name of its own where no label is shown', () => {
  render(<Autocomplete aria-label="Record to try" options={[]} value={null} onChange={vi.fn()} />);
  expect(screen.getByRole('textbox', { name: 'Record to try' })).toBeInTheDocument();
});

describe.each<[string, (own: { label: string; id?: string }) => React.ReactNode]>([
  ['Autocomplete', own => <Autocomplete {...own} options={[]} value={null} onChange={vi.fn()} />],
  ['TagsInput', own => <TagsInput {...own} value={[]} onChange={vi.fn()} />],
])('%s with a label of its own', (_name, control) => {
  it('is named by it, with or without an id from its form', () => {
    const { rerender } = render(control({ label: 'Tags' }));
    expect(screen.getByRole('textbox', { name: 'Tags' })).toBeInTheDocument();
    rerender(control({ label: 'Tags', id: 'post-tags' }));
    expect(screen.getByRole('textbox', { name: 'Tags' })).toHaveAttribute('id', 'post-tags');
  });
});
