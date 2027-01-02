'use client';

import { useId, useState } from 'react';
import { type ChatPlaybookOption, PLAYBOOK_WIRE_LIMITS } from '../../chat-protocol/playbook';
import { FilterPill } from '../ui/filter-pill';
import { Input } from '../ui/input';
import { Label } from '../ui/label';
import { OWN_ANSWER_PLACEHOLDER } from './own-answer-row';
import { type PlaybookFieldProps, playbookQuestionOf } from './playbook-field-props';

/** A question answered by picking one of its values, or several when it takes many, and in the person's own words unless
 *  the playbook takes only what it lists. */
export function PlaybookChoiceControl({ field, value, disabled, onChange }: PlaybookFieldProps) {
  const labelId = useId();
  const picked = new Set(value.map(option => option.value));
  const listed = new Set((field.options ?? []).map(option => option.value));
  // Kept as typed: words that happen to match a listed answer on the way ('Now', 'Now and then') stay in the field.
  const [words, setWords] = useState(() => value.find(option => !listed.has(option.value))?.label ?? '');
  const answerInWords = (text: string) => {
    setWords(text);
    const answer = text.trim();
    const kept = field.many ? value.filter(option => listed.has(option.value)) : [];
    onChange(answer ? [...kept, { value: answer, label: answer }] : kept);
  };
  const toggle = (option: ChatPlaybookOption) => {
    if (!field.many) {
      setWords('');
      onChange([option]);
    } else if (picked.has(option.value)) onChange(value.filter(existing => existing.value !== option.value));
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
      {!field.listedOnly && (
        <Input
          aria-label={`${field.question} Your own answer`}
          placeholder={OWN_ANSWER_PLACEHOLDER}
          value={words}
          maxLength={PLAYBOOK_WIRE_LIMITS.answer}
          disabled={disabled}
          onChange={event => answerInWords(event.target.value)}
        />
      )}
    </div>
  );
}
