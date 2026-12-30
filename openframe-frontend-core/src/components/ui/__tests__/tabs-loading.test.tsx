import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { LoadingScope } from '../loading-scope';
import { Tabs, TabsList, TabsTrigger } from '../tabs';

const onValueChange = vi.fn();

function Rail({ count }: { count?: number }) {
  return (
    <Tabs value="affected" onValueChange={onValueChange}>
      <TabsList variant="admin-rail">
        <TabsTrigger value="affected" variant="admin-rail" loadingLabel={<>Affected · bar</>}>
          {`Affected · ${count} devices`}
        </TabsTrigger>
        <TabsTrigger value="timeline" variant="admin-rail" disabled>
          Timeline
        </TabsTrigger>
      </TabsList>
    </Tabs>
  );
}

/** Every tab, the loading ones too: those are hidden from assistive technology. */
const tabs = () => screen.getAllByRole('tab', { hidden: true });

describe('TabsTrigger in a loading scope', () => {
  it('keeps the look of the active tab, and fades none', () => {
    render(
      <LoadingScope>
        <Rail />
      </LoadingScope>,
    );
    expect(tabs().map(tab => tab.dataset.state)).toEqual(['active', 'inactive']);
    expect(tabs().map(tab => tab.hasAttribute('disabled'))).toEqual([false, false]);
  });

  it('is inert and hidden from assistive technology', () => {
    render(
      <LoadingScope>
        <Rail />
      </LoadingScope>,
    );
    for (const tab of tabs()) {
      expect(tab.hasAttribute('inert')).toBe(true);
      expect(tab.getAttribute('aria-hidden')).toBe('true');
    }
  });

  it('says `loadingLabel` while it is read, and its own label after', () => {
    const { rerender } = render(
      <LoadingScope>
        <Rail />
      </LoadingScope>,
    );
    expect(tabs().map(tab => tab.textContent)).toEqual(['Affected · bar', 'Timeline']);
    rerender(<Rail count={6} />);
    expect(tabs().map(tab => tab.textContent)).toEqual(['Affected · 6 devices', 'Timeline']);
  });

  it('leaves a loaded tab as it was: reachable, and a disabled one disabled', () => {
    onValueChange.mockClear();
    render(<Rail count={1} />);
    const [affected, timeline] = tabs();
    expect(affected.hasAttribute('inert')).toBe(false);
    expect(timeline.hasAttribute('disabled')).toBe(true);
    fireEvent.mouseDown(timeline);
    expect(onValueChange).not.toHaveBeenCalled();
  });
});
