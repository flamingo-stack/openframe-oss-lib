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

import { type FormEvent, useId, useState } from 'react';
import {
  type ChatPlaybookField,
  type ChatPlaybookInputsPart,
  type ChatPlaybookOption,
  PLAYBOOK_RECORD_FIELD,
  type PlaybookRequest,
  playbookCommand,
  readPlaybookCommand,
} from '../../chat-protocol/playbook';
import { extractRecordLinks } from '../../chat-protocol/record-link';
import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { CHAT_BLOCK_CLASS } from './chat-block-frame';
import { PlaybookField } from './playbook-field';

/** Several picks of one field, as the one line a message and a request carry. */
const PICKS_SEPARATOR = ', ';

type Answers = Readonly<Record<string, readonly ChatPlaybookOption[]>>;

function initialAnswers(fields: readonly ChatPlaybookField[]): Answers {
  return Object.fromEntries(fields.map(field => [field.name, field.value ? [field.value] : []]));
}

/** An answer as the message writes it: by its name, except a record of OpenFrame, whose link the chat draws. */
const written = ({ value, label }: ChatPlaybookOption): string =>
  extractRecordLinks(value).length > 0 ? value : label;

/** What Start sends: the playbook's title and a line per answer, as the person's words, and the command with its record
 *  and the answers by name beside them. */
export function playbookStartOf(
  data: ChatPlaybookInputsPart['data'],
  answers: Answers,
): { text: string; request: PlaybookRequest } {
  const command = readPlaybookCommand(data.ref);
  // A form that asks for the record says it: cleared there, the command goes without the one it came with.
  const asksRecord = data.fields.some(field => field.name === PLAYBOOK_RECORD_FIELD);
  const record = asksRecord ? answers[PLAYBOOK_RECORD_FIELD]?.[0]?.value : command?.typed?.trim();
  const ref = playbookCommand({ name: command?.name ?? null }, record ? { id: record } : null);
  const inputs: Record<string, string> = {};
  // A record that came with the command and is not asked for again is still said.
  const lines: string[] = [!asksRecord && record ? `${data.title}: ${record}` : data.title];
  for (const field of data.fields) {
    const chosen = answers[field.name] ?? [];
    if (field.name === PLAYBOOK_RECORD_FIELD) {
      if (chosen[0]) lines.push(`${field.question} ${written(chosen[0])}`);
      continue;
    }
    // One that came filled in and was cleared is said to be empty: left out, its default would be used again.
    if (chosen.length === 0 && field.value) inputs[field.name] = '';
    if (chosen.length === 0) continue;
    inputs[field.name] = chosen.map(option => option.value).join(PICKS_SEPARATOR);
    lines.push(`${field.question} ${chosen.map(option => option.label).join(PICKS_SEPARATOR)}`);
  }
  return {
    text: lines.join('\n'),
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
  const commandName = readPlaybookCommand(data.ref)?.name ?? '';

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
          command={commandName}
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
