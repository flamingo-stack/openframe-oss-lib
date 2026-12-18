'use client';

import { useId } from 'react';
import { cn } from '../../utils/cn';
import { Input } from '../ui/input';
import { Label } from '../ui/label';
import type { PendingToolCallData } from './types';
import type { ChatApprovalOptions } from './types/message.types';

/**
 * A call the technician approves only by typing a name carries the names to type in its arguments, filled by the
 * server (`confirmationNames`: a wipe's PC nickname, display name and hostname), and the name typed once approved
 * (`confirmation`). Neither is the model's: the card draws them as the name field, never as argument rows.
 */
const CONFIRMATION_NAMES_ARG = 'confirmationNames';
export const CONFIRMATION_ARG_KEYS: readonly string[] = [CONFIRMATION_NAMES_ARG, 'confirmation'];

/** The names a batch asks the technician to type before Approve turns on, the one to show first; none for most. */
export function confirmationNamesOf(toolCalls: readonly Pick<PendingToolCallData, 'toolCallArguments'>[]): string[] {
  const names = toolCalls.flatMap(call => {
    const listed = call.toolCallArguments?.[CONFIRMATION_NAMES_ARG];
    return Array.isArray(listed) ? listed.filter((name): name is string => typeof name === 'string') : [];
  });
  return [...new Set(names.map(name => name.trim()).filter(Boolean))];
}

/** Whether Approve may go: the batch asks for no name, or the typed text is one of them as the server checks it (spaces
 *  around it ignored, case kept). */
export function isNameConfirmed(typed: string, names: readonly string[]): boolean {
  if (names.length === 0) return true;
  const name = typed.trim();
  return name !== '' && names.includes(name);
}

/** What Approve adds to its options: the typed name when the batch asks for one, otherwise nothing. */
export function confirmationOption(typed: string, names: readonly string[]): Pick<ChatApprovalOptions, 'confirmation'> {
  return names.length > 0 ? { confirmation: typed.trim() } : {};
}

export interface ApprovalConfirmationFieldProps {
  /** From `confirmationNamesOf`; the first is the one the label asks for, any of them approves. */
  names: readonly string[];
  value: string;
  onChange: (value: string) => void;
  disabled?: boolean;
  className?: string;
}

/** "Type NW-LT-012 to approve", above a card's Approve: the same check as the device's own Wipe dialog. */
export function ApprovalConfirmationField({
  names,
  value,
  onChange,
  disabled,
  className,
}: ApprovalConfirmationFieldProps) {
  const id = useId();
  return (
    <div className={cn('flex w-full flex-col gap-[var(--spacing-system-xxs)]', className)}>
      <Label htmlFor={id}>Type {names[0]} to approve</Label>
      <Input
        id={id}
        value={value}
        onChange={event => onChange(event.target.value)}
        placeholder="Name"
        autoComplete="off"
        spellCheck={false}
        disabled={disabled}
      />
    </div>
  );
}
