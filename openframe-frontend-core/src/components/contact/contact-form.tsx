'use client';

/**
 * `<ContactForm />` — the canonical contact form used by every public
 * surface (case-study pitch, generic /contact, Help Center ticket creation,
 * access requests).
 *
 * Self-contained inside the lib — host-specific values (user id for
 * tracking, platform-specific contact reasons, reddit-click attribution
 * id) flow IN via props. The hub passes them via a thin
 * `<ContactForm>` wrapper that resolves them from `useAuth` /
 * `getAppConfig` / `getStoredRedditClickId`. Other embedders pass
 * whatever they have (or omit).
 *
 * What it does is `useContactForm`; how it looks is its fields, its actions row and the message that
 * takes its place once sent. The form stays under that message, hidden, so the card keeps one height.
 *
 * Field-hide + custom-submit + extra-top-field knobs let one form
 * serve both contact and ticket-creation flows without forking:
 *   - Contact page: every field, sent to the host's contact endpoint.
 *   - Ticket page: hides name/email/companySize/referralSource/
 *     helpCategory; supplies `extraTopField` (a Subject input) +
 *     `onCustomSubmit` wired to `useTicketActions.submitTicket`.
 */

import type { ReactNode } from 'react';
import type { ChatAttachment } from '../../chat-protocol/attachment';
import { type ContactFormData, defaultHelpCategoryOptions } from '../../schemas/contact-schema';
import { cn } from '../../utils/cn';
import type { FormRescueDefinition } from '../../utils/form-rescue';
import { accentSentenceMarks, SECTION_HEADING_CLASS } from '../layout/page-heading';
import type { ButtonProps } from '../ui/button';
import { Form } from '../ui/form';
import { HoneypotField } from '../ui/honeypot-field';
import { ContactFormActions, type ContactFormLayout } from './contact-form-actions';
import { ContactFormFields, type ContactFormHideableField } from './contact-form-fields';
import { ContactFormSuccess } from './contact-form-success';
import { useContactForm } from './use-contact-form';
import type { ContactKnownValues } from './use-known-values';

export interface ContactFormProps {
  /** Host-side user id the message is attributed to. The hub wrapper passes `useAuth().user?.id`; the lib's Help
   *  Center `useChatIdentity().user?.id`. Omit for anonymous flows. */
  userId?: string;
  /** Platform-specific help-category dropdown options. Hub wrapper
   *  passes `getAppConfig().contact.contactReasons`. Defaults to the
   *  lib's `defaultHelpCategoryOptions`. */
  helpCategoryOptions?: readonly string[];
  /** Reddit click attribution id. Caller resolves from wherever they
   *  stash it (hub: sessionStorage via `getStoredRedditClickId`). When
   *  set, it's spread into the submission payload. */
  rdtCid?: string;
  /** Called after a successful submit so the caller can clear their
   *  attribution storage (hub wrapper calls `clearStoredRedditClickId`).
   *  Fires for BOTH the built-in and custom submit paths. */
  onSubmitSuccess?: () => void;

