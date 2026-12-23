import type React from 'react';
import { cn } from '../../utils/cn';
import { type ActionRequirement, unmetRequirement } from './action-requirement';

/** The parts of a page action its requirement reads and changes (`PageActionButton`). */
interface RequirableAction {
  label?: string;
  ariaLabel?: string;
  disabled?: boolean;
  tooltip?: React.ReactNode;
  requires?: ActionRequirement;
}

/** The action with its requirement applied: unmet, disabled, the reason its tooltip. Met or none: the action itself. */
export function applyActionRequirement<T extends RequirableAction>(action: T): T {
  const unmet = unmetRequirement(action.requires);
  return unmet ? { ...action, disabled: true, tooltip: unmet.reason } : action;
}

/**
 * What the action's tooltip opens from: the button, or, with the requirement unmet, a box around it. A disabled button
 * takes no pointer and no focus, so a tooltip on it would never open. The box is a tab stop, so it is a group with the
 * action's name: a screen reader says which action the reason is about.
 */
export function pageActionTooltipTrigger(
  action: RequirableAction,
  button: React.ReactNode,
  fullWidth?: boolean,
): React.ReactNode {
  if (!unmetRequirement(action.requires)) return button;
  return (
    <span
      role="group"
      aria-label={action.ariaLabel ?? action.label}
      tabIndex={0}
      className={cn('inline-flex', fullWidth && 'flex-1')}
    >
      {button}
    </span>
  );
}
