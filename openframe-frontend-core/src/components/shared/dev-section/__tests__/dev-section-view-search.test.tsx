import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it } from 'vitest';
import { mockReplace, setMockSearchParams } from '../../../../../vitest.setup';
import { DevSectionView } from '../dev-section-view';

const address = () =>
  Object.fromEntries(new URL(String(mockReplace.mock.lastCall?.[0]), 'https://x.test').searchParams);

beforeEach(() => mockReplace.mockReset());
afterEach(() => setMockSearchParams(new URLSearchParams()));

it('keeps the search of a section in its address, on Enter, and takes it off with the text', () => {
  const { rerender } = render(<DevSectionView sectionKey="releases">{null}</DevSectionView>);
  const field = screen.getByRole('textbox');
  fireEvent.change(field, { target: { value: ' printer ' } });
  expect(mockReplace).not.toHaveBeenCalled();
  fireEvent.keyDown(field, { key: 'Enter' });
  expect(address()).toEqual({ search: 'printer' });

  setMockSearchParams(new URLSearchParams('search=printer&release_status=beta'));
  rerender(<DevSectionView sectionKey="releases">{null}</DevSectionView>);
  expect(field).toHaveValue('printer');
  fireEvent.change(field, { target: { value: '' } });
  expect(address()).toEqual({ release_status: 'beta' });
});
