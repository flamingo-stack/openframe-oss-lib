'use client';

import { useMemo } from 'react';
import { Board } from '../../features/board';
import { useProductDemoCast } from '../cast';
import { buildTicketsBoardFixture } from '../fixtures/tickets-board';
import type { ProductScreenViewProps } from '../types';

const noop = () => {};

/**
 * The lanes folded in the wide picture: the two that carry the story (what the
 * agents are on, what waits for a technician) stay open at full width, so no
 * lane is cut by the frame.
 */
const FOLDED = { ON_HOLD: true, RESOLVED: true };

/**
 * The lane a carousel card (compact) shows: the card is as narrow as a phone, where a second lane would be cut by its
 * edge, so it keeps the one that carries the story, what the agents are on, at the card's width.
 */
const COMPACT_LANE = 'ACTIVE';

/** The product's ticket board; the narrow rendering shows the lane that carries the story. */
export default function TicketsBoardScreen({ compact = false }: ProductScreenViewProps) {
  const cast = useProductDemoCast('tickets-board');
  const board = useMemo(() => buildTicketsBoardFixture(cast), [cast]);
  const columns = compact ? board.filter(column => column.id === COMPACT_LANE) : board;
  return (
    <div className="h-full bg-ods-bg p-[var(--spacing-system-m)]">
      <Board columns={columns} onChange={noop} initialCollapsed={compact ? undefined : FOLDED} />
    </div>
  );
}
