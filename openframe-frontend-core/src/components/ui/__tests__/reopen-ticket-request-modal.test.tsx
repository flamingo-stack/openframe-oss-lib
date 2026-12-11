/**
 * The reopen dialog says who takes the ticket next, by the rule the server routes a reopen with: the AI assistant only
 * when it closed the ticket and the person did not ask for a technician, a technician in every other case.
 */
import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { ReopenTicketRequestModal, type ReopenTicketRequestModalProps } from '../reopen-ticket-request-modal';

const TO_ASSISTANT = 'This ticket will be reopened and the AI assistant will continue helping you.';
const TO_TECHNICIAN = 'This ticket will be reopened. A technician will reply when available.';

function renderModal(props: Partial<ReopenTicketRequestModalProps> = {}) {
  render(<ReopenTicketRequestModal isOpen onClose={vi.fn()} onConfirm={vi.fn()} {...props} />);
}

describe('ReopenTicketRequestModal', () => {
  it('promises a technician, not the assistant, when there is no handoff to choose', () => {
    renderModal();
    expect(screen.getByText(TO_TECHNICIAN)).toBeInTheDocument();
    expect(screen.queryByText(TO_ASSISTANT)).toBeNull();
  });

  it('promises the assistant until the handoff is ticked, and again once it is unticked', () => {
    renderModal({ showHandoffOption: true });
    expect(screen.getByText(TO_ASSISTANT)).toBeInTheDocument();

    fireEvent.click(screen.getByRole('checkbox'));
    expect(screen.getByText(TO_TECHNICIAN)).toBeInTheDocument();
    expect(screen.queryByText(TO_ASSISTANT)).toBeNull();

    fireEvent.click(screen.getByRole('checkbox'));
    expect(screen.getByText(TO_ASSISTANT)).toBeInTheDocument();
  });

  it('opens on the technician when the handoff is already ticked', () => {
    renderModal({ showHandoffOption: true, defaultHandoff: true });
    expect(screen.getByText(TO_TECHNICIAN)).toBeInTheDocument();
    expect(screen.queryByText(TO_ASSISTANT)).toBeNull();
  });
});
