'use client';

/**
 * `<ContactForm />` — the canonical contact form used by every public
 * surface (TMCG join, case-study pitch, generic /contact, Help Center
 * ticket creation, etc.).
 *
 * Self-contained inside the lib — host-specific values (user id for
 * tracking, platform-specific contact reasons, reddit-click attribution
 * id) flow IN via props. The hub passes them via a thin
 * `<ContactForm>` wrapper that resolves them from `useAuth` /
 * `getAppConfig` / `getStoredRedditClickId`. Other embedders pass
 * whatever they have (or omit).
 *
 * Field-hide + custom-submit + extra-top-field knobs let one form
 * serve both contact and ticket-creation flows without forking:
 *   - Contact page: rendered with all fields visible, built-in submit
 *     flow to `/api/contact` via `useContactSubmission`.
 *   - Ticket page: hides name/email/companySize/referralSource/
 *     helpCategory; supplies `extraTopField` (a Subject input) +
 *     `onCustomSubmit` wired to `useTicketActions.submitTicket`.
 */

import { zodResolver } from '@hookform/resolvers/zod';
import { useMemo, useState, type ReactNode } from 'react';
import { useForm, Controller } from 'react-hook-form';
import type { ChatAttachment } from '../../chat-protocol/attachment';
import { useContactSubmission } from '../../hooks/use-contact-submission';
import { useHumanitySignals } from '../../hooks/use-humanity-signals';
import { useRescuedForm } from '../../hooks/use-rescued-form';
import {
  ContactSchema,
  type ContactFormData,
  companySizeOptions,
  referralSourceOptions,
  defaultHelpCategoryOptions,
} from '../../schemas/contact-schema';
import type { FormRescueDefinition } from '../../utils/form-rescue';
import { HUBSPOT_DO_NOT_COLLECT_FORM_PROPS } from '../../utils/hubspot-collected-forms';
import { ChatAttachmentAddButton, ChatAttachmentChipStrip, useChatAttachmentPicker } from '../chat/chat-attachment-bar';
import { useChatAttachments } from '../chat/hooks/use-chat-attachments';
import { PlusCircleIcon } from '../icons-v2-generated/signs-and-symbols/plus-circle-icon';
import { accentSentenceMarks, SECTION_HEADING_CLASS } from '../layout/page-heading';
import {
  Button,
  type ButtonProps,
  Input,
  Textarea,
  Select,
  SelectTrigger,
  SelectValue,
  SelectContent,
  SelectItem,
  Label,
} from '../ui';
import { HoneypotField } from '../ui/honeypot-field';
import { RequiredMark } from '../ui/required-mark';

/**
 * Fields the caller can suppress. Six values — every primary form
 * field plus `name` and `email` (newly hideable so ticket-creation
 * surfaces can hide them; they still need to validate, so the caller
 * MUST supply pre-filled values via `defaultValues` when hiding them).
 */
export type ContactFormHideableField = 'name' | 'email' | 'companySize' | 'referralSource' | 'helpCategory' | 'message';

export interface ContactFormProps {
  /** Host-side user id passed to `useContactSubmission` for attribution.
   *  Hub wrapper passes `useAuth().user?.id`; lib's Help Center surface
   *  passes `useChatIdentity().user?.id`. Omit for anon flows. */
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
  /** Optional custom submit handler. When provided, the form bypasses
   *  the built-in `useContactSubmission` flow (no /api/contact call,
   *  no success-redirect, no built-in toast) — the caller owns the
   *  entire side-effect chain. Reset + `onSubmitSuccess` still fire
   *  on a successful await.
   *
   *  Receives the schema-validated form payload PLUS the ready
   *  attachments array (empty when `attachmentsEnabled === false` or
   *  the user hasn't picked any). Caller forwards `attachments` to
   *  whichever sink owns the upload (e.g. `actions.submitTicket`'s
   *  `attachments` field for HubSpot Note engagements). */
  onCustomSubmit?: (data: ContactFormData, attachments: ChatAttachment[]) => Promise<void>;
  /** Turn on the attachments bar (file `+` button + chip strip) using
   *  the same lib primitives the chat composer uses
   *  (`<ChatAttachmentAddButton>` + `<ChatAttachmentChipStrip>` +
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

  /** The form's look. `default` (the default): the marketing contact form
   *  (large rounded border, roomy padding, small labels, the attach row under
   *  the message). `card`: the app's form card (Figma Help Center, Support
   *  Tickets): a 6px-radius bordered card on the base background, one
   *  `--spacing-system-l` rhythm between title, fields and actions, body-size
   *  labels, and an actions row with an outlined "Attach files" button, the
   *  footer line and the submit button in the last quarter. `noBorder` /
   *  `noPadding` apply to `default` only. */
  layout?: 'default' | 'card';
  title?: string;
  subtitle?: string;
  footerText?: string;
  /** The empty message box's hint. Defaults to the open-source question the
   *  MSP sites ask; a site with another subject states its own. */
  messagePlaceholder?: string;
  /** A line of its own above the footer row (the footer text and the submit
   *  button): what to leave out of a message, with its links. Omitted: no line. */
  submitNote?: ReactNode;
  noBorder?: boolean;
  noPadding?: boolean;
  buttonVariant?: ButtonProps['variant'];
  buttonClassName?: string;
  /** Submit-button label. Defaults to "Send Message". Override for
   *  ticket surfaces (e.g. "Open ticket"). */
  submitLabel?: string;
  /** Success-state submit-button label (shown briefly after submit on
   *  the built-in flow). Defaults to "Message Sent!". Has no effect
   *  when `onCustomSubmit` is provided — the caller owns success UX. */
  submitSuccessLabel?: string;
  successRedirectUrl?: string;
  successToastMessage?: string;
  /** Form rescue (a half-filled form is saved so the team can follow up): the
   *  form's definition (`RESCUE_FORMS.contact`, or the host's own
   *  `defineRescueForm`). OPT-IN: omitted or `null` saves nothing, so a host that
   *  has not chosen rescue never starts storing what visitors type. */
  rescue?: FormRescueDefinition | null;
}

