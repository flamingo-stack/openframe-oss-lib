/* oxlint-disable testing-library/no-node-access, testing-library/no-container -- A story cover's square places: the
 * contract is one box (its size classes) loading, with a picture, without one and with a failed one, on a
 * decorative, aria-hidden box no `screen` query reaches. */
import { fireEvent, render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { SecurityStoryCover, type SecurityStoryCoverVariant } from '../security-story-cover';
import { STORY } from './fixtures';

const SQUARES: [SecurityStoryCoverVariant, string][] = [
  ['card', 'h-[72px] w-[72px]'],
  ['stage', 'h-[72px] w-[72px] @[720px]:h-[150px] @[720px]:w-[150px]'],
  ['story', 'aspect-square max-w-[320px]'],
];
const story = { ...STORY, coverUrl: 'https://example.com/cover.png' };

describe('SecurityStoryCover in a square place', () => {
  it.each(SQUARES)('%s keeps one box loading, with a picture, with none and with a failed one', (variant, box) => {
    const classes = box.split(' ');
    const { container, rerender } = render(<SecurityStoryCover variant={variant} loading />);
    expect(container.firstElementChild).toHaveClass(...classes);
    rerender(<SecurityStoryCover variant={variant} story={{ ...story, coverUrl: null }} />);
    expect(container.firstElementChild).toHaveClass(...classes);
    expect(container.querySelector('img')).toBeNull();
    expect(container.querySelector('svg')).not.toBeNull();
    rerender(<SecurityStoryCover variant={variant} story={story} />);
    const picture = container.querySelector('img');
    expect(picture).toHaveClass('object-contain');
    if (picture) fireEvent.error(picture);
    expect(container.querySelector('img')).toBeNull();
    expect(container.querySelector('svg')).not.toBeNull();
    expect(container.firstElementChild).toHaveClass(...classes);
  });
});
