import { render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';

import { ContentCardFrame } from '../content-card-frame';

it('lights up under the pointer, unless a click does nothing on it', () => {
  render(
    <>
      <ContentCardFrame aria-label="opens">a</ContentCardFrame>
      <ContentCardFrame aria-label="still" interactive={false}>
        b
      </ContentCardFrame>
    </>,
  );
  expect(screen.getByRole('article', { name: 'opens' }).className).toContain('hover:border-ods-accent');
  const still = screen.getByRole('article', { name: 'still' });
  expect(still.className).not.toContain('hover:');
  expect(still).toHaveClass('rounded-2xl', 'border', 'border-ods-border');
  expect(still).not.toHaveAttribute('interactive');
});
