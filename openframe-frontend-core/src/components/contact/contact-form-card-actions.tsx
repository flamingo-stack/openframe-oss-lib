'use client';

import { ChatAttachmentChipStrip, ChatAttachmentFileInput, useChatAttachmentPicker } from '../chat/chat-attachment-bar';
import { PlusCircleIcon } from '../icons-v2-generated/signs-and-symbols/plus-circle-icon';
import { Button } from '../ui/button';
import type { ContactFormActionsProps } from './contact-form-actions';
import { ContactSendFailure } from './contact-send-failure';
import { ContactSubmitButton } from './contact-submit-button';

/**
 * The form's last part in the form card's look: the chips (none, no row) above one actions row, "Attach files" · the
 * footer line · submit in the last quarter on a wide card (Figma's `auto 1fr 1fr 1fr`); on a medium card the footer
 * line sits above Attach (left) and submit (right); narrow, stacked.
 */
export function ContactFormCardActions({
  state,
  attachmentsEnabled,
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
  return (
    <>
      {attachmentsEnabled && (
        <ChatAttachmentChipStrip
          attachments={attachments.attachments}
          onRemove={attachments.removeAttachment}
          disabled={submitting}
        />
      )}
      {submitNote && <p className="text-ods-text-secondary text-h6">{submitNote}</p>}
      {failure && <ContactSendFailure failure={failure} />}
      <div className="flex w-full flex-col gap-[var(--spacing-system-l)] content-md:flex-row content-md:flex-wrap content-md:items-center content-lg:grid content-lg:grid-cols-[auto_1fr_1fr_1fr]">
        {attachmentsEnabled && (
          <>
            <ChatAttachmentFileInput {...picker.inputProps} />
            <Button
              type="button"
              variant="outline"
              leftIcon={<PlusCircleIcon size={20} />}
              onClick={picker.openPicker}
              disabled={!picker.canAddMore}
              className="w-full content-md:w-auto content-lg:col-start-1"
            >
              Attach files
            </Button>
          </>
        )}
        {footerText && (
          <p className="text-center text-ods-text-secondary text-h6 content-md:order-first content-md:w-full content-md:text-left content-lg:order-none content-lg:col-span-2 content-lg:col-start-2 content-lg:w-auto content-lg:text-right">
            {footerText}
          </p>
        )}
        <ContactSubmitButton
          {...button}
          state={state}
          className="w-full content-md:ml-auto content-md:w-auto content-lg:col-start-4 content-lg:ml-0 content-lg:w-full"
        />
      </div>
    </>
  );
}
