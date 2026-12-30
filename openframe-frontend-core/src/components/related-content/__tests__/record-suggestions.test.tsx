/**
 * The end of a record's page. A page that suggests no related content draws no such section, loading or loaded: its
 * title and skeleton once appeared while the page loaded and then went, and every story page moved.
 */
import { render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { Faq } from '../../../types/faq';
import { LoadingScope } from '../../ui/loading-scope';
import { RecordSuggestions } from '../record-suggestions';

const fetchMock = vi.fn<typeof fetch>();
beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => vi.unstubAllGlobals());

const FAQS = [{ id: 1, question: 'Am I affected?', answer: 'No.', section: null }] as unknown as Faq[];
const sections = () => screen.getAllByRole('heading', { level: 2, hidden: true }).map(heading => heading.textContent);
const page = (relatedTypes: string[]) => (
  <RecordSuggestions
    entityType="blog_post"
    entityId="1"
    relatedTypes={relatedTypes}
    initialRefs={[]}
    initialFaqs={FAQS}
  />
);

it('draws no related content on a page that suggests none, loading or loaded', () => {
  const { rerender } = render(<LoadingScope>{page([])}</LoadingScope>);
  expect(sections()).toEqual(['Frequently asked questions.']);
  rerender(page([]));
  expect(sections()).toEqual(['Frequently asked questions.']);
});

it('draws both while the page loads, and asks for nothing yet', () => {
  render(<LoadingScope>{page(['blog_post_existing'])}</LoadingScope>);
  expect(sections()).toEqual(['Related Content', 'Frequently asked questions.']);
  expect(fetchMock).not.toHaveBeenCalled();
});
