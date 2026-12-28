import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { WithDemoCast } from '../components/product-demo/__fixtures__/demo-cast';
import TicketsBoardScreen from '../components/product-demo/screens/tickets-board';

/**
 * The ticket board a marketing page shows. A carousel card (compact) is as narrow as a phone, where a lane would be cut
 * by the card's edge: it shows the one lane that tells the story, Active, which the board draws at the card's width
 * (CU-17tkuw6dd03). The wide picture keeps every lane.
 */

// jsdom has no ResizeObserver; the drag board's custom scrollbar measures with one.
class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}
window.ResizeObserver = window.ResizeObserver ?? ResizeObserverStub;

/** A ticket of each lane, by its title in the fixture. */
const ACTIVE_TICKET = 'Printer offline at the front desk';
const TECH_REQUIRED_TICKET = /^Acrobat Pro for /;
const RESOLVED_TICKET = 'Slow laptop';

describe('the Help desk product screen', () => {
  it('shows only the Active lane in a carousel card', () => {
    render(<TicketsBoardScreen compact />, { wrapper: WithDemoCast });

    expect(screen.getAllByText(ACTIVE_TICKET).length).toBeGreaterThan(0);
    expect(screen.queryByText(TECH_REQUIRED_TICKET)).toBeNull();
    expect(screen.queryByText(RESOLVED_TICKET)).toBeNull();
  });

  it('keeps every lane in the wide picture', () => {
    render(<TicketsBoardScreen />, { wrapper: WithDemoCast });

    expect(screen.getAllByText(ACTIVE_TICKET).length).toBeGreaterThan(0);
    expect(screen.getAllByText(TECH_REQUIRED_TICKET).length).toBeGreaterThan(0);
  });
});
