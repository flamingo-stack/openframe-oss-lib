'use client';

import { type ReactNode, useId } from 'react';
import { cn } from '../../utils/cn';
import { Switch } from './switch';

export interface SwitchBlockProps {
  /** What the switch turns on. */
  label: ReactNode;
  /** One line on what that means, under the label. */
  description?: ReactNode;
  /** The mark of what the switch is about (a product's logo), between the switch and the words. */
  icon?: ReactNode;
  checked: boolean;
  onCheckedChange: (checked: boolean) => void;
  disabled?: boolean;
  /** Whether it is on is still being read: the switch is its skeleton and the words are real. A loading scope does the same. */
  loading?: boolean;
  id?: string;
  className?: string;
}

/** A setting that is on or off: the switch, its label and one line under it, in one bordered row. */
export function SwitchBlock({
  label,
  description,
  icon,
  checked,
  onCheckedChange,
  disabled = false,
  loading = false,
  id,
  className,
}: SwitchBlockProps) {
  const generatedId = useId();
  const switchId = id ?? generatedId;
  const descriptionId = `${switchId}-description`;
  return (
    <div
      className={cn(
        'flex w-full items-center gap-[var(--spacing-system-sf)] rounded-md border border-ods-border bg-ods-panel px-[var(--spacing-system-sf)] py-[var(--spacing-system-xsf)]',
        className,
      )}
    >
      <Switch
        id={switchId}
        checked={checked}
        onCheckedChange={onCheckedChange}
        disabled={disabled}
        loading={loading}
        aria-describedby={description ? descriptionId : undefined}
      />
      {icon && <span className="flex shrink-0">{icon}</span>}
      <div className="flex min-w-0 flex-1 flex-col">
        <label
          htmlFor={switchId}
          className={cn('text-ods-text-primary text-h4', disabled ? 'cursor-not-allowed' : 'cursor-pointer')}
        >
          {label}
        </label>
        {description && (
          <span id={descriptionId} className="text-ods-text-secondary text-h6">
            {description}
          </span>
        )}
      </div>
    </div>
  );
}
