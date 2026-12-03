import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { DataTable } from '../components/ui/data-table';
import { Tag } from '../components/ui/tag';

/**
 * The classes of one part of the cell (`data-part`), read off the markup: the part's shrink rule is exactly what ships
 * in its class attribute.
 */
function partClasses(container: HTMLElement, part: string): string {
  const tag = new RegExp(`<[a-z]+[^>]*\\bdata-part="${part}"[^>]*>`).exec(container.innerHTML)?.[0] ?? '';
  return /\bclass="([^"]*)"/.exec(tag)?.[1] ?? '';
}

/**
 * A grid-table cell is a first line and, with `secondary`, a second line under it. jsdom has no layout, so these lock
 * the structure and which part may shrink (cut with an ellipsis) and which never does.
 */
describe('DataTable.Cell', () => {
  it('puts the secondary text on a second line under the main text, each cut with an ellipsis', () => {
    const { container } = render(
      <DataTable.Cell text="Roman Khutornoy" secondary="roman.khutornoy@greenvalleymanufacturing.com" />,
    );

    const main = screen.getByText('Roman Khutornoy');
    expect(main.className).toContain('truncate');
    expect(main.parentElement?.className ?? '').toContain('flex-1');
    // The main text is on the first line, the secondary text is the line after it, not beside it.
    expect(container.innerHTML).toMatch(
      /data-part="line"[\s\S]*Roman Khutornoy[\s\S]*<\/div><span data-part="secondary"/,
    );

    const secondary = screen.getByText('roman.khutornoy@greenvalleymanufacturing.com');
    expect(secondary.className).toContain('truncate');
    expect(secondary.className).toContain('text-ods-text-secondary');
    expect(partClasses(container, 'secondary')).toContain('min-w-0');
  });

  it('draws no second line without a secondary text', () => {
    const { container } = render(<DataTable.Cell text="Dell OptiPlex 7090" />);
    expect(container.innerHTML).not.toContain('data-part="secondary"');
  });

  it('marks a secondary text worth a look in the warning tone', () => {
    render(<DataTable.Cell text="Acme" secondary="3 seats unused" secondaryTone="warning" />);
    expect(screen.getByText('3 seats unused').className).toContain('text-ods-warning');
  });

  it('never stacks under a tag: with no main text the secondary text is a value beside the tag', () => {
    const { container } = render(
      <DataTable.Cell tag={<Tag label="Offline" variant="error" />} secondary="1 hour ago" />,
    );

    expect(screen.getByText('Offline')).toBeTruthy();
    expect(partClasses(container, 'tag')).toContain('shrink-0');
    // Inside the first line, after the tag: not a second line.
    expect(container.innerHTML).toMatch(
      /data-part="line"[\s\S]*data-part="tag"[\s\S]*data-part="secondary"[^>]*>1 hour ago<\/span><\/div>/,
    );
    expect(partClasses(container, 'secondary')).toContain('truncate');
  });

  it('lets the main text take the line', () => {
    render(<DataTable.Cell text="Dell OptiPlex 7090 Small Form Factor" />);
    const mainBox = screen.getByText('Dell OptiPlex 7090 Small Form Factor').parentElement?.className ?? '';
    expect(mainBox).toContain('flex-1');
    expect(mainBox).not.toContain('flex-[1_9999_auto]');
  });

  it('mutes the main text on request and leaves it primary otherwise', () => {
    const { rerender } = render(<DataTable.Cell text="12 Nov 2026" tone="secondary" />);
    expect(screen.getByText('12 Nov 2026').className).toContain('text-ods-text-secondary');

    rerender(<DataTable.Cell text="12 Nov 2026" />);
    expect(screen.getByText('12 Nov 2026').className).toContain('text-ods-text-primary');
    expect(screen.getByText('12 Nov 2026').className).not.toContain('text-ods-text-secondary');
  });

  it('draws the tags that do not fit as one +N tag', () => {
    render(<DataTable.Cell tag={<Tag label="prod" />} moreTags={['edge', 'gpu', 'pci']} />);

    expect(screen.getByText('+3')).toBeTruthy();
    // The hidden labels live in the tooltip, not in the line.
    expect(screen.queryByText('edge')).toBeNull();
  });

  it('draws no +N tag for an empty list', () => {
    render(<DataTable.Cell text="srv-db-prod-02" moreTags={[]} />);
    expect(screen.queryByText('+0')).toBeNull();
  });

  it('draws each leading mark at its own size, never shrinking', () => {
    const { container, rerender } = render(
      <DataTable.Cell leading={{ type: 'icon', icon: <svg data-testid="icon" /> }} text="Device" />,
    );
    expect(screen.getByTestId('icon')).toBeTruthy();
    expect(partClasses(container, 'leading')).toContain('size-5');
    expect(partClasses(container, 'leading')).toContain('shrink-0');

    rerender(<DataTable.Cell leading={{ type: 'image', alt: 'TechFlow Solutions' }} text="TechFlow Solutions" />);
    expect(partClasses(container, 'leading')).toContain('h-8 w-8');
    expect(partClasses(container, 'leading')).toContain('rounded-sm');
    expect(partClasses(container, 'leading')).toContain('shrink-0');

    rerender(<DataTable.Cell leading={{ type: 'avatar', name: 'Jerome Park' }} text="Jerome Park" />);
    expect(partClasses(container, 'leading')).toContain('h-8 w-8');
    expect(partClasses(container, 'leading')).toContain('rounded-full');
    // No picture: the avatar falls back to the person's initials.
    expect(screen.getByText('JP')).toBeTruthy();
  });

  it('keeps a trailing mark at the end of the line, never shrinking', () => {
    const { container } = render(<DataTable.Cell text="Device" trailing={<i data-testid="dot" />} />);
    expect(screen.getByTestId('dot')).toBeTruthy();
    expect(partClasses(container, 'trailing')).toContain('shrink-0');
    // The trailing part is the last thing in the cell's markup.
    expect(container.innerHTML).toMatch(/data-part="trailing"[^>]*><i data-testid="dot"><\/i><\/span><\/div>$/);
  });

  it('draws the secondary text in the warning colour on request, short or long, and in the secondary one otherwise', () => {
    render(
      <>
        <DataTable.Cell text="118 of 120" secondary="2 unused" />
        <DataTable.Cell text="100 of 120" secondary="20 left" secondaryTone="warning" />
        <DataTable.Cell text="Acme" secondary="30 of 412 unattributed" secondaryTone="warning" />
      </>,
    );

    expect(screen.getByText('2 unused').className).toContain('text-ods-text-secondary');
    expect(screen.getByText('2 unused').className).not.toContain('text-ods-warning');
    // Short: the part itself carries the colour.
    expect(screen.getByText('20 left').className).toContain('text-ods-warning');
    expect(screen.getByText('20 left').className).not.toContain('text-ods-text-secondary');
    // Long: the cut text carries it.
    expect(screen.getByText('30 of 412 unattributed').className).toContain('text-ods-warning');
  });
});
