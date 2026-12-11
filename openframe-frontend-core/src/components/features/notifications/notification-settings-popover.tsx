'use client';

import type { ReactNode } from 'react';
import { Settings01Icon } from '../../icons-v2-generated';
import { Popover, PopoverContent, PopoverTrigger } from '../../popover';
import { Button } from '../../ui/button';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '../../ui/tooltip';

/**
 * The pop-up settings, behind the header's settings button. They are set once and rarely touched again, so they do
 * not take the list's height on every open; a popover over the drawer, not a block in its flow, so opening them moves
 * nothing. Closed on every open of the drawer: its content unmounts on close.
 */
export function NotificationSettingsPopover({ children }: { children: ReactNode }) {
  return (
    <TooltipProvider delayDuration={300}>
      <Tooltip>
        <Popover>
          <PopoverTrigger asChild>
            <TooltipTrigger asChild>
              <Button variant="bare" size="icon-sm" type="button" aria-label="Notification settings">
                <Settings01Icon />
              </Button>
            </TooltipTrigger>
          </PopoverTrigger>
          <PopoverContent
            aria-label="Notification settings"
            align="end"
            className="w-80 max-w-[var(--radix-popover-content-available-width)] overflow-hidden rounded-md border-ods-border bg-ods-card p-0 text-ods-text-primary"
          >
            {children}
          </PopoverContent>
        </Popover>
        <TooltipContent side="bottom">Notification settings</TooltipContent>
      </Tooltip>
    </TooltipProvider>
  );
}
