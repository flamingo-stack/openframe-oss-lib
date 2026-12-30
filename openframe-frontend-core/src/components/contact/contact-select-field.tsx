'use client';

import { Controller, type UseFormReturn } from 'react-hook-form';
import type { ContactFormData } from '../../schemas/contact-schema';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '../ui/select';
import { ContactField } from './contact-field';

export interface ContactSelectFieldProps {
  form: UseFormReturn<ContactFormData>;
  name: 'companySize' | 'referralSource' | 'helpCategory';
  label: string;
  placeholder: string;
  options: readonly string[];
  required?: boolean;
}

/** A field of the contact form whose value is picked from a list. */
export function ContactSelectField({ form, name, label, placeholder, options, required }: ContactSelectFieldProps) {
  return (
    <Controller
      control={form.control}
      name={name}
      render={({ field, fieldState }) => (
        <ContactField id={name} label={label} required={required} error={fieldState.error?.message}>
          {control => (
            // Radix answers an empty value of its own when a value is set before its hidden list has the option: that is
            // nobody's pick, and it would clear a topic the host or a restored draft filled in.
            <Select onValueChange={value => value && field.onChange(value)} value={field.value ?? ''}>
              {/* The ref is what a failed submit moves the focus to. */}
              <SelectTrigger {...control} ref={field.ref} invalid={control['aria-invalid']}>
                <SelectValue placeholder={placeholder} />
              </SelectTrigger>
              <SelectContent>
                {options.map(option => (
                  <SelectItem key={option} value={option}>
                    {option}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          )}
        </ContactField>
      )}
    />
  );
}
