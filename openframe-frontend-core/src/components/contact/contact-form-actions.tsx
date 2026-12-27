'use client';

import { type ReactNode, useEffect, useRef } from 'react';
import { cn } from '../../utils/cn';
import { ChatAttachmentAddButton, ChatAttachmentChipStrip, useChatAttachmentPicker } from '../chat/chat-attachment-bar';
import { PlusCircleIcon } from '../icons-v2-generated/signs-and-symbols/plus-circle-icon';
import { Button, type ButtonProps } from '../ui/button';
import type { ContactFormState } from './use-contact-form';

export interface ContactFormActionsProps {
  state: Pick<ContactFormState, 'attachments' | 'submitting' | 'waiting' | 'failure'>;
  attachmentsEnabled: boolean;
  /** What to leave out of a message, with its links, above the button. */
  submitNote?: ReactNode;
  footerText?: string;
  submitLabel: string;
  buttonVariant: ButtonProps['variant'];
  buttonClassName: string;
}

/** The form's last part, in the contact form's look: the note, why a send failed, the button. */
export function ContactFormActions(props: ContactFormActionsProps) {
  const { state, attachmentsEnabled, submitNote, footerText } = props;
  const { attachments, submitting, failure } = state;
  return (
    <>
      {attachmentsEnabled && (
        <div className="flex flex-col gap-2">
          <ChatAttachmentChipStrip
            attachments={attachments.attachments}
            onRemove={attachments.removeAttachment}
            disabled={submitting}
          />
          <div className="flex items-center gap-2">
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
      <div className="flex flex-col gap-2">
        {submitNote && <p className="text-ods-text-secondary text-h6">{submitNote}</p>}
        <SendFailure failure={failure} />
        <div className="flex flex-col items-start gap-4 content-md:flex-row content-md:items-center content-md:gap-6">
          <SubmitButton {...props} className="w-full content-md:w-auto" />
          {footerText && <p className="text-ods-text-secondary text-h6">{footerText}</p>}
        </div>
      </div>
    </>
  );
}

/**
 * The same part in the app's form card (OpenFrame's Help Center): the chips (none, no row) above one actions row,
 * "Attach files" · the footer line · submit in the last quarter on a wide card (Figma's `auto 1fr 1fr 1fr`); on a
 * medium card the footer line sits above Attach (left) and submit (right); narrow, stacked.
 */
export function ContactFormCardActions(props: ContactFormActionsProps) {
  const { state, attachmentsEnabled, submitNote, footerText } = props;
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
      {failure && <SendFailure failure={failure} />}
      <div className="flex w-full flex-col gap-[var(--spacing-system-l)] content-md:flex-row content-md:flex-wrap content-md:items-center content-lg:grid content-lg:grid-cols-[auto_1fr_1fr_1fr]">
        {attachmentsEnabled && (
          <>
            <input {...picker.inputProps} />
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
        <SubmitButton
          {...props}
          className="w-full content-md:ml-auto content-md:w-auto content-lg:col-start-4 content-lg:ml-0 content-lg:w-full"
        />
      </div>
    </>
  );
}

function SubmitButton({
  state: { submitting, waiting, failure },
  submitLabel,
  buttonVariant,
  buttonClassName,
  className,
}: ContactFormActionsProps & { className: string }) {
  const button = useRef<HTMLButtonElement>(null);
  // The button is disabled while the message is sent, which drops its focus: after a failed send it has it again.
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

/** Why the message was not sent. Its room is always kept (two lines on a phone), so the button never moves. */
function SendFailure({ failure }: { failure: string | null }) {
  return (
    <p role="alert" className="min-h-[2lh] text-ods-error text-h6 content-md:min-h-[1lh]">
      {failure}
    </p>
  );
}
