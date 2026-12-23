import { act, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { useIsTruncated } from '../ui/use-is-truncated';

/**
 * A table draws one of these per text cell. Reading a width in the mount effect forces a layout for each of them, rows
 * the browser had skipped off screen included: the observer's own first report, after layout, is the only read.
 */

function Probe({ value }: { value: string }) {
  const { ref, isTruncated } = useIsTruncated<HTMLSpanElement>(value);
  return (
    <span ref={ref} data-testid="text" data-truncated={isTruncated}>
      {value}
    </span>
  );
}

describe('useIsTruncated', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it('reads the width when the observer reports, not in the mount effect, and again for a new text', () => {
    const reports: (() => void)[] = [];
    vi.stubGlobal(
      'ResizeObserver',
      class {
        constructor(private readonly report: () => void) {}
        observe() {
          reports.push(this.report);
        }
        disconnect() {}
      },
    );
    const width = vi.spyOn(HTMLElement.prototype, 'scrollWidth', 'get').mockReturnValue(200);
    vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(100);

    const { rerender } = render(<Probe value="a long text" />);
    expect(width).not.toHaveBeenCalled();
    act(() => reports[reports.length - 1]());
    expect(screen.getByTestId('text')).toHaveAttribute('data-truncated', 'true');

    width.mockReturnValue(50);
    rerender(<Probe value="short" />);
    expect(reports).toHaveLength(2);
    act(() => reports[reports.length - 1]());
    expect(screen.getByTestId('text')).toHaveAttribute('data-truncated', 'false');
  });

  it('measures once where there is no ResizeObserver', () => {
    vi.stubGlobal('ResizeObserver', undefined);
    vi.spyOn(HTMLElement.prototype, 'scrollWidth', 'get').mockReturnValue(200);
    vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(100);
    render(<Probe value="a long text" />);
    expect(screen.getByTestId('text')).toHaveAttribute('data-truncated', 'true');
  });
});
