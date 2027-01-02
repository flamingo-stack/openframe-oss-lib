import { render, screen, within } from '@testing-library/react';
import type { ReactNode } from 'react';
import { describe, expect, it } from 'vitest';
import { LoadingScope } from '../../ui/loading-scope';
import { SectionHeading } from '../page-heading';
import { PageTitleHeader } from '../page-title-header';

const parents = [
  { label: 'Home', href: '/' },
  { label: 'Authors', href: '/authors' },
];

describe('PageTitleHeader', () => {
  it('says where the page is, its one title with the accent full stop, and its line', () => {
    render(<PageTitleHeader parents={parents} current="Contact" title="Contact OpenSec" line="Questions?" />);
    expect(screen.getByRole('link', { name: 'Authors' })).toHaveAttribute('href', '/authors');
    const trail = within(screen.getByRole('navigation', { name: 'breadcrumb' }));
    expect(trail.getByRole('link', { name: 'Home' })).toHaveAttribute('href', '/');
    expect(trail.getByText('Contact')).toHaveAttribute('aria-current', 'page');
    const heading = screen.getByRole('heading', { level: 1 });
    expect(heading).toHaveTextContent('Contact OpenSec.');
    expect(within(heading).getByText('.')).toHaveClass('text-ods-accent');
    expect(screen.getByText('Questions?')).toHaveClass('text-h4', 'text-ods-text-panel-secondary');
  });

  const name = 'Ada';
  it.each<[string, ReactNode, string]>([
    ['text', 'Any questions?', 'Any questions?'],
    ['parts', <>Contact {name}.</>, 'Contact Ada.'],
    [
      'an element inside parts',
      <>
        It just got <em>cheap.</em>
      </>,
      'It just got cheap.',
    ],
    ['parts that end in none', <>Contact {name}</>, 'Contact Ada.'],
    ['a mark that is not the last', <>Contact {name}. We help</>, 'Contact Ada. We help.'],
  ])('ends a title in one mark (%s)', (_, title, expected) => {
    render(<PageTitleHeader parents={parents} current="FAQ" title={title} />);
    expect(screen.getByRole('heading', { level: 1 }).textContent).toBe(expected);
  });

  it.each([
    ['the prop', (node: ReactNode) => node, true],
    ['a loading scope', (node: ReactNode) => <LoadingScope loading>{node}</LoadingScope>, false],
  ])('draws no heading and no words of a page still being read (%s)', (_, wrap, loading) => {
    render(<>{wrap(<PageTitleHeader parents={parents} current="Ada" title="Ada" line="Bio" loading={loading} />)}</>);
    expect(screen.queryByRole('heading')).toBeNull();
    expect(screen.queryByText('Ada')).toBeNull();
    expect(screen.queryByText('Bio')).toBeNull();
  });
});

describe('SectionHeading', () => {
  it('draws a page and a section heading as before', () => {
    const { container } = render(
      <>
        <SectionHeading level="page" eyebrow="Eyebrow" title="Page" intro="Intro" />
        <SectionHeading title="Section" intro="Intro" />
      </>,
    );
    expect(container.innerHTML).toMatchInlineSnapshot(
      `"<div class="flex flex-col gap-[var(--spacing-system-lf)]"><h1 class="contents"><span class="text-h5 text-ods-accent">Eyebrow</span> <span class="block text-h1 text-ods-text-primary" data-section-heading="true">Page<span class="text-ods-accent">.</span></span></h1><div class="max-w-[600px] text-h4 text-ods-text-primary" data-section-intro="true">Intro</div></div><div class="flex max-w-[640px] flex-col gap-[var(--spacing-system-sf)]"><h2 class="text-h2 text-ods-text-primary" data-section-heading="true">Section<span class="text-ods-accent">.</span></h2><div class="text-h4 text-ods-text-secondary" data-section-intro="true">Intro</div></div>"`,
    );
  });
});
