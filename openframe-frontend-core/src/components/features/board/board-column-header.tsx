'use client';

import { Arrow02LeftIcon, Arrow02RightIcon, BoxArchiveIcon, InfoCircleIcon, PlusIcon } from '../../icons-v2-generated';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { Button } from '../../ui/button/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { TicketStatusTag, resolveTicketStatus } from '../../ui/ticket-status-tag';
import { TouchFriendlyTooltip } from '../../ui/touch-friendly-tooltip';
import type { BoardColumnDef } from './types';

export interface BoardColumnHeaderProps {
  column: BoardColumnDef;
  collapsed?: boolean;
  /** Absent = the column cannot collapse, and no collapse arrow is rendered. */
  onToggleCollapse?: () => void;
  onAddTicket?: () => void;
  onArchive?: () => void;
}

/**
 * A lane's ticket count. While the lane loads, no count and a count of 0 both mean "not read yet" (a host seeds the
 * total with 0), so the lane draws a bar of the count's size in its place, as its cards are drawn as skeletons.
 */
function ColumnCount({ column, color }: { column: BoardColumnDef; color?: string }) {
  const loading = useLoadingScope() || column.isLoading;
  if (loading && !column.total) {
    return <TextLineSkeleton as="span" type="h5" className="w-6 shrink-0" />;
  }
  return (
    <span className="text-h5" style={color ? { color } : undefined}>
      {column.total ?? column.tickets.length}
    </span>
  );
}

export function BoardColumnHeader({
  column,
  collapsed = false,
  onToggleCollapse,
  onAddTicket,
  onArchive,
}: BoardColumnHeaderProps) {
  const tagStatus = column.statusKey ?? column.id;
  // Known statuses (ACTIVE, RESOLVED, …) render with their canonical Tag
  // variant/icon; only unrecognized ids (custom-status UUIDs) fall back to `color`.
  const useStatusVariant = resolveTicketStatus(tagStatus) !== null;
  // The dense header size on every input mode — the mobile mock keeps the
  // lane's info/collapse buttons small, same as desktop.
  const actionClass = 'h-8 w-8 p-0 content-md:h-8 content-md:w-8';

  if (collapsed) {
    return (
      <div className="flex h-full flex-col items-center gap-[var(--spacing-system-xsf)]">
        {onToggleCollapse && (
          <Button
            variant="transparent"
            size="icon"
            className={actionClass}
            onClick={onToggleCollapse}
            aria-label="Expand column"
          >
            <Arrow02RightIcon className="h-6 w-6 text-ods-text-secondary" />
          </Button>
        )}
        <TicketStatusTag
          status={tagStatus}
          label={column.label}
          color={useStatusVariant ? undefined : column.color}
          className="h-auto [writing-mode:vertical-rl]"
        />
        <ColumnCount column={column} color={column.color} />
      </div>
    );
  }

  return (
    <div className="flex items-center gap-[var(--spacing-system-xsf)]">
      <div className="flex min-w-0 flex-1 items-center gap-[var(--spacing-system-xsf)]">
        <TicketStatusTag status={tagStatus} label={column.label} color={useStatusVariant ? undefined : column.color} />
        <ColumnCount column={column} color={useStatusVariant ? undefined : column.color} />
      </div>
      <div className="flex shrink-0 items-center gap-[var(--spacing-system-xxs)]">
        {column.tooltip && (
          <TouchFriendlyTooltip content={column.tooltip} side="bottom">
            <Button variant="transparent" size="icon" className={actionClass} aria-label={column.tooltip}>
              <InfoCircleIcon className="h-6 w-6 text-ods-text-secondary" />
            </Button>
          </TouchFriendlyTooltip>
        )}
        {onToggleCollapse && (
          <Button
            variant="transparent"
            size="icon"
            className={actionClass}
            onClick={onToggleCollapse}
            aria-label="Collapse column"
          >
            <Arrow02LeftIcon className="h-6 w-6 text-ods-text-secondary" />
          </Button>
        )}
        {onArchive && (
          <Button
            variant="transparent"
            size="icon"
            className={actionClass}
            onClick={onArchive}
            aria-label="Archive resolved tickets"
          >
            <BoxArchiveIcon className="h-6 w-6 text-ods-text-secondary" />
          </Button>
        )}
        {onAddTicket && (
          <Button
            variant="transparent"
            size="icon"
            className={actionClass}
            onClick={onAddTicket}
            aria-label="Add ticket"
          >
            <PlusIcon className="h-6 w-6 text-ods-text-secondary" />
          </Button>
        )}
      </div>
    </div>
  );
}
