'use client';

import type { ReactNode } from 'react';
import { cn } from '../../utils/cn';
import { ChatAttachmentChipStrip, ChatAttachmentFileInput, useChatAttachmentPicker } from '../chat/chat-attachment-bar';
import { PlusCircleIcon } from '../icons-v2-generated/signs-and-symbols/plus-circle-icon';
import { Button } from '../ui/button';
import { ContactSendFailure } from './contact-send-failure';
import { ContactSubmitButton, type ContactSubmitButtonProps } from './contact-submit-button';
import type { ContactFormState } from './use-contact-form';

/** How the parts of the one actions row stand in each look of the form; narrow, both are stacked. */
const ROW_CLASS = {
  /** "Attach files" · submit · the footer line. */
  default: {
    row: 'gap-[var(--spacing-system-mf)] content-md:flex-row content-md:items-center content-md:gap-[var(--spacing-system-lf)]',
    attach: '',
    footer: 'order-last',
    submit: 'content-md:w-auto',
  },
  /** "Attach files" · the footer line · submit in the last quarter; on a medium card the footer line is above them. */
  card: {
    row: 'gap-[var(--spacing-system-l)] content-md:flex-row content-md:flex-wrap content-md:items-center content-lg:grid content-lg:grid-cols-[auto_1fr_1fr_1fr]',
    attach: 'content-lg:col-start-1',
    footer:
      'text-center content-md:order-first content-md:w-full content-md:text-left content-lg:order-none content-lg:col-span-2 content-lg:col-start-2 content-lg:w-auto content-lg:text-right',
    submit: 'content-md:ml-auto content-md:w-auto content-lg:col-start-4 content-lg:ml-0 content-lg:w-full',
  },
} as const;
export type ContactFormLayout = keyof typeof ROW_CLASS;

export interface ContactFormActionsProps extends Omit<ContactSubmitButtonProps, 'state' | 'className'> {
  state: Pick<ContactFormState, 'attachments' | 'submitting' | 'waiting' | 'failure'>;
  layout: ContactFormLayout;
  attachmentsEnabled: boolean;
  /** The form says itself why a send failed, so that line's room is kept. A host's own submit says it elsewhere. */
  showsFailure: boolean;
  /** What to leave out of a message, with its links, above the button. */
  submitNote?: ReactNode;
  footerText?: string;
}

/** The last part of every contact and ticket form: the picked files, the note, why a send failed, the actions row. */
export function ContactFormActions({
  state,
  layout,
  attachmentsEnabled,
  showsFailure,
  submitNote,
  footerText,
  ...button
}: ContactFormActionsProps) {
  const { attachments, submitting, failure } = state;
  const picker = useChatAttachmentPicker({
    attachmentsCount: attachments.attachments.length,
    onAddFiles: attachments.addFiles,
    disabled: submitting,
  });
  const place = ROW_CLASS[layout];
  return (
    <>
      {attachmentsEnabled && (
        <ChatAttachmentChipStrip
          attachments={attachments.attachments}
          onRemove={attachments.removeAttachment}
          disabled={submitting}
        />
      )}
      <div className="flex flex-col gap-[var(--spacing-system-xsf)]">
        {submitNote && <p className="text-ods-text-secondary text-h6">{submitNote}</p>}
        {showsFailure && <ContactSendFailure failure={failure} />}
        <div className={cn('flex w-full flex-col', place.row)}>
          {attachmentsEnabled && (
            <>
              <ChatAttachmentFileInput {...picker.inputProps} />
              <Button
                type="button"
                variant="outline"
                leftIcon={<PlusCircleIcon size={20} />}
                onClick={picker.openPicker}
                disabled={!picker.canAddMore}
                className={cn('w-full content-md:w-auto', place.attach)}
              >
                Attach files
              </Button>
            </>
          )}
          {footerText && <p className={cn('text-ods-text-secondary text-h6', place.footer)}>{footerText}</p>}
          <ContactSubmitButton {...button} state={state} className={cn('w-full', place.submit)} />
        </div>
      </div>
    </>
  );
}
