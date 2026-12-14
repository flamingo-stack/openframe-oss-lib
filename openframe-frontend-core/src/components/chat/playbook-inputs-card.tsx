'use client';

/**
 * A playbook's form (`data-playbook-inputs`): everything its command and the page did not fill, asked once, with one
 * Start. What is already known shows its value and where it came from, and can still be changed.
 *
 * Start sends the same command again: the text a person reads (`/release-email v1.9.0`, then one line per answer) and,
 * beside it, the answers by input name. Picking the command's own record puts it in the command. Like an ask card the
 * form is live only until the person says something after it (`ChatMessageList` withholds `onStart`), so a replayed
 * thread shows what was asked and starts nothing.
 */

import { type FormEvent, type ReactNode, useId, useState } from 'react';
import {
  type ChatPlaybookField,
  type ChatPlaybookInputsPart,
  type ChatPlaybookOption,
  PLAYBOOK_RECORD_FIELD,
  PLAYBOOK_WIRE_LIMITS,
  type PlaybookRequest,
  playbookCommand,
  readPlaybookCommand,
} from '../../chat-protocol/playbook';
import { cn } from '../../utils/cn';
import { Chevron02DownIcon } from '../icons-v2-generated';
import { Button } from '../ui/button';
import { FilterPill } from '../ui/filter-pill';
import { Input } from '../ui/input';
import { Label } from '../ui/label';
import { CHAT_BLOCK_CLASS } from './chat-block-frame';
import { RecordPicker, useCanPickRecords } from './record-picker';
import type { PickedRecord } from './types/context-item.types';

/** Several picks of one field, as the one line a message and a request carry. */
const PICKS_SEPARATOR = ', ';

const FIELD_ORIGIN_NOTE: Record<NonNullable<ChatPlaybookField['from']>, string> = {
  command: 'From the command',
  default: 'Suggested',
};

type Answers = Readonly<Record<string, readonly ChatPlaybookOption[]>>;

const questionOf = (field: ChatPlaybookField) => (field.required ? field.question : `${field.question} (optional)`);

const textAnswer = (text: string): ChatPlaybookOption[] =>
  text.trim() ? [{ value: text.trim(), label: text.trim() }] : [];

function initialAnswers(fields: readonly ChatPlaybookField[]): Answers {
  return Object.fromEntries(fields.map(field => [field.name, field.value ? [field.value] : []]));
}

/** What Start sends: the command with its record, a line per answer, and the answers by name. */
export function playbookStartOf(
  data: ChatPlaybookInputsPart['data'],
  answers: Answers,
): { text: string; request: PlaybookRequest } {
  const command = readPlaybookCommand(data.ref);
  const picked = answers[PLAYBOOK_RECORD_FIELD]?.[0]?.value;
  const record = picked ?? command?.typed?.trim();
  const ref = playbookCommand({ name: command?.name ?? null }, record ? { id: record } : null);
  const inputs: Record<string, string> = {};
  const lines: string[] = [];
  for (const field of data.fields) {
    const chosen = answers[field.name] ?? [];
    if (field.name === PLAYBOOK_RECORD_FIELD) continue;
    // One that came filled in and was cleared is said to be empty: left out, its default would be used again.
    if (chosen.length === 0 && field.value) inputs[field.name] = '';
    if (chosen.length === 0) continue;
    inputs[field.name] = chosen.map(option => option.value).join(PICKS_SEPARATOR);
    lines.push(`${field.question} ${chosen.map(option => option.label).join(PICKS_SEPARATOR)}`);
  }
  return {
    text: [ref, ...lines].join('\n'),
    request: {
      ref,
      start: data.start ?? (record ? 'record' : 'command'),
      ...(Object.keys(inputs).length > 0 ? { inputs } : {}),
    },
  };
}

export interface PlaybookInputsCardProps {
  data: ChatPlaybookInputsPart['data'];
  /** Sends the run. Absent once the person has said something after the form: it is then read only. */
  onStart?: (text: string, playbook: PlaybookRequest) => void;
  className?: string;
}

