import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { InfoSection, type InfoSectionTextValue } from '../info-section';

const PSA_URL = 'https://psa.example.com/tickets/48213';

function drawValue(value: InfoSectionTextValue) {
  return render(<InfoSection rows={[{ id: 'psa', label: 'PSA Ticket', value }]} />);
}

describe('InfoSection: a value that opens something', () => {
  it.each([
    ['link', { text: 'halo #48213', href: PSA_URL }],
    ['button', { text: 'halo #48213', onClick: () => {} }],
  ] as const)('drawn as a %s, it reads in the primary text at the size of a plain value', (role, value) => {
    drawValue(value);
    expect(screen.getByRole(role, { name: 'halo #48213' })).toHaveAttribute('data-tone', 'primary');
    expect(screen.getByText('halo #48213')).toHaveClass('text-h4');
  });

  it('opened in a new tab, it has an arrow after the text that its name leaves out', () => {
    drawValue({ text: 'halo #48213', href: PSA_URL, openInNewTab: true });
    const link = screen.getByRole('link', { name: 'halo #48213' });
    expect(link).toHaveAttribute('href', PSA_URL);
    expect(link).toHaveAttribute('target', '_blank');
    expect(link).toHaveAttribute('rel', 'noopener noreferrer');
    expect(link.innerHTML).toMatch(/halo #48213<\/span>.*<svg[^>]*aria-hidden="true"/);
  });

  it.each([
    ['it opens in the same tab', { text: 'Reception 1', href: '/devices/details?id=1' }],
    ['there is nothing to open', { text: 'halo #48213', openInNewTab: true }],
  ])('has no arrow when %s', (_when, value) => {
    const { container } = drawValue(value);
    expect(container.innerHTML).toContain(value.text);
    expect(container.innerHTML).not.toContain('<svg');
  });
});
