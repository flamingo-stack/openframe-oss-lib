import { render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { TagsInput } from '../tags-input';

const field = (tags: string[], loading: boolean) => <TagsInput value={tags} onChange={() => {}} loading={loading} />;

it('keeps the room of the tags it is told of while they are read, with nothing to press', () => {
  const { rerender } = render(field(['Quillbench, Inc.', 'Acrobat'], true));
  expect(screen.getByText('Quillbench, Inc.')).toHaveClass('text-transparent');
  expect(screen.queryByRole('button', { name: /Remove/ })).toBeNull();
  rerender(field(['Quillbench, Inc.', 'Acrobat'], false));
  expect(screen.getByText('Quillbench, Inc.')).not.toHaveClass('text-transparent');
  expect(screen.getByRole('button', { name: 'Remove Acrobat tag' })).toBeInTheDocument();
});
