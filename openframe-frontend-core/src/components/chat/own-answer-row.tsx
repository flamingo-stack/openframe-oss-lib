'use client';

import { type FormEvent, useId, useState } from 'react';
import { PLAYBOOK_WIRE_LIMITS } from '../../chat-protocol/playbook';
import { Send01Icon } from '../icons-v2-generated';
import { Button } from '../ui/button';
import { Form } from '../ui/form';
import { Input } from '../ui/input';

const PLACEHOLDER = 'Something else';

/**
 * The last row of a question's answers: the person's own words. The card adds it, never the assistant, so an answer
 * called "Other" is never one of the listed ones. It keeps its place once the question is answered, so the card stands still.
 */
export function OwnAnswerRow({ number, onSend }: { number: number; onSend?: (text: string) => void }) {
  const [text, setText] = useState('');
  const inputId = useId();
  const answer = text.trim();
  const send = (event: FormEvent) => {
    event.preventDefault();
    if (answer) onSend?.(answer);
  };
  return (
    <Form
      onSubmit={send}
      className="flex items-center gap-[var(--spacing-system-s)] border-t border-ods-border p-[var(--spacing-system-s)]"
    >
      <span className="shrink-0 text-ods-text-secondary text-h4">{number}.</span>
      <div className="min-w-0 flex-1">
        <Input
          id={inputId}
          aria-label="Your own answer"
          placeholder={PLACEHOLDER}
          value={text}
          maxLength={PLAYBOOK_WIRE_LIMITS.answer}
          disabled={!onSend}
          onChange={event => setText(event.target.value)}
        />
      </div>
      <Button
        type="submit"
        variant="transparent"
        size="icon"
        aria-label="Send your answer"
        disabled={!onSend || !answer}
        leftIcon={<Send01Icon />}
      />
    </Form>
  );
}
