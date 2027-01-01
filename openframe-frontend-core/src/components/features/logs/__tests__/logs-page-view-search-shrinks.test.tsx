/* oxlint-disable testing-library/no-node-access -- The Logs toolbar's search field shrinks beside the filter button
 * in a narrow frame: the contract is `min-w-0` on the field's role-less box (the `<label>` the Input's className
 * lands on; the inner input has its own), which jsdom does not lay out and no `screen` query reaches, so the test
 * walks up from the input. */
/**
 * The search field shrinks to leave the toolbar's filter button whole in a narrow
 * frame (the OpenFrame page's Logs card at phone width), as the Devices toolbar's
 * search does. The field's box is its `<label>` (the `Input`'s className lands
 * there): as a flex item it would otherwise keep its content's width and push the
 * button past the frame's edge. The inner `<input>` has `min-w-0` of its own,
 * which is why the assertion reads the box.
 */

import { render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { LogsPageView } from '../logs-page-view';

describe('LogsPageView search toolbar', () => {
  it('lets the search field shrink beside the filter button', () => {
    render(
      <LogsPageView search="" onSearchChange={vi.fn()} onOpenFilters={vi.fn()}>
        <p>table</p>
      </LogsPageView>,
    );
    const field = screen.getByPlaceholderText('Search for Logs').closest('label');
    expect(field).toHaveClass('min-w-0', 'flex-1');
    expect(screen.getByRole('button', { name: 'Open filters' })).toBeInTheDocument();
  });
});
