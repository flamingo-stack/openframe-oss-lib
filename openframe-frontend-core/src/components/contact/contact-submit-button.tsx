'use client';

import { useEffect, useRef } from 'react';
import { cn } from '../../utils/cn';
import { Button, type ButtonProps } from '../ui/button';
import type { ContactFormState } from './use-contact-form';

export interface ContactSubmitButtonProps {
  state: Pick<ContactFormState, 'submitting' | 'waiting' | 'failure'>;
  submitLabel: string;
  buttonVariant: ButtonProps['variant'];
  buttonClassName: string;
  /** Its place in the actions row it stands in. */
  className: string;
}

/** The form's submit button. It is disabled while the message is sent, which drops its focus: after a failed send it has it again. */
export function ContactSubmitButton({
  state: { submitting, waiting, failure },
  submitLabel,
  buttonVariant,
  buttonClassName,
  className,
}: ContactSubmitButtonProps) {
  const button = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    if (failure) button.current?.focus();
  }, [failure]);
  return (
    <Button
      ref={button}
      type="submit"
      loading={submitting}
      disabled={submitting || waiting}
      variant={buttonVariant}
      className={cn(className, buttonClassName)}
    >
      {submitLabel}
    </Button>
  );
}
