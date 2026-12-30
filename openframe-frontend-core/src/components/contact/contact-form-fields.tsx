'use client';

import { type UseFormReturn, useWatch } from 'react-hook-form';
import { type ContactFormData, companySizeOptions, referralSourceOptions } from '../../schemas/contact-schema';
import { Input } from '../ui/input';
import { Textarea } from '../ui/textarea';
import { ContactField } from './contact-field';
import { ContactSelectField } from './contact-select-field';

/**
 * Fields the caller can suppress: every one. Hiding `name`, `email`, `helpCategory` or `message` needs a value for it in
 * `defaultValues`, because it is still required.
 */
export type ContactFormHideableField = 'name' | 'email' | 'companySize' | 'referralSource' | 'helpCategory' | 'message';

/** The rows of the message box: what most messages need, before it is dragged larger. */
const MESSAGE_ROWS = 4;

export interface ContactFormFieldsProps {
  form: UseFormReturn<ContactFormData>;
  hideFields: readonly ContactFormHideableField[];
  helpCategoryOptions: readonly string[];
  messagePlaceholder: string;
  messageHints?: Readonly<Record<string, string>>;
  topicLabel: string;
  /** The classes of a row of two fields: one column on a narrow form. */
  pairClass: string;
}

/** The form's own fields, in order, each unless hidden. */
export function ContactFormFields({
  form,
  hideFields,
  helpCategoryOptions,
  messagePlaceholder,
  messageHints,
  topicLabel,
  pairClass,
}: ContactFormFieldsProps) {
  const {
    register,
    formState: { errors },
  } = form;
  // Nothing is picked until the visitor picks, whatever the field's type says.
  const topic: string | undefined = useWatch({ control: form.control, name: 'helpCategory' });
  const shows = (field: ContactFormHideableField) => !hideFields.includes(field);
  return (
    <>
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
            <ContactSelectField
              form={form}
              name="companySize"
              label="Company size"
              placeholder="Select"
              options={companySizeOptions}
            />
          )}
          {shows('referralSource') && (
            <ContactSelectField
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
        <ContactSelectField
          form={form}
          name="helpCategory"
          label={topicLabel}
          placeholder={topicLabel}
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
              placeholder={(topic && messageHints?.[topic]) || messagePlaceholder}
              className="flex-grow"
            />
          )}
        </ContactField>
      )}
    </>
  );
}
