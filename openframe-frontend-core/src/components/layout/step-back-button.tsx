'use client';

import type React from 'react';
import { cn } from '../../utils/cn';
import { Chevron02LeftIcon } from '../icons-v2-generated/arrows/chevron-02-left-icon';
import { Button } from '../ui/button';

export interface StepBackButtonProps extends Omit<React.ButtonHTMLAttributes<HTMLButtonElement>, 'children'> {
  label?: string;
  onClick: React.MouseEventHandler<HTMLButtonElement>;
}

/**
 * One step back INSIDE a window (a booking's form to its calendar, a record in a drawer to its list): a step has no
 * address, so this takes a click and never a link. A page says where it sits with its breadcrumbs (`PageTrail`,
 * `PageLayout`'s `breadcrumbs`) and never draws this.
 */
export function StepBackButton({ label = 'Back', className, type = 'button', ...props }: StepBackButtonProps) {
  return (
    <Button variant="link" noPaddingX type={type} className={cn('self-start', className)} {...props}>
      <Chevron02LeftIcon className="size-6 shrink-0" />
      <span className="text-h4">{label}</span>
    </Button>
  );
}