export function ContactForm({
  userId,
  helpCategoryOptions = defaultHelpCategoryOptions,
  rdtCid,
  onSubmitSuccess,
  prefilledReason,
  prefilledMessage,
  hideFields = [],
  defaultValues: defaultValuesProp,
  onCustomSubmit,
  extraTopField,
  attachmentsEnabled = false,
  layout = 'default',
  title = 'Hit Us Up',
  subtitle,
  footerText = 'We typically respond within 24 hours. We respect your privacy – no spam, ever.',
  messagePlaceholder = 'Share your current challenges or questions about open-source alternatives...',
  submitNote,
  noBorder = false,
  noPadding = false,
  buttonVariant = 'accent',
  buttonClassName = '',
  submitLabel = 'Send Message',
  submitSuccessLabel = 'Message Sent!',
  successRedirectUrl = '/blog#community',
  successToastMessage = 'Redirecting you to join our community...',
  rescue: rescueForm = null,
}: ContactFormProps = {}) {
  // Attachments staging — same hook the chat composer + ticket
  // detail-drawer composer use. Files upload to Supabase as soon as
  // the user picks them; `readyAttachments` is the wire-shape array
  // ready for the next submit. `hasInflightUploads` disables Send
  // until every upload settles.
  const attachments = useChatAttachments();
  // Built-in contact-API flow. Hook is called unconditionally (rules
  // of hooks); we just don't dispatch its `submit` when the caller
  // passes `onCustomSubmit`. The hook owns its own toast + redirect
  // chain so bypassing it cleanly hands all side-effects to the caller.
  const builtInSubmission = useContactSubmission({
    userId,
    successRedirectUrl,
    successToastMessage,
  });
  // Independent in-flight tracker for the custom path — we can't reuse
  // `builtInSubmission.isSubmitting` because that hook never sees a
  // request when `onCustomSubmit` is active.
  const [customSubmitting, setCustomSubmitting] = useState(false);

  // Invisible bot-protection signals (honeypot + timing). Spread into the
  // submit payload for BOTH the built-in and custom paths; reset on success.
  const { honeypotInputProps, getSignals, resetSignals } = useHumanitySignals();

  const isSubmitting = onCustomSubmit ? customSubmitting : builtInSubmission.isSubmitting;
  // The card layout's labelled "Attach files" button picks files the same way
  // the default layout's `+` does (`ChatAttachmentAddButton` uses this hook too).
  const picker = useChatAttachmentPicker({
    attachmentsCount: attachments.attachments.length,
    onAddFiles: attachments.addFiles,
    disabled: isSubmitting,
  });
  // `isSuccess` only ever fires on the built-in path; custom callers
  // own their own UX (no "Message Sent!" button-label flicker).
  const isSuccess = onCustomSubmit ? false : builtInSubmission.isSuccess;

  const form = useForm<ContactFormData>({
    resolver: zodResolver(ContactSchema),
    defaultValues: {
      ...(prefilledReason && { helpCategory: prefilledReason }),
      ...(prefilledMessage && { message: prefilledMessage }),
      // Caller-supplied defaults win over the legacy `prefilled*` props
      // (they're the authoritative seed for hidden fields).
      ...defaultValuesProp,
    },
  });
  const {
    register,
    handleSubmit,
    control,
    formState: { errors },
    reset,
  } = form;

  // Form rescue: only the fields the visitor can see are tracked, so a hidden
  // prefilled value (a signed-in email, a fixed category) is never sent.
  const rescueFieldNames = useMemo(
    () =>
      (['name', 'email', 'companySize', 'referralSource', 'helpCategory', 'message'] as const).filter(
        field => !hideFields.includes(field),
      ),
    [hideFields],
  );
  const rescue = useRescuedForm(form, { rescue: rescueForm, fields: rescueFieldNames, getSignals });

  const handleFormSubmit = async (data: ContactFormData) => {
    if (isSubmitting) return;
    if (attachmentsEnabled && attachments.hasInflightUploads) return;
    try {
      const payload = { ...data, ...(rdtCid && { rdt_cid: rdtCid }), ...getSignals(), ...rescue.submitFields() };
      const readyAttachments = attachmentsEnabled ? attachments.readyAttachments : [];
      if (onCustomSubmit) {
        setCustomSubmitting(true);
        try {
          await onCustomSubmit(payload, readyAttachments);
        } finally {
          setCustomSubmitting(false);
        }
      } else {
        await builtInSubmission.submit(payload);
      }
      rescue.complete();
      onSubmitSuccess?.();
      reset();
      resetSignals();
      if (attachmentsEnabled) attachments.clear();
    } catch {
      // Error toast is owned by the active flow:
      //  - built-in: `useContactSubmission` toasts inside `submit()`.
      //  - custom:   the caller toasts inside `onCustomSubmit`.
      // Either way we swallow here so a thrown error doesn't crash the
      // form tree (react-hook-form's onSubmit handler rejects upward).
    }
  };

  const showName = !hideFields.includes('name');
  const showEmail = !hideFields.includes('email');
  const showNameEmailRow = showName || showEmail;
  const showCompanySize = !hideFields.includes('companySize');
  const showReferralSource = !hideFields.includes('referralSource');
  const showHelpCategory = !hideFields.includes('helpCategory');
  const showMessage = !hideFields.includes('message');

  // `default` strings are the marketing form's, byte-for-byte; `card` is the
  // app's form card (see the `layout` prop).
  const card = layout === 'card';
  const containerClass = card
    ? 'flex h-full flex-col gap-[var(--spacing-system-l)] rounded-md border border-ods-border bg-ods-bg-base px-[var(--spacing-system-l)] pb-[var(--spacing-system-l)]'
    : `flex h-full flex-col ${!noBorder ? 'rounded-2xl border border-ods-border content-md:rounded-3xl' : ''} ${!noPadding ? 'p-6 content-md:p-8 content-lg:p-10' : ''}`;
  const pairRowClass = card
    ? 'grid grid-cols-1 gap-[var(--spacing-system-l)] content-md:grid-cols-2'
    : 'grid grid-cols-1 gap-4 content-md:grid-cols-2 content-md:gap-6';
  const fieldClass = card ? 'flex flex-col gap-[var(--spacing-system-xxs)]' : 'flex flex-col';
  const labelVariant = card ? 'large' : undefined;

  return (
    <div className={containerClass}>
      {(title || subtitle) && (
        <div className={card ? 'pt-[var(--spacing-system-l)]' : 'mb-6 content-md:mb-8'}>
          {title && (
            <h2 className={card ? SECTION_HEADING_CLASS : `${SECTION_HEADING_CLASS} mb-3 content-md:mb-4`}>
              {accentSentenceMarks(title)}
            </h2>
          )}
          {subtitle && <p className="text-ods-text-primary text-h4">{subtitle}</p>}
        </div>
      )}

      <form
        onSubmit={handleSubmit(handleFormSubmit, validationErrors => {
          // When validation fails on a HIDDEN field (e.g. ticket form
          // hides name/email/helpCategory and seeds them via
          // `defaultValues`), there's no visible error UI for the user
          // — the submit button just appears dead. Log so the broken
          // defaultValues wiring is at least discoverable in DevTools.
          console.warn(
            '[ContactForm] submit blocked by validation:',
            Object.fromEntries(Object.entries(validationErrors).map(([k, v]) => [k, v?.message ?? v])),
          );
        })}
        className={
          card
            ? 'flex flex-grow flex-col gap-[var(--spacing-system-l)]'
            : 'flex flex-grow flex-col space-y-4 content-md:space-y-6'
        }
        {...HUBSPOT_DO_NOT_COLLECT_FORM_PROPS}
      >
        {/* Hidden inputs for fields that are required by `ContactSchema`
            but suppressed from the visible UI via `hideFields`. Without
            these, `register('name')` never runs, react-hook-form skips
            the field at submit time, and Zod's required-string check
            fails silently — the user clicks Submit and NOTHING visible
            happens (no error, no network call). The caller-supplied
            `defaultValues` seed the values; the hidden inputs just tell
            RHF to include them in the submit payload. */}
        {!showName && <input type="hidden" {...register('name')} />}
        {!showEmail && <input type="hidden" {...register('email')} />}
        {!showHelpCategory && <input type="hidden" {...register('helpCategory')} />}
        {!showMessage && <input type="hidden" {...register('message')} />}

        {/* Invisible honeypot — real users never fill it; bots that fill every field trip it. */}
        <HoneypotField {...honeypotInputProps} />

        {/* Extra top field (e.g. Subject for ticket forms). Rendered
            outside the schema-driven layout so the caller fully owns
            label / placeholder / state. */}
        {extraTopField}

        {showNameEmailRow && (
          <div className={pairRowClass}>
            {showName && (
              <div className={fieldClass}>
                <Label variant={labelVariant} htmlFor="name">
                  Your Name
                  <RequiredMark />
                </Label>
                <Input
                  id="name"
                  type="text"
                  {...register('name')}
                  placeholder="Jane Doe"
                  aria-invalid={!!errors.name}
                  aria-required
                  aria-describedby="name-error"
                  className="h-12 border-ods-border bg-ods-card px-3 text-ods-text-primary placeholder-ods-text-secondary"
                />
                {errors.name && (
                  <span id="name-error" className="mt-1 text-ods-error text-h6">
                    {errors.name.message}
                  </span>
                )}
              </div>
            )}
            {showEmail && (
              <div className={fieldClass}>
                <Label variant={labelVariant} htmlFor="email">
                  Email
                  <RequiredMark />
                </Label>
                <Input
                  id="email"
                  type="email"
                  {...register('email')}
                  placeholder="jane@company.com"
                  aria-invalid={!!errors.email}
                  aria-required
                  aria-describedby="email-error"
                  className="h-12 border-ods-border bg-ods-card px-3 text-ods-text-primary placeholder-ods-text-secondary"
                />
                {errors.email && (
                  <span id="email-error" className="mt-1 text-ods-error text-h6">
                    {errors.email.message}
                  </span>
                )}
              </div>
            )}
          </div>
        )}

        {(showCompanySize || showReferralSource) && (
          <div className={pairRowClass}>
            {showCompanySize && (
              <div className={fieldClass}>
                <Label variant={labelVariant} htmlFor="companySize">
                  Company Size
                </Label>
                <Controller
                  control={control}
                  name="companySize"
                  render={({ field }) => (
                    <Select onValueChange={field.onChange} value={field.value ?? ''}>
                      <SelectTrigger
                        id="companySize"
                        aria-label="Company Size"
                        className="h-12 border-ods-border bg-ods-card px-3 text-ods-text-primary"
                      >
                        <SelectValue placeholder="Select company size" />
                      </SelectTrigger>
                      <SelectContent>
                        {companySizeOptions.map(opt => (
                          <SelectItem key={opt} value={opt}>
                            {opt}
                          </SelectItem>
                        ))}
                      </SelectContent>
                    </Select>
                  )}
                />
                {errors.companySize && (
                  <span id="companySize-error" className="mt-1 text-ods-error text-h6">
                    {errors.companySize.message}
                  </span>
                )}
              </div>
            )}
            {showReferralSource && (
              <div className={fieldClass}>
                <Label variant={labelVariant} htmlFor="referralSource">
                  How did you hear about us?
                </Label>
                <Controller
                  control={control}
                  name="referralSource"
                  render={({ field }) => (
                    <Select onValueChange={field.onChange} value={field.value ?? ''}>
                      <SelectTrigger
                        id="referralSource"
                        aria-label="Referral Source"
                        className="h-12 border-ods-border bg-ods-card px-3 text-ods-text-primary"
                      >
                        <SelectValue placeholder="Select an option" />
                      </SelectTrigger>
                      <SelectContent>
                        {referralSourceOptions.map(opt => (
                          <SelectItem key={opt} value={opt}>
                            {opt}
                          </SelectItem>
                        ))}
                      </SelectContent>
                    </Select>
                  )}
                />
                {errors.referralSource && (
                  <span id="referralSource-error" className="mt-1 text-ods-error text-h6">
                    {errors.referralSource.message}
                  </span>
                )}
              </div>
            )}
          </div>
        )}

        {showHelpCategory && (
          <div className={fieldClass}>
            <Label variant={labelVariant} htmlFor="helpCategory">
              Choose your main interest
              <RequiredMark />
            </Label>
            <Controller
              control={control}
              name="helpCategory"
              render={({ field }) => (
                <Select onValueChange={field.onChange} value={field.value ?? ''}>
                  <SelectTrigger
                    id="helpCategory"
                    aria-label="Help Category"
                    aria-required
                    className="h-12 border-ods-border bg-ods-card px-3 text-ods-text-primary"
                  >
                    <SelectValue placeholder="Choose your main interest" />
                  </SelectTrigger>
                  <SelectContent>
                    {helpCategoryOptions.map(opt => (
                      <SelectItem key={opt} value={opt}>
                        {opt}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              )}
            />
            {errors.helpCategory && (
              <span id="helpCategory-error" className="mt-1 text-ods-error text-h6">
                {errors.helpCategory.message}
              </span>
            )}
          </div>
        )}

        {showMessage && (
          <div className={card ? `flex-grow ${fieldClass}` : 'flex flex-grow flex-col'}>
            <Label variant={labelVariant} htmlFor="message">
              Your Message
              <RequiredMark />
            </Label>
            <Textarea
              id="message"
              {...register('message')}
              placeholder={messagePlaceholder}
              aria-invalid={!!errors.message}
              aria-required
              aria-describedby="message-error"
              className="h-full flex-grow border-ods-border bg-ods-card text-ods-text-primary placeholder-ods-text-secondary"
            />
            {errors.message && (
              <span id="message-error" className="mt-1 text-ods-error text-h6">
                {errors.message.message}
              </span>
            )}
          </div>
        )}

        {/* Attachments — only renders when `attachmentsEnabled` is on.
            Uses the SAME chip strip + add button + staging hook the
            chat composer and ticket-drawer composer use, so the visual
            chip styling + upload-progress UX are identical everywhere
            attachments appear. */}
        {card ? (
          <>
            {/* Card: the chips (none, no row) above one actions row — "Attach files"
                · the footer line · submit in the last quarter on a wide card
                (Figma's `auto 1fr 1fr 1fr`); on a medium card the footer line
                sits above Attach (left) and submit (right); narrow, stacked. */}
            {attachmentsEnabled && (
              <ChatAttachmentChipStrip
                attachments={attachments.attachments}
                onRemove={attachments.removeAttachment}
                disabled={isSubmitting}
              />
            )}
            {submitNote && <p className="text-ods-text-secondary text-h6">{submitNote}</p>}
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
              <Button
                type="submit"
                loading={isSubmitting}
                disabled={isSubmitting || isSuccess || (attachmentsEnabled && attachments.hasInflightUploads)}
                variant={buttonVariant}
                className={`w-full content-md:ml-auto content-md:w-auto content-lg:col-start-4 content-lg:ml-0 content-lg:w-full ${buttonClassName}`}
              >
                {isSuccess ? submitSuccessLabel : submitLabel}
              </Button>
            </div>
          </>
        ) : (
          <>
            {attachmentsEnabled && (
              <div className="flex flex-col gap-2">
                <ChatAttachmentChipStrip
                  attachments={attachments.attachments}
                  onRemove={attachments.removeAttachment}
                  disabled={isSubmitting}
                />
                <div className="flex items-center gap-2">
                  <ChatAttachmentAddButton
                    attachmentsEnabled
                    attachmentsCount={attachments.attachments.length}
                    onAddFiles={attachments.addFiles}
                    disabled={isSubmitting}
                  />
                  <span className="text-ods-text-secondary text-h6">Attach files (optional)</span>
                </div>
              </div>
            )}

            {submitNote && <p className="text-ods-text-secondary text-h6">{submitNote}</p>}

            <div className="mt-auto flex w-full flex-col items-center justify-end gap-4 pt-2 content-md:flex-row content-md:gap-6">
              {footerText && (
                <p className="text-center text-ods-text-secondary text-h6 content-md:text-left">{footerText}</p>
              )}
              <Button
                type="submit"
                loading={isSubmitting}
                disabled={isSubmitting || isSuccess || (attachmentsEnabled && attachments.hasInflightUploads)}
                variant={buttonVariant}
                className={`w-full content-md:w-auto ${buttonClassName}`}
              >
                {isSuccess ? submitSuccessLabel : submitLabel}
              </Button>
            </div>
          </>
        )}
      </form>
    </div>
  );
}
