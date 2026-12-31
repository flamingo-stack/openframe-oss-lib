'use client';

import { type FormEvent, useRef, useState } from 'react';
import { PLAYBOOK_WIRE_LIMITS } from '../../chat-protocol/playbook';
import { FaceSmile01Icon, Send01Icon } from '../icons-v2-generated';
import { Button } from '../ui/button';
import { Form } from '../ui/form';
import { Input } from '../ui/input';

/** What a field for the person's own answer says while it is empty: here and in a playbook's form. */
export const OWN_ANSWER_PLACEHOLDER = 'Custom Answer';

/**
 * The last row of a question's answers: the person's own words. The card adds it, never the assistant, so an answer
 * called "Other" is never one of the listed ones. It keeps its place once the question is answered, so the card stands still.
 */
export function OwnAnswerRow({ onSend }: { onSend?: (text: string) => void }) {
  const [text, setText] = useState('');
  const inputRef = useRef<HTMLInputElement>(null);
  const send = (event: FormEvent) => {
    event.preventDefault();
    const answer = text.trim();
    if (answer) onSend?.(answer);
    else inputRef.current?.focus();
  };
  return (
    <Form onSubmit={send} className="border-t border-ods-border">
      <Input
        ref={inputRef}
        density="row"
        aria-label="Your own answer"
        placeholder={OWN_ANSWER_PLACEHOLDER}
        value={text}
        maxLength={PLAYBOOK_WIRE_LIMITS.answer}
        disabled={!onSend}
        onChange={event => setText(event.target.value)}
        startAdornment={<FaceSmile01Icon />}
        endAdornment={
          // The target is 40px around a 20px glyph; the margin takes its empty side back, so the glyph sits on the padding.
          <Button
            type="submit"
            variant="bare"
            size="icon-md"
            className="-mr-2.5"
            aria-label="Send your answer"
            disabled={!onSend}
            leftIcon={<Send01Icon />}
          />
        }
      />
    </Form>
  );
}
