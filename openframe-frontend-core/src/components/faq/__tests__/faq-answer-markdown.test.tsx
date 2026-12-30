/**
 * An FAQ answer is markdown wherever it is read: drawn as formatted text in the
 * accordion, stated as clean text in the FAQPage schema.
 */

import { fireEvent, render, screen } from '@testing-library/react';
import { renderToReadableStream } from 'react-dom/server.browser';
import { beforeAll, describe, expect, it, vi } from 'vitest';

import type { Faq } from '../../../types/faq';
import { FaqAnswer } from '../faq-answer';
import { FaqSection } from '../faq-section';
import { buildFaqJsonLdFromFaqs } from '../json-ld';

const faq = (id: number, answer: string) =>
  ({ id, question: `Question ${id}?`, answer, section: null }) as unknown as Faq;

const LINKED =
  'Our guide to [Windows Autopilot](https://www.flamingo.run/blog/windows-autopilot) covers **the setup**. Run `Get-Tpm`.';

/** The rendered document as markup: where `inert` is read without reaching into nodes. */
const markup = () => document.body.innerHTML;

// Fetched on demand, and compiled by the test runner the first time: slower than a query waits.
beforeAll(() => import('../../body-markdown'), 30_000);

describe('an FAQ answer', () => {
  it('is drawn as markdown: links, bold and code', async () => {
    render(<FaqSection initialFaqs={[faq(1, LINKED)]} />);
    fireEvent.click(screen.getByRole('button', { name: 'Question 1?' }));
    expect(await screen.findByRole('link', { name: 'Windows Autopilot' })).toHaveAttribute(
      'href',
      'https://www.flamingo.run/blog/windows-autopilot',
    );
    expect(screen.getByText('the setup').tagName).toBe('STRONG');
    expect(screen.getByText('Get-Tpm').tagName).toBe('CODE');
  });

  it('draws a list as a list', async () => {
    render(<FaqSection initialFaqs={[faq(1, 'You need:\n\n- a license\n- a network')]} />);
    fireEvent.click(screen.getByRole('button', { name: 'Question 1?' }));
    await screen.findAllByRole('listitem');
    expect(screen.getAllByRole('listitem').map(item => item.textContent)).toEqual(['a license', 'a network']);
  });

  it('draws an HTML link too, and keeps its nofollow', async () => {
    render(
      <FaqSection
        initialFaqs={[faq(1, 'CISA has <a href="https://www.cisa.gov/irp" rel="nofollow">the basics</a>.')]}
      />,
    );
    fireEvent.click(screen.getByRole('button', { name: 'Question 1?' }));
    const link = await screen.findByRole('link', { name: 'the basics' });
    expect(link).toHaveAttribute('href', 'https://www.cisa.gov/irp');
    expect(link.getAttribute('rel')).toContain('nofollow');
  });

  it('takes no keyboard focus while it is closed', async () => {
    render(<FaqSection initialFaqs={[faq(1, LINKED)]} />);
    expect(await screen.findByText('Windows Autopilot')).toBeInTheDocument();
    expect(markup()).toContain('inert=""');
    fireEvent.click(screen.getByRole('button', { name: 'Question 1?' }));
    expect(markup()).not.toContain('inert=""');
  });

  it('is plain text, drawn at once, when it has no formatting', () => {
    render(<FaqSection initialFaqs={[faq(1, "No. It's 24/7, for $5 (or less): yes!")]} />);
    expect(screen.getByText("No. It's 24/7, for $5 (or less): yes!")).toBeInTheDocument();
  });

  it("is in the server's HTML in full, and the browser keeps that markup", async () => {
    const page = <FaqAnswer answer={LINKED} />;
    vi.stubGlobal('window', undefined);
    const stream = await renderToReadableStream(page);
    await stream.allReady;
    const html = await new Response(stream).text();
    vi.unstubAllGlobals();
    expect(html).toContain('href="https://www.flamingo.run/blog/windows-autopilot"');
    expect(html).not.toContain('[Windows Autopilot]');

    const host = document.createElement('div');
    host.innerHTML = html;
    document.body.append(host);
    const drawn = host.innerHTML;
    const errors: unknown[] = [];
    const { unmount } = render(page, {
      container: host,
      hydrate: true,
      onRecoverableError: error => errors.push(error),
    });
    expect(errors).toEqual([]);
    expect(host.innerHTML).toBe(drawn);
    unmount();
    host.remove();
  });

  it('is clean text in the FAQPage schema', () => {
    const schema = buildFaqJsonLdFromFaqs([faq(1, LINKED), faq(2, 'No.')]);
    expect(schema.mainEntity.map(entry => entry.acceptedAnswer.text)).toEqual([
      'Our guide to Windows Autopilot covers the setup. Run Get-Tpm.',
      'No.',
    ]);
  });
});
