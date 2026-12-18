'use client';

import { useId } from 'react';
import type { ChatPlaybookOption } from '../../chat-protocol/playbook';
import { FilterPill } from '../ui/filter-pill';
import { Label } from '../ui/label';
import { type PlaybookFieldProps, playbookQuestionOf } from './playbook-field-props';

/** A question answered by picking one of its values, or several when it takes many. */
export function PlaybookChoiceControl({ field, value, disabled, onChange }: PlaybookFieldProps) {
  const labelId = useId();
  const picked = new Set(value.map(option => option.value));
  const toggle = (option: ChatPlaybookOption) => {
    if (!field.many) onChange([option]);
    else if (picked.has(option.value)) onChange(value.filter(existing => existing.value !== option.value));
    else onChange([...value, option]);
  };
  return (
    <div role="group" aria-labelledby={labelId} className="flex min-w-0 flex-col gap-[var(--spacing-system-xxs)]">
      <Label id={labelId}>{playbookQuestionOf(field)}</Label>
      <div className="flex flex-wrap gap-[var(--spacing-system-xsf)]">
        {(field.options ?? []).map(option => (
          <FilterPill
            key={option.value}
            size="small"
            label={option.label}
            selected={picked.has(option.value)}
            disabled={disabled}
            onClick={() => toggle(option)}
          />
        ))}
      </div>
    </div>
  );
}
