import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { Button, type ButtonProps } from '../button';

/**
 * A `Button` drawn as a link keeps the attributes its look is read from (`data-tone`, `data-state`): without them a
 * `link` value named with the primary tone came out in the secondary text. Every way a Button becomes an anchor is here.
 */
const ANCHORS: [string, Partial<ButtonProps>][] = [
  ['`href`', { href: '/devices' }],
  ['`linkProps`', { linkProps: { href: '/devices' } }],
  ['`download`', { href: '/report.pdf', download: true }],
  ['`href` with a split icon', { href: '/devices', splitIcon: <svg /> }],
  ['`download` with a split icon', { href: '/report.pdf', download: true, splitIcon: <svg /> }],
];

describe('a Button drawn as a link', () => {
  it.each(ANCHORS)('%s: passes its `data-*` attributes to the anchor', (_way, props) => {
    render(
      <Button {...props} data-tone="primary" data-state="active">
        Reception 1
      </Button>,
    );
    const link = screen.getByRole('link', { name: 'Reception 1' });
    expect(link).toHaveAttribute('data-tone', 'primary');
    expect(link).toHaveAttribute('data-state', 'active');
  });

  it.each(ANCHORS)("%s: leaves a button's own attributes off the anchor", (_way, props) => {
    render(
      <Button {...props} type="submit" name="device">
        Reception 1
      </Button>,
    );
    const link = screen.getByRole('link', { name: 'Reception 1' });
    expect(link).not.toHaveAttribute('type');
    expect(link).not.toHaveAttribute('name');
  });
});
