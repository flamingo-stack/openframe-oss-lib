'use client';

import type { KeyboardEvent, ReactNode } from 'react';
import { cn } from '../../utils/cn';
import { BUTTON_KIND_CLASS } from '../ui/button';
import { ContextRowContent } from './context-row-content';

/** The rows a field owns while the focus stays in it (a combobox): where it moves (`active`) and what each row does. */
export interface ContextMenuActiveRowProps {
  /** The row's id: the field points `aria-activedescendant` at the active one. */
  id: string;
  /** The row the keyboard is on: drawn as a hovered row, and named by `aria-current`. */
  active: boolean;
  /** What names the row's group (its section heading's id). */
  groupId?: string;
  icon?: ReactNode;
  label: ReactNode;
  description?: ReactNode;
  trailing?: ReactNode;
  /** Buttons of the row's own, drawn at its trailing edge in place of `trailing`. */
  actions?: ReactNode;
  onClick: () => void;
  onPointerMove?: () => void;
}

/**
 * One row of a list a field moves through. A `div`, never a tab stop: the field keeps the focus and Enter takes the
 * active row, and a row may hold buttons of its own, which a button cannot. `ContextMenuRow` is the row the focus lands on.
 */
export function ContextMenuActiveRow({
  id,
  active,
  groupId,
  icon,
  label,
  description,
  trailing,
  actions,
  onClick,
  onPointerMove,
}: ContextMenuActiveRowProps) {
  return (
    <div
      id={id}
      role="menuitem"
      tabIndex={-1}
      aria-current={active ? 'true' : undefined}
      aria-describedby={groupId}
      data-state={active ? 'active' : undefined}
      onClick={onClick}
      onPointerMove={onPointerMove}
      onKeyDown={(event: KeyboardEvent<HTMLDivElement>) => {
        if (event.target !== event.currentTarget || (event.key !== 'Enter' && event.key !== ' ')) return;
        event.preventDefault();
        onClick();
      }}
      className={cn(BUTTON_KIND_CLASS.row, 'cursor-pointer')}
    >
      <ContextRowContent
        icon={icon}
        label={label}
        description={description}
        trailing={actions ?? trailing}
        loading={false}
      />
    </div>
  );
}