export function PlaybookInputsCard({ data, onStart, className }: PlaybookInputsCardProps) {
  const [answers, setAnswers] = useState<Answers>(() => initialAnswers(data.fields));
  const titleId = useId();
  const answerOf = (field: ChatPlaybookField) => answers[field.name] ?? [];
  const missing = data.fields.filter(field => field.required && answerOf(field).length === 0);
  const locked = !onStart;

  const start = (event: FormEvent) => {
    event.preventDefault();
    if (!onStart || missing.length > 0) return;
    const { text, request } = playbookStartOf(data, answers);
    onStart(text, request);
  };

  return (
    <form aria-labelledby={titleId} onSubmit={start} className={cn(CHAT_BLOCK_CLASS, className)}>
      <p id={titleId} className="min-w-0 break-words text-ods-text-primary text-h4">
        {data.title}
      </p>
      {data.fields.map(field => (
        <PlaybookField
          key={field.name}
          command={readPlaybookCommand(data.ref)?.name ?? ''}
          field={field}
          value={answerOf(field)}
          disabled={locked}
          onChange={next => setAnswers(current => ({ ...current, [field.name]: next }))}
        />
      ))}
      {!locked && (
        <div className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)]">
          <Button type="submit" size="small" disabled={missing.length > 0}>
            Start
          </Button>
          <p role="status" className="text-ods-text-secondary text-h6">
            {missing.length > 0 ? `${missing.length} to fill in` : ''}
          </p>
        </div>
      )}
    </form>
  );
}

interface PlaybookFieldProps {
  command: string;
  field: ChatPlaybookField;
  value: readonly ChatPlaybookOption[];
  disabled: boolean;
  onChange: (next: readonly ChatPlaybookOption[]) => void;
}

function TextControl({ field, value, disabled, onChange }: PlaybookFieldProps) {
  return (
    <Input
      label={questionOf(field)}
      defaultValue={value[0]?.label ?? ''}
      maxLength={PLAYBOOK_WIRE_LIMITS.answer}
      disabled={disabled}
      onChange={event => onChange(textAnswer(event.target.value))}
    />
  );
}

function ChoiceControl({ field, value, disabled, onChange }: PlaybookFieldProps) {
  const labelId = useId();
  const picked = new Set(value.map(option => option.value));
  const toggle = (option: ChatPlaybookOption) => {
    if (!field.many) onChange([option]);
    else if (picked.has(option.value)) onChange(value.filter(existing => existing.value !== option.value));
    else onChange([...value, option]);
  };
  return (
    <div role="group" aria-labelledby={labelId} className="flex min-w-0 flex-col gap-[var(--spacing-system-xxs)]">
      <Label id={labelId}>{questionOf(field)}</Label>
      <div className="flex flex-wrap gap-[var(--spacing-system-xsf)]">
        {(field.options ?? []).map(option => (
          <FilterPill
            key={option.value}
            size="small"
            label={option.label}
            selected={picked.has(option.value)}
            onClick={disabled ? undefined : () => toggle(option)}
          />
        ))}
      </div>
    </div>
  );
}

/** A record: the composer's own record list, opened under the field. Where none can be listed, its name is typed. */
function RecordControl({ command, field, value, disabled, onChange }: PlaybookFieldProps) {
  const labelId = useId();
  const valueId = useId();
  const [open, setOpen] = useState(false);
  const canPick = useCanPickRecords(field.source);
  if (!field.source || !canPick) {
    return <TextControl command={command} field={field} value={value} disabled={disabled} onChange={onChange} />;
  }
  const pick = ({ value: picked, label }: PickedRecord) => {
    const option = { value: picked, label };
    if (!field.many) {
      onChange([option]);
      setOpen(false);
    } else if (value.some(existing => existing.value === picked)) {
      onChange(value.filter(existing => existing.value !== picked));
    } else onChange([...value, option]);
  };
  return (
    <div className="flex min-w-0 flex-col gap-[var(--spacing-system-xxs)]">
      <Label id={labelId}>{questionOf(field)}</Label>
      <Button
        variant="field"
        type="button"
        aria-labelledby={`${labelId} ${valueId}`}
        aria-expanded={open}
        disabled={disabled}
        // A click on the field closes its own list: the list does not take it for a click outside.
        data-context-trigger
        onClick={() => setOpen(current => !current)}
      >
        <span
          id={valueId}
          className={cn('min-w-0 flex-1 truncate', value.length === 0 && !disabled && 'text-ods-text-secondary')}
        >
          {value.length > 0 ? value.map(option => option.label).join(PICKS_SEPARATOR) : 'Choose'}
        </span>
        <Chevron02DownIcon size={20} className={cn('text-ods-text-secondary', open && 'rotate-180')} />
      </Button>
      {open && (
        <RecordPicker
          inline
          command={command}
          source={field.source}
          input={field.name === PLAYBOOK_RECORD_FIELD ? undefined : field.name}
          offered={field.options}
          selected={value}
          many={field.many}
          onPick={pick}
          onClose={() => setOpen(false)}
        />
      )}
    </div>
  );
}

/** How each kind of question is answered. */
const FIELD_CONTROLS: Record<ChatPlaybookField['kind'], (props: PlaybookFieldProps) => ReactNode> = {
  text: TextControl,
  choice: ChoiceControl,
  record: RecordControl,
};

/** One question: its words, the answer's control, and where an answer already there came from. */
function PlaybookField({ command, field, value, disabled, onChange }: PlaybookFieldProps) {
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
