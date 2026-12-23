/**
 * An FAQ answer is markdown wherever it is read: drawn as formatted text in the
 * accordion, stated as clean text in the FAQPage schema.
 */

import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import type { Faq } from '../../../types/faq';
import { FaqSection } from '../faq-section';
import { buildFaqJsonLdFromFaqs } from '../json-ld';

const faq = (id: number, answer: string) =>
  ({ id, question: `Question ${id}?`, answer, section: null }) as unknown as Faq;

const LINKED =
  'Our guide to [Windows Autopilot](https://www.flamingo.run/blog/windows-autopilot) covers **the setup**. Run `Get-Tpm`.';

/** The rendered document as markup: where `inert` is read without reaching into nodes. */
const markup = () => document.body.innerHTML;

describe('an FAQ answer', () => {
  it('is drawn as markdown: links, bold and code', () => {
    render(<FaqSection initialFaqs={[faq(1, LINKED)]} />);
    fireEvent.click(screen.getByRole('button', { name: 'Question 1?' }));
    expect(screen.getByRole('link', { name: 'Windows Autopilot' })).toHaveAttribute(
      'href',
      'https://www.flamingo.run/blog/windows-autopilot',
    );
    expect(screen.getByText('the setup').tagName).toBe('STRONG');
    expect(screen.getByText('Get-Tpm').tagName).toBe('CODE');
  });

  it('draws a list as a list', () => {
    render(<FaqSection initialFaqs={[faq(1, 'You need:\n\n- a license\n- a network')]} />);
    fireEvent.click(screen.getByRole('button', { name: 'Question 1?' }));
    expect(screen.getAllByRole('listitem').map(item => item.textContent)).toEqual(['a license', 'a network']);
  });

  it('draws an HTML link too, and keeps its nofollow', () => {
    render(
      <FaqSection
        initialFaqs={[faq(1, 'CISA has <a href="https://www.cisa.gov/irp" rel="nofollow">the basics</a>.')]}
      />,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Question 1?' }));
    const link = screen.getByRole('link', { name: 'the basics' });
    expect(link).toHaveAttribute('href', 'https://www.cisa.gov/irp');
    expect(link.getAttribute('rel')).toContain('nofollow');
  });

  it('takes no keyboard focus while it is closed', () => {
    render(<FaqSection initialFaqs={[faq(1, LINKED)]} />);
    expect(screen.getByText('Windows Autopilot')).toBeInTheDocument();
    expect(markup()).toContain('inert=""');
    fireEvent.click(screen.getByRole('button', { name: 'Question 1?' }));
    expect(markup()).not.toContain('inert=""');
  });

  it('is clean text in the FAQPage schema', () => {
    const schema = buildFaqJsonLdFromFaqs([faq(1, LINKED), faq(2, 'No.')]);
    expect(schema.mainEntity.map(entry => entry.acceptedAnswer.text)).toEqual([
      'Our guide to Windows Autopilot covers the setup. Run Get-Tpm.',
      'No.',
    ]);
  });
});
