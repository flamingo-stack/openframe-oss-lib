'use client';

import { useMemo } from 'react';
import { useMenuTriggerTooltip } from '../../hooks/ui/use-menu-trigger-tooltip';
import { cn } from '../../utils/cn';
import { Chevron02DownIcon } from '../icons-v2-generated/arrows/chevron-02-down-icon';
import { Refresh02VrIcon } from '../icons-v2-generated/media-playback/refresh-02-vr-icon';
import { ActionsMenuDropdown } from './actions-menu';
import { Button } from './button';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from './tooltip';

/** One choice of the auto-refresh control: its URL value (`30s`) and what the menu says. */
export interface AutoRefreshOption {
  value: string;
  label: string;
}

/** The value meaning "no auto-refresh". */
export const AUTO_REFRESH_OFF = 'off';

/**
 * The table default: off, 10 s, 30 s, 1 min, 5 min. Nothing under 10 s, which only adds load; 5 min for a screen left
 * open.
 */
export const DEFAULT_AUTO_REFRESH_OPTIONS: readonly AutoRefreshOption[] = [
  { value: AUTO_REFRESH_OFF, label: 'Off' },
  { value: '10s', label: '10s' },
  { value: '30s', label: '30s' },
  { value: '1m', label: '1m' },
  { value: '5m', label: '5m' },
];

/**
 * The interval a refresh value names, in ms: `10s` → 10000, `1m` → 60000. `null` for off, an empty value, or anything
 * it cannot read (a hand-edited URL), so a bad value never starts a timer.
 */
export function autoRefreshIntervalMs(value: string | null | undefined): number | null {
  const match = /^(\d+)(s|m)$/.exec(value ?? '');
  if (!match) return null;
  const amount = Number(match[1]);
  if (!Number.isFinite(amount) || amount <= 0) return null;
  return amount * (match[2] === 'm' ? 60_000 : 1_000);
}

export interface AutoRefreshControlProps {
  /** The current value (`off`, `30s`, …). A value not in `options` reads as off. */
  value: string;
  onChange: (value: string) => void;
  options?: readonly AutoRefreshOption[];
  disabled?: boolean;
  /** The control's name, read before its value ("Auto-refresh: 30s"). */
  label?: string;
  className?: string;
}

/**
 * The auto-refresh picker of a table (the design's `auto-refresh`): a 32px outline button with the refresh glyph, the
 * current interval in the caption ("OFF", "30s") and a chevron, opening the choices. The glyph takes the accent
 * while a refresh runs. On hover and keyboard focus a tooltip above it, right edges aligned, says what it does
 * ("Auto-refresh every 30s", "Auto-refresh is off"). It sits at the right end of the row above the table
 * (`DataTable.Meta`'s `actions`). Presentational: the timer, its gates and the URL key belong to the caller.
 */
export function AutoRefreshControl({
  value,
  onChange,
  options = DEFAULT_AUTO_REFRESH_OPTIONS,
  disabled,
  label = 'Auto-refresh',
  className,
}: AutoRefreshControlProps) {
  const current = options.find(option => option.value === value) ?? options[0];
  const on = !!current && current.value !== AUTO_REFRESH_OFF;
  const ariaLabel = `${label}: ${current?.label ?? ''}`;
  const { menuOpen, onMenuOpenChange, tooltipOpen, onTooltipOpenChange, triggerProps } =
    useMenuTriggerTooltip(disabled);

  // The design's "h6 - title captions (original case)": the small button's `text-h5` (the heading family) without its
  // uppercase, so an interval keeps its lowercase unit ("30s", not "30S", where the unit merges with the number). Off
  // keeps the caps ("OFF"). Not `text-h6`: in the lib that is the body family.
  const caption = current && <span className={on ? 'normal-case' : undefined}>{current.label}</span>;
  const tooltip = on ? `${label} every ${current.label}` : `${label} is off`;

  const items = useMemo(
    () =>
      options.map(option => ({
        id: option.value,
        label: option.label,
        type: 'radio' as const,
        checked: option.value === current?.value,
        onClick: () => onChange(option.value),
      })),
    [options, current?.value, onChange],
  );

  // The tooltip's trigger is the menu's trigger itself (not a wrapper), so the menu's rows, a sibling in the React
  // tree, never reach it: focus moving through them and the pointer crossing to them do not open the tooltip.
  return (
    <TooltipProvider delayDuration={300}>
      <Tooltip open={tooltipOpen} onOpenChange={onTooltipOpenChange}>
        <ActionsMenuDropdown
          groups={[{ items }]}
          open={menuOpen}
          onOpenChange={onMenuOpenChange}
          align="end"
          triggerAriaLabel={ariaLabel}
          customTrigger={
            <TooltipTrigger asChild {...triggerProps}>
              <Button
                variant="outline"
                size="small"
                disabled={disabled}
                aria-label={ariaLabel}
                leftIcon={
                  <Refresh02VrIcon size={16} className={cn(on ? 'text-ods-accent' : 'text-ods-text-secondary')} />
                }
                rightIcon={
                  <Chevron02DownIcon
                    className={cn('h-4 w-4 transition-transform duration-fast', menuOpen && 'rotate-180')}
                  />
                }
                // The small button's caption, 32px at every width (the design's control height beside the pager's
                // arrows).
                className={cn('h-8', className)}
              >
                {caption}
              </Button>
            </TooltipTrigger>
          }
        />
        {/* The design's tooltip component: backgrounds/overlay (`bg-ods-menu`), 8px above, right edges aligned. */}
        <TooltipContent side="top" align="end" sideOffset={8} className="bg-ods-menu">
          {tooltip}
        </TooltipContent>
      </Tooltip>
    </TooltipProvider>
  );
}
