'use client';

import { useEffect, useRef } from 'react';
import { CheckCircleIcon } from '../icons-v2-generated/signs-and-symbols/check-circle-icon';
import { Button } from '../ui/button';

export interface ContactFormSuccessProps {
  /** What happens next, in one line. */
  text: string;
  /** What says the message arrived. Default "Thanks, we got your message." */
  title?: string;
  /** Where the visitor may go from here. */
  action?: { label: string; href: string };
}

/** What stands in the form's place once the message is sent. It takes the focus, so a screen reader reads it. */
export function ContactFormSuccess({ text, title = 'Thanks, we got your message.', action }: ContactFormSuccessProps) {
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => heading.current?.focus(), []);
  return (
    <div className="flex flex-col items-start gap-[var(--spacing-system-l)]">
      <CheckCircleIcon size={32} className="text-ods-success" aria-hidden />
      <div className="flex flex-col gap-[var(--spacing-system-xs)]">
        <h2
          ref={heading}
          tabIndex={-1}
          className="rounded-sm text-ods-text-primary text-h2 focus:outline-none focus-visible:ring-2 focus-visible:ring-ods-focus"
        >
          {title}
        </h2>
        <p className="text-ods-text-secondary text-h6">{text}</p>
      </div>
      {action && (
        <Button variant="outline" href={action.href}>
          {action.label}
        </Button>
      )}
    </div>
  );
}
