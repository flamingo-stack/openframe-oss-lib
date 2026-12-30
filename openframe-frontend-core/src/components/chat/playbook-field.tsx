'use client';

import type { ReactNode } from 'react';
import type { ChatPlaybookField } from '../../chat-protocol/playbook';
import { PlaybookChoiceControl } from './playbook-choice-control';
import type { PlaybookFieldProps } from './playbook-field-props';
import { PlaybookRecordControl } from './playbook-record-control';
import { PlaybookTextControl } from './playbook-text-control';

const FIELD_ORIGIN_NOTE: Record<NonNullable<ChatPlaybookField['from']>, string> = {
  command: 'From the command',
  default: 'Suggested',
};

/** How each kind of question is answered. */
const FIELD_CONTROLS: Record<ChatPlaybookField['kind'], (props: PlaybookFieldProps) => ReactNode> = {
  text: PlaybookTextControl,
  choice: PlaybookChoiceControl,
  record: PlaybookRecordControl,
};

/** One question of a playbook's form: its words, the answer's control, and where an answer already there came from. */
export function PlaybookField({ command, field, value, disabled, onChange }: PlaybookFieldProps) {
  const sameAsGiven = field.from && value.length === 1 && value[0].value === field.value?.value;
  const Control = FIELD_CONTROLS[field.kind];
  return (
    <div className="flex min-w-0 flex-col gap-[var(--spacing-system-xxs)]">
      <Control command={command} field={field} value={value} disabled={disabled} onChange={onChange} />
      {sameAsGiven && field.from && (
        <span className="text-ods-text-secondary text-h6">{FIELD_ORIGIN_NOTE[field.from]}</span>
      )}
    </div>
  );
}
