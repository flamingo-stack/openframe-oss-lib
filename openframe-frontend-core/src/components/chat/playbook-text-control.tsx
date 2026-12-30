'use client';

import { type ChatPlaybookOption, PLAYBOOK_WIRE_LIMITS } from '../../chat-protocol/playbook';
import { Input } from '../ui/input';
import { type PlaybookFieldProps, playbookQuestionOf } from './playbook-field-props';

const textAnswer = (text: string): ChatPlaybookOption[] =>
  text.trim() ? [{ value: text.trim(), label: text.trim() }] : [];

/** A question answered in words. */
export function PlaybookTextControl({ field, value, disabled, onChange }: PlaybookFieldProps) {
  return (
    <Input
      label={playbookQuestionOf(field)}
      defaultValue={value[0]?.label ?? ''}
      maxLength={PLAYBOOK_WIRE_LIMITS.answer}
      disabled={disabled}
      onChange={event => onChange(textAnswer(event.target.value))}
    />
  );
}
