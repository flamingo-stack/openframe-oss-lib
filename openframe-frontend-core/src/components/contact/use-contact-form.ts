'use client';

import { zodResolver } from '@hookform/resolvers/zod';
import { useMemo, useState } from 'react';
import { useForm } from 'react-hook-form';
import type { ChatAttachment } from '../../chat-protocol/attachment';
import { useRequiredEndpointsRuntime } from '../../contexts/endpoints-runtime-context';
import { contactSentToast, postContactMessage, useRedirectOnceSent } from '../../hooks/use-contact-submission';
import { useHumanitySignals } from '../../hooks/use-humanity-signals';
import { useRescuedForm } from '../../hooks/use-rescued-form';
import { useToast } from '../../hooks/use-toast';
import { type ContactFormData, ContactSchema } from '../../schemas/contact-schema';
import type { FormRescueDefinition } from '../../utils/form-rescue';
import { useChatAttachments } from '../chat/hooks/use-chat-attachments';
import type { ContactFormHideableField } from './contact-form-fields';
import { type ContactKnownValues, useKnownValues } from './use-known-values';

const FIELDS = ['name', 'email', 'companySize', 'referralSource', 'helpCategory', 'message'] as const;

export interface UseContactFormOptions {
  userId?: string;
  rdtCid?: string;
  onSubmitSuccess?: () => void;
  defaultValues: Partial<ContactFormData>;
  knownValues?: ContactKnownValues;
  hideFields: readonly ContactFormHideableField[];
  onCustomSubmit?: (data: ContactFormData, attachments: ChatAttachment[]) => Promise<void>;
  attachmentsEnabled: boolean;
  successToastMessage?: string;
  successRedirectUrl?: string;
  rescue: FormRescueDefinition | null;
}

/**
 * What `<ContactForm>` does, without how it looks: the validated form, its attachments, form rescue, the invisible bot
 * signals, and one submit that ends as `sent` or with `failure` to show. A host's own submit (`onCustomSubmit`) shows
 * its result itself, so it never ends as either.
 */
export function useContactForm({
  userId,
  rdtCid,
  onSubmitSuccess,
  defaultValues,
  knownValues,
  hideFields,
  onCustomSubmit,
  attachmentsEnabled,
  successToastMessage,
  successRedirectUrl,
  rescue: rescueForm,
}: UseContactFormOptions) {
  // The endpoint comes from the host (the hub's own path, or an embedder's proxied one).
  const { contactUrl } = useRequiredEndpointsRuntime();
  const attachments = useChatAttachments();
  const { honeypotInputProps, getSignals, resetSignals } = useHumanitySignals();
  const [submitting, setSubmitting] = useState(false);
  const [sent, setSent] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const form = useForm<ContactFormData>({ resolver: zodResolver(ContactSchema), defaultValues });
  // A hidden field is part of the form all the same: its default value is checked and sent.
  for (const field of hideFields) form.register(field);
  const visitorForm = useKnownValues(form, knownValues, defaultValues);
  const { toast } = useToast();
  useRedirectOnceSent(sent, successRedirectUrl);

  // Form rescue: only the fields the visitor can see are tracked, so a hidden
  // prefilled value (a signed-in email, a fixed category) is never sent.
  const visibleFields = useMemo(() => FIELDS.filter(field => !hideFields.includes(field)), [hideFields]);
  const rescue = useRescuedForm(visitorForm, { rescue: rescueForm, fields: visibleFields, getSignals });

  const waiting = attachmentsEnabled && attachments.hasInflightUploads;

  const send = async (data: ContactFormData) => {
    if (submitting || waiting) return;
    setFailure(null);
    setSubmitting(true);
    try {
      const payload = { ...data, ...(rdtCid && { rdt_cid: rdtCid }), ...getSignals(), ...rescue.submitFields() };
      if (onCustomSubmit) await onCustomSubmit(payload, attachmentsEnabled ? attachments.readyAttachments : []);
      else await postContactMessage(contactUrl, payload, userId);
    } catch (error) {
      // What the visitor typed stays. A host's own submit has already said what went wrong.
      if (!onCustomSubmit) setFailure(error instanceof Error ? error.message : String(error));
      return;
    } finally {
      setSubmitting(false);
    }
    rescue.complete();
    onSubmitSuccess?.();
    form.reset();
    resetSignals();
    if (attachmentsEnabled) attachments.clear();
    if (onCustomSubmit) return;
    setSent(true);
    if (successToastMessage) toast(contactSentToast(successToastMessage));
  };

  const submit = form.handleSubmit(send, invalid => {
    // An error on a HIDDEN field shows nowhere, so the button would just look dead: say which default is wrong.
    const hidden = Object.keys(invalid).filter(name => hideFields.includes(name as ContactFormHideableField));
    if (hidden.length > 0) console.warn('[ContactForm] hidden fields without a valid default value:', hidden);
  });

  return { form, attachments, honeypotInputProps, submit, submitting, waiting, sent, failure };
}

export type ContactFormState = ReturnType<typeof useContactForm>;
