'use client';

import type { ReactNode } from 'react';
import { fieldErrorId, FieldWrapper } from '../ui/field-wrapper';

/** What ties a control to its field's label and its line of error. */
export interface ContactFieldControl {
  id: string;
  'aria-invalid': boolean;
  'aria-required': boolean | undefined;
  'aria-describedby': string | undefined;
}

export interface ContactFieldProps {
  id: string;
  label: string;
  required?: boolean;
  error?: string;
  className?: string;
  children: (control: ContactFieldControl) => ReactNode;
}

/**
 * One field: its label, its control, and room for one line of error that never moves what is below. `children` draws
 * the control with the props that tie it to its label and its error.
 */
export function ContactField({ id, label, required = false, error, className, children }: ContactFieldProps) {
  return (
    <FieldWrapper
      label={label}
      htmlFor={id}
      labelVariant="large"
      required={required}
      error={error}
      errorSlot
      className={className}
    >
      {children({
        id,
        'aria-invalid': !!error,
        'aria-required': required || undefined,
        'aria-describedby': error ? fieldErrorId(id) : undefined,
      })}
    </FieldWrapper>
  );
}
