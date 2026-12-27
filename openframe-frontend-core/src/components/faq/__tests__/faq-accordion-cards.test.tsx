/**
 * The FAQ list: every question is its own card, closed at first, opened by its button (mouse or keyboard) or by a link
 * straight to it. The answers are in the page while closed, and the loading form is built from the same cards.
 */

import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Faq } from '../../../types/faq';
import { FaqAccordion } from '../../faq-accordion';
import { FaqSection } from '../faq-section';

const ITEMS = [
  { id: 1, question: 'Do I pay per technician?', answer: 'No, per device.' },
  { id: 2, question: 'Is there a trial?', answer: 'Yes.' },
];
const button = (name: string) => screen.getByRole('button', { name });

beforeEach(() => {
  vi.stubGlobal(
    'IntersectionObserver',
    class {
      observe() {}
      disconnect() {}
    },
  );
});
afterEach(() => {
  window.location.hash = '';
  vi.unstubAllGlobals();
});

describe('FaqAccordion', () => {
  it('starts with every question closed and every answer in the page', () => {
    render(<FaqAccordion items={ITEMS} />);
    expect(screen.getAllByRole('button', { expanded: false })).toHaveLength(2);
    expect(screen.getByText('No, per device.')).toBeInTheDocument();
  });

  it('opens one question without closing another, and says so to a screen reader', () => {
    render(<FaqAccordion items={ITEMS} />);
    fireEvent.click(button('Do I pay per technician?'));
    fireEvent.click(button('Is there a trial?'));
    expect(screen.getAllByRole('button', { expanded: true })).toHaveLength(2);
    expect(screen.getByRole('region', { name: 'Do I pay per technician?' })).toHaveTextContent('No, per device.');
    fireEvent.click(button('Do I pay per technician?'));
    expect(button('Do I pay per technician?')).toHaveAttribute('aria-expanded', 'false');
  });

  it('puts each question in a real button inside its heading, so Enter and Space work', () => {
    render(<FaqAccordion items={ITEMS} />);
    expect(button('Is there a trial?').tagName).toBe('BUTTON');
    expect(screen.getByRole('heading', { level: 3, name: 'Is there a trial?' })).toContainElement(
      button('Is there a trial?'),
    );
  });

  it('never animates the element Radix measures, whose own transitions it turns off on every toggle', () => {
    render(<FaqAccordion items={ITEMS} defaultOpenIds={[1]} />);
    const answer = screen.getByRole('region', { name: 'Do I pay per technician?' });
    expect(answer.className).not.toContain('transition');
    expect(answer.firstElementChild?.className).toContain('transition-[grid-template-rows,opacity]');
  });

  it('draws the loading form from the same cards', () => {
    // Read from the markup: the card's own classes, however many cards there are.
    const cards = () => document.body.innerHTML.split('rounded-lg border border-ods-border bg-ods-card').length - 1;
    const { rerender } = render(<FaqAccordion items={ITEMS} loading skeletonCount={2} />);
    expect(screen.queryAllByRole('button')).toHaveLength(0);
    expect(cards()).toBe(2);
    rerender(<FaqAccordion items={ITEMS} />);
    expect(cards()).toBe(2);
  });
});

describe('a link straight to one question', () => {
  it('opens that question and leaves the others closed', () => {
    window.location.hash = '#faq-item-2';
    render(<FaqSection initialFaqs={ITEMS.map(item => ({ ...item, section: null })) as unknown as Faq[]} />);
    expect(button('Is there a trial?')).toHaveAttribute('aria-expanded', 'true');
    expect(button('Do I pay per technician?')).toHaveAttribute('aria-expanded', 'false');
  });
});