  prefilledReason?: string;
  prefilledMessage?: string;
  hideFields?: ContactFormHideableField[];
  /** Authoritative pre-fill for any field the caller hides. Merged
   *  into react-hook-form's `defaultValues` AFTER the legacy
   *  `prefilledReason` / `prefilledMessage` props (caller-supplied
   *  wins). REQUIRED when hiding `name` / `email` / `helpCategory` —
   *  those fields are still validated by Zod even when not rendered. */
  defaultValues?: Partial<ContactFormData>;
  /** What the host learns after the form is drawn (who is signed in, a topic the address names): each field takes its
   *  value unless the visitor has changed it. Pass the same object until a value changes. */
  knownValues?: ContactKnownValues;
  /** Optional custom submit handler. When provided, the form bypasses
   *  its own (no /api/contact call, no success message in its place, no
   *  line on why it failed) — the caller owns the entire side-effect chain. Reset + `onSubmitSuccess` still fire
   *  on a successful await.
   *
   *  Receives the schema-validated form payload PLUS the ready
   *  attachments array (empty when `attachmentsEnabled === false` or
   *  the user hasn't picked any). Caller forwards `attachments` to
   *  whichever sink owns the upload (e.g. `actions.submitTicket`'s
   *  `attachments` field for HubSpot Note engagements). */
  onCustomSubmit?: (data: ContactFormData, attachments: ChatAttachment[]) => Promise<void>;
  /** Turn on the attachments bar ("Attach files" button + chip strip) using
   *  the same lib primitives the chat composer uses
   *  (`useChatAttachmentPicker` + `<ChatAttachmentChipStrip>` +
   *  `useChatAttachments`). When `false` (the default), the form
   *  doesn't render the bar AND the attachments array passed to
   *  `onCustomSubmit` is always empty. */
  attachmentsEnabled?: boolean;
  /** Render slot for an EXTRA field at the very top of the form,
   *  ABOVE the name/email row. Use this for ticket surfaces that need
   *  a Subject input — the field is NOT part of `ContactSchema`, so
   *  the caller manages its own state + validation and reads the
   *  value back inside `onCustomSubmit`. */
  extraTopField?: ReactNode;

  /** The form's look. `default` (the default): the contact form, a card with
   *  roomy padding and the buttons on the left, the footer line after them. `card`: a form card for a page of an app, a
   *  6px-radius bordered card on the base background, one `--spacing-system-l`
   *  rhythm between title, fields and actions, and an actions row with an
   *  outlined "Attach files" button, the footer line and the submit button in
   *  the last quarter. `noBorder` / `noPadding` apply to `default` only. */
  layout?: ContactFormLayout;
  /** Default "Hit Us Up"; `''` for a form whose page has said it. */
  title?: string;
  subtitle?: string;
  /** The line beside the button. Default: how fast we answer and that nothing is sold; `''` for none. */
  footerText?: string;
  /** The empty message box's hint. Default "Tell us what you need". */
  messagePlaceholder?: string;
  /** That hint for one topic, by the topic's own words, in place of `messagePlaceholder` while it is picked. */
  messageHints?: Readonly<Record<string, string>>;
  /** What the list of topics is called. Default "Choose your main interest". */
  topicLabel?: string;
  /** A line of its own above the button: what to leave out of a message, with its links. Omitted: no line. */
  submitNote?: ReactNode;
  /** Inside another box: no frame of its own, and fields closer together. */
  noBorder?: boolean;
  noPadding?: boolean;
  buttonVariant?: ButtonProps['variant'];
  buttonClassName?: string;
  /** Submit-button label. Default "Send message". Override for ticket surfaces (e.g. "Open ticket"). */
  submitLabel?: string;
  /** Once sent, the message that takes the form's place says what happens next, in one line. Default: when we usually
   *  answer. Not shown with `onCustomSubmit`: that caller shows its own result. */
  successText?: string;
  /** The button under it: where the visitor may go from here. Omitted: no button. */
  successAction?: { label: string; href: string };
  /** What says the message arrived, in place of "Thanks, we got your message." */
  submitSuccessLabel?: string;
  /** Also say it in a toast, with this after it ("Redirecting you to…"). Omitted: no toast, the message in the form's
   *  place says it. */
  successToastMessage?: string;
  /** Open this page shortly after the message is sent. Omitted: the visitor stays, with the message in the form's place. */
  successRedirectUrl?: string;
  /** Form rescue (a half-filled form is saved so the team can follow up): the
   *  form's definition (`RESCUE_FORMS.contact`, or the host's own
   *  `defineRescueForm`). OPT-IN: omitted or `null` saves nothing, so a host that
   *  has not chosen rescue never starts storing what visitors type. */
  rescue?: FormRescueDefinition | null;
}

const NO_HIDDEN_FIELDS: ContactFormHideableField[] = [];

/** The rows' distance: room for a field's line of error is always in it. */
const ROWS_CLASS = {
  page: 'gap-[var(--spacing-system-xlf)]',
  inside: 'gap-[var(--spacing-system-lf)]',
  card: 'gap-[var(--spacing-system-l)]',
} as const;
const CARD_BOX_CLASS = 'rounded-md border border-ods-border bg-ods-bg-base p-[var(--spacing-system-l)]';
/** The form and the message that takes its place share one cell, so the card is one height whichever shows. */
const CELL_CLASS = 'col-start-1 row-start-1 min-w-0';

