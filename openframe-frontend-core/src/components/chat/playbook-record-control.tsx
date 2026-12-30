'use client';

import { PLAYBOOK_RECORD_FIELD } from '../../chat-protocol/playbook';
import { type PlaybookFieldProps, playbookQuestionOf } from './playbook-field-props';
import { PlaybookTextControl } from './playbook-text-control';
import { RecordField } from './record-field';
import { useCanPickRecords } from './record-picker';

/** A record, in the field OpenFrame's own forms pick one with. Where none can be listed, its name is typed. */
export function PlaybookRecordControl({ command, field, value, disabled, onChange }: PlaybookFieldProps) {
  const canPick = useCanPickRecords(field.source);
  if (!field.source || !canPick) {
    return (
      <PlaybookTextControl command={command} field={field} value={value} disabled={disabled} onChange={onChange} />
    );
  }
  return (
    <RecordField
      label={playbookQuestionOf(field)}
      command={command}
      source={field.source}
      input={field.name === PLAYBOOK_RECORD_FIELD ? undefined : field.name}
      offered={field.options}
      value={value}
      many={field.many}
      disabled={disabled}
      onChange={onChange}
    />
  );
}
