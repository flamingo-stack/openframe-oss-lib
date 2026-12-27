'use client';

import type { ReactNode } from 'react';
import { ChatAttachmentAddButton, ChatAttachmentChipStrip } from '../chat/chat-attachment-bar';
import { ContactSendFailure } from './contact-send-failure';
import { ContactSubmitButton, type ContactSubmitButtonProps } from './contact-submit-button';
import type { ContactFormState } from './use-contact-form';

export interface ContactFormActionsProps extends Omit<ContactSubmitButtonProps, 'state' | 'className'> {
  state: Pick<ContactFormState, 'attachments' | 'submitting' | 'waiting' | 'failure'>;
  attachmentsEnabled: boolean;
  /** What to leave out of a message, with its links, above the button. */
  submitNote?: ReactNode;
  footerText?: string;
}

/** The form's last part, in the contact form's look: the note, why a send failed, the button. */
export function ContactFormActions({
  state,
  attachmentsEnabled,
  submitNote,
  footerText,
  ...button
}: ContactFormActionsProps) {
  const { attachments, submitting, failure } = state;
  return (
    <>
      {attachmentsEnabled && (
        <div className="flex flex-col gap-[var(--spacing-system-xsf)]">
          <ChatAttachmentChipStrip
            attachments={attachments.attachments}
            onRemove={attachments.removeAttachment}
            disabled={submitting}
          />
          <div className="flex items-center gap-[var(--spacing-system-xsf)]">
            <ChatAttachmentAddButton
              attachmentsEnabled
              attachmentsCount={attachments.attachments.length}
              onAddFiles={attachments.addFiles}
              disabled={submitting}
            />
            <span className="text-ods-text-secondary text-h6">Attach files (optional)</span>
          </div>
        </div>
      )}
      <div className="flex flex-col gap-[var(--spacing-system-xsf)]">
        {submitNote && <p className="text-ods-text-secondary text-h6">{submitNote}</p>}
        <ContactSendFailure failure={failure} />
        <div className="flex flex-col items-start gap-[var(--spacing-system-mf)] content-md:flex-row content-md:items-center content-md:gap-[var(--spacing-system-lf)]">
          <ContactSubmitButton {...button} state={state} className="w-full content-md:w-auto" />
          {footerText && <p className="text-ods-text-secondary text-h6">{footerText}</p>}
        </div>
      </div>
    </>
  );
}
