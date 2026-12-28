'use client';

/**
 * A playbook's form (`data-playbook-inputs`): everything its command and the page did not fill, asked once, with one
 * Start. What is already known shows its value and where it came from, and can still be changed.
 *
 * Start sends the same playbook again: the text a person reads (its title, then one line per answer) and, beside it, its
 * address and the answers by input name. Picking the command's own record puts it in the address. Like an ask card the
 * form is live only until the person says something after it (`ChatMessageList` withholds `onStart`), so a replayed
 * thread shows what was asked and starts nothing.
 */

import { type FormEvent, useId, useState } from 'react';
import {
  type ChatPlaybookField,
  type ChatPlaybookInputsPart,
  type ChatPlaybookOption,
  commandAbout,
  PLAYBOOK_RECORD_FIELD,
  type PlaybookRequest,
} from '../../chat-protocol/playbook';
import { extractRecordLinks } from '../../chat-protocol/record-link';
import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { Form } from '../ui/form';
import { CHAT_BLOCK_CLASS } from './chat-block-frame';
import { PlaybookField } from './playbook-field';
import { commandWithoutRecord } from './utils/command-record';

/** Several picks of one field, as the one line a message and a request carry. */
const PICKS_SEPARATOR = ', ';

type Answers = Readonly<Record<string, readonly ChatPlaybookOption[]>>;

function initialAnswers(fields: readonly ChatPlaybookField[]): Answers {
  return Object.fromEntries(fields.map(field => [field.name, field.value ? [field.value] : []]));
}

/** A picked answer in the message: by its name, or as the link the chat draws a record of OpenFrame with. */
const inWords = ({ value, label }: ChatPlaybookOption): string =>
  extractRecordLinks(value).length > 0 ? value : label;

/** What Start sends: the form in words, its title and a line per answer, and beside it the playbook with the answers. */
export function playbookStartOf(
  data: ChatPlaybookInputsPart['data'],
  answers: Answers,
): { text: string; request: PlaybookRequest } {
  const picked = data.fields.map(field => ({ field, chosen: answers[field.name] ?? [] }));
  const answered = picked.filter(({ chosen }) => chosen.length > 0);
  // The command's own record goes after its address, which holds none while the form asks for it; every other answer
  // goes by its name.
  const record = picked.find(({ field }) => field.name === PLAYBOOK_RECORD_FIELD)?.chosen[0]?.value;
  const inputs = Object.fromEntries(
    picked
      // One that came filled in and was cleared is said to be empty: left out, its default would be used again.
      .filter(({ field, chosen }) => field.name !== PLAYBOOK_RECORD_FIELD && (chosen.length > 0 || field.value))
      .map(({ field, chosen }) => [field.name, chosen.map(option => option.value).join(PICKS_SEPARATOR)]),
  );
  return {
    text: [
      data.title,
      ...answered.map(({ field, chosen }) => `${field.question} ${chosen.map(inWords).join(PICKS_SEPARATOR)}`),
    ].join('\n'),
    request: {
      ref: commandAbout(data.ref, record),
      ...(data.start ? { start: data.start } : {}),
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
  // What its record questions are searched by: never the name of an OpenFrame record, which stays in OpenFrame.
  const command = commandWithoutRecord(data.ref).replace(/^\//, '');

  const start = (event: FormEvent) => {
    event.preventDefault();
    if (!onStart || missing.length > 0) return;
    const { text, request } = playbookStartOf(data, answers);
    onStart(text, request);
  };

  return (
    <Form aria-labelledby={titleId} onSubmit={start} className={cn(CHAT_BLOCK_CLASS, className)}>
      <p id={titleId} className="min-w-0 break-words text-ods-text-primary text-h4">
        {data.title}
      </p>
      {data.fields.map(field => (
        <PlaybookField
          key={field.name}
          command={command}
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
    </Form>
  );
}
