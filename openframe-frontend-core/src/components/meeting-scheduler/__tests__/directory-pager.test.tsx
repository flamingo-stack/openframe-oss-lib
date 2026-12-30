import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { SchedulingLinksPayload } from '../../../schemas/meeting-booking-schema';
import { LoadingScope } from '../../ui/loading-scope';
import { MeetingSchedulerDirectory } from '../directory';

const directory = (links: number): SchedulingLinksPayload => ({
  fetchedAt: '2026-12-01T00:00:00Z',
  purposes: [
    {
      purpose: 'sales',
      label: 'Sales',
      links: Array.from({ length: links }, (_, i) => ({
        id: `link-${i}`,
        link: `https://example.com/${i}`,
        slug: `call-${i}`,
        purpose: 'sales',
        title: `Call ${i + 1}`,
        description: null,
        kind: 'personal' as const,
        durationsMinutes: [30],
        hosts: [],
        nextAvailableMs: null,
      })),
    },
  ],
});
/** The classes of the pager's own box, which holds its place in the list. */
const pagerBox = (html: string) => /h-\[4\.5rem\][^>]*><div class="([^"]*)"/.exec(html)?.[1];

describe('the meeting list pager', () => {
  it('is the shared pager, and shows the page it is asked for', () => {
    render(<MeetingSchedulerDirectory initialData={directory(8)} />);
    expect(screen.queryByText('Call 7')).toBeNull();
    fireEvent.click(screen.getByLabelText('Page 2'));
    expect(screen.getByText('Call 7')).toBeTruthy();
    expect(screen.queryByText('Call 1')).toBeNull();
  });

  it('keeps one box: loaded, being read and on a single page', () => {
    const loaded = render(<MeetingSchedulerDirectory initialData={directory(8)} />).container.innerHTML;
    const single = render(<MeetingSchedulerDirectory initialData={directory(2)} />).container.innerHTML;
    const reading = render(
      <LoadingScope>
        <MeetingSchedulerDirectory />
      </LoadingScope>,
    ).container.innerHTML;
    expect(pagerBox(loaded)).toContain('mt-8');
    expect(pagerBox(single)).toBe(pagerBox(loaded));
    expect(pagerBox(reading)).toBe(pagerBox(loaded));
    expect(single).toContain('invisible');
    expect(loaded).toContain('aria-label="pagination"');
    expect(reading).not.toContain('aria-label="pagination"');
  });
});
