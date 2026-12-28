/** A portrait card's cover: a wide one fills the box, any other is shown whole on the colour of its own edge. */

import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { EntityPortraitCard } from '../entity-portrait-card';

vi.mock('../../../../hooks/ui/use-image-edge-color', () => ({
  useImageEdgeColor: (url: string | null, fallback: string) => (url ? 'rgb(16, 16, 20)' : fallback),
}));

const card = (imageUrl: string) => (
  <EntityPortraitCard href="/podcasts/1" title="A podcast" imageUrl={imageUrl} imageAlt="Cover" />
);
const load = (naturalWidth: number, naturalHeight: number) => {
  const cover = screen.getByAltText('Cover');
  Object.defineProperties(cover, {
    naturalWidth: { value: naturalWidth, configurable: true },
    naturalHeight: { value: naturalHeight, configurable: true },
  });
  fireEvent.load(cover);
};

describe('EntityPortraitCard cover', () => {
  it('fills the box with a wide cover, and shows a square one whole on its edge colour', () => {
    const { rerender } = render(card('/covers/wide.jpg'));
    load(1200, 630);
    expect(screen.getByAltText('Cover')).toHaveClass('object-cover');

    // Another picture starts unmeasured: never drawn by the shape of the one before.
    rerender(card('/covers/square.jpg'));
    load(600, 600);
    expect(screen.getByAltText('Cover')).toHaveClass('object-contain');
    expect(screen.getByAltText('Cover').parentElement?.style.backgroundColor).toBe('rgb(16, 16, 20)');
    rerender(card('/covers/next.jpg'));
    expect(screen.getByAltText('Cover')).toHaveClass('object-cover');
  });
});