export function ContactForm({
  userId,
  helpCategoryOptions = defaultHelpCategoryOptions,
  rdtCid,
  onSubmitSuccess,
  prefilledReason,
  prefilledMessage,
  hideFields = NO_HIDDEN_FIELDS,
  defaultValues,
  knownValues,
  onCustomSubmit,
  extraTopField,
  attachmentsEnabled = false,
  layout = 'default',
  title = 'Hit Us Up',
  subtitle,
  footerText = 'We typically respond within 24 hours. We respect your privacy: no spam, ever.',
  messagePlaceholder = 'Tell us what you need',
  messageHints,
  topicLabel = 'Choose your main interest',
  submitNote,
  noBorder = false,
  noPadding = false,
  buttonVariant = 'accent',
  buttonClassName = '',
  submitLabel = 'Send message',
  successText = 'We usually answer within 24 hours on working days.',
  successAction,
  submitSuccessLabel,
  successToastMessage,
  successRedirectUrl,
  rescue = null,
}: ContactFormProps = {}) {
  const state = useContactForm({
    userId,
    rdtCid,
    onSubmitSuccess,
    // The caller's own values win over the `prefilled*` ones: they are the authoritative seed for hidden fields.
    defaultValues: {
      ...(prefilledReason && { helpCategory: prefilledReason }),
      ...(prefilledMessage && { message: prefilledMessage }),
      ...defaultValues,
    },
    knownValues,
    hideFields,
    onCustomSubmit,
    attachmentsEnabled,
    successToastMessage,
    successRedirectUrl,
    rescue,
  });
  const { sent } = state;
  const card = layout === 'card';
  const rows = ROWS_CLASS[card ? 'card' : noBorder || noPadding ? 'inside' : 'page'];
  const box = card
    ? CARD_BOX_CLASS
    : cn(
        !noBorder && 'rounded-lg border border-ods-border bg-ods-card',
        !noPadding && 'p-[var(--spacing-system-lf)] content-md:p-[var(--spacing-system-xlf)]',
      );
  return (
    <div className={cn('grid h-full', box)}>
      <div className={cn(CELL_CLASS, 'flex flex-col', rows, sent && 'invisible')} inert={sent}>
        {(title || subtitle) && (
          <div className="flex flex-col gap-[var(--spacing-system-m)]">
            {title && <h2 className={SECTION_HEADING_CLASS}>{accentSentenceMarks(title)}</h2>}
            {subtitle && <p className="text-ods-text-primary text-h4">{subtitle}</p>}
          </div>
        )}
        {/* The form's own words say what is wrong, never the browser's bubble. */}
        <Form noValidate onSubmit={state.submit} className={cn('flex flex-grow flex-col', rows)}>
          {/* Invisible honeypot — real users never fill it; bots that fill every field trip it. */}
          <HoneypotField {...state.honeypotInputProps} />
          {extraTopField}
          <ContactFormFields
            form={state.form}
            hideFields={hideFields}
            helpCategoryOptions={helpCategoryOptions}
            messagePlaceholder={messagePlaceholder}
            messageHints={messageHints}
            topicLabel={topicLabel}
            pairClass={cn('grid grid-cols-1 content-md:grid-cols-2 content-md:gap-x-[var(--spacing-system-mf)]', rows)}
          />
          <ContactFormActions
            state={state}
            layout={layout}
            attachmentsEnabled={attachmentsEnabled}
            showsFailure={!onCustomSubmit}
            submitNote={submitNote}
            footerText={footerText}
            submitLabel={submitLabel}
            buttonVariant={buttonVariant}
            buttonClassName={buttonClassName}
          />
        </Form>
      </div>
      {sent && (
        <div className={CELL_CLASS}>
          <ContactFormSuccess title={submitSuccessLabel} text={successText} action={successAction} />
        </div>
      )}
    </div>
  );
}
