'use client';

import type { ReactNode } from 'react';
import { Controller, type UseFormReturn } from 'react-hook-form';
import { type ContactFormData, companySizeOptions, referralSourceOptions } from '../../schemas/contact-schema';
import { fieldErrorId, FieldWrapper } from '../ui/field-wrapper';
import { Input } from '../ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '../ui/select';
import { Textarea } from '../ui/textarea';

/**
 * Fields the caller can suppress: every one. Hiding `name`, `email`, `helpCategory` or `message` needs a value for it in
 * `defaultValues`, because it is still required.
 */
export type ContactFormHideableField = 'name' | 'email' | 'companySize' | 'referralSource' | 'helpCategory' | 'message';

/** The rows of the message box: what most messages need, before it is dragged larger. */
const MESSAGE_ROWS = 4;

/**
 * One field: its label, its control, and room for one line of error that never moves what is below. `children` draws
 * the control with the props that tie it to its label and its error.
 */
export function ContactField({
  id,
  label,
  required = false,
  error,
  className,
  children,
}: {
  id: string;
  label: string;
  required?: boolean;
  error?: string;
  className?: string;
  children: (control: {
    id: string;
    'aria-invalid': boolean;
    'aria-required': boolean | undefined;
    'aria-describedby': string | undefined;
  }) => ReactNode;
}) {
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

function SelectField({
  form,
  name,
  label,
  placeholder,
  options,
  required,
}: {
  form: UseFormReturn<ContactFormData>;
  name: 'companySize' | 'referralSource' | 'helpCategory';
  label: string;
  placeholder: string;
  options: readonly string[];
  required?: boolean;
}) {
  return (
    <Controller
      control={form.control}
      name={name}
      render={({ field, fieldState }) => (
        <ContactField id={name} label={label} required={required} error={fieldState.error?.message}>
          {control => (
            <Select onValueChange={field.onChange} value={field.value ?? ''}>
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

export interface ContactFormFieldsProps {
  form: UseFormReturn<ContactFormData>;
  hideFields: readonly ContactFormHideableField[];
  helpCategoryOptions: readonly string[];
  messagePlaceholder: string;
  /** The classes of a row of two fields: one column on a narrow form. */
  pairClass: string;
}

/** The form's own fields, in order, each unless hidden. */
export function ContactFormFields({
  form,
  hideFields,
  helpCategoryOptions,
  messagePlaceholder,
  pairClass,
}: ContactFormFieldsProps) {
  const {
    register,
    formState: { errors },
  } = form;
  const shows = (field: ContactFormHideableField) => !hideFields.includes(field);
  return (
    <>
      {/* A hidden required field is still registered: without it react-hook-form leaves its default value out of the
          submit, the check fails and nothing visible happens. */}
      {(['name', 'email', 'helpCategory', 'message'] as const).map(
        field => !shows(field) && <input key={field} type="hidden" {...register(field)} />,
      )}
      {(shows('name') || shows('email')) && (
        <div className={pairClass}>
          {shows('name') && (
            <ContactField id="name" label="Your name" required error={errors.name?.message}>
              {control => (
                <Input {...control} {...register('name')} invalid={control['aria-invalid']} placeholder="Jane Doe" />
              )}
            </ContactField>
          )}
          {shows('email') && (
            <ContactField id="email" label="Email" required error={errors.email?.message}>
              {control => (
                // `noValidate` on the form: the browser's own bubble never stands in for the line under the field.
                <Input
                  {...control}
                  {...register('email')}
                  type="email"
                  autoComplete="email"
                  invalid={control['aria-invalid']}
                  placeholder="jane@company.com"
                />
              )}
            </ContactField>
          )}
        </div>
      )}
      {(shows('companySize') || shows('referralSource')) && (
        <div className={pairClass}>
          {shows('companySize') && (
            <SelectField
              form={form}
              name="companySize"
              label="Company size"
              placeholder="Select"
              options={companySizeOptions}
            />
          )}
          {shows('referralSource') && (
            <SelectField
              form={form}
              name="referralSource"
              label="How did you hear about us?"
              placeholder="Select"
              options={referralSourceOptions}
            />
          )}
        </div>
      )}
      {shows('helpCategory') && (
        <SelectField
          form={form}
          name="helpCategory"
          label="Choose your main interest"
          placeholder="Choose your main interest"
          options={helpCategoryOptions}
          required
        />
      )}
      {shows('message') && (
        <ContactField id="message" label="Your message" required error={errors.message?.message} className="flex-grow">
          {control => (
            <Textarea
              {...control}
              {...register('message')}
              invalid={control['aria-invalid']}
              rows={MESSAGE_ROWS}
              placeholder={messagePlaceholder}
              className="flex-grow"
            />
          )}
        </ContactField>
      )}
    </>
  );
}
