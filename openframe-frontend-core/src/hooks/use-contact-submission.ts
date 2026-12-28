import { useState, useCallback, useEffect } from 'react';
import { executeNavigationImperative } from '../components/chat/utils/execute-navigation';
import { isRelativeHref } from '../components/chat/utils/new-tab-rel';
import { useChatRuntime } from '../contexts/chat-runtime-context';
import { useRequiredEndpointsRuntime } from '../contexts/endpoints-runtime-context';
import { apiErrorMessage } from '../utils/common';
import { contentFetch } from '../utils/embed-content-fetch';
import { useToast } from './use-toast';

interface ContactSubmissionOptions {
  userId?: string;
  successRedirectUrl?: string;
  successToastMessage?: string;
  onSuccess?: () => void;
}

/**
 * Mirrors the API contract at POST /api/contact (see `ContactBaseSchema` in
 * the consuming app). Keep optional fields aligned with the Zod schema —
 * anything missing here OR there will be silently dropped on submission.
 *
 * Tracking fields (rdt_cid, utm_*, referrer_url) are forwarded as-is and
 * persisted by the API; they don't need to be declared on the form, but
 * the index signature below preserves any extra keys callers spread in.
 */
export interface ContactMessage {
  name: string;
  email: string;
  helpCategory: string;
  message: string;
  linkedin_url?: string;
  companySize?: string;
  referralSource?: string;
  rdt_cid?: string;
  // Permissive index signature — tracking metadata, A/B variants, and
  // future per-form fields flow through unchanged. The API decides what
  // to keep via its Zod schema.
  [key: string]: unknown;
}

/** What a visitor is told when their message did not reach us and the server gave no reason of its own. */
const NOT_SENT = 'We could not send your message. Please try again.';
const NO_CONNECTION = 'We could not send your message. Check your connection and try again.';

/**
 * THE request that sends a contact message. Resolves once it is delivered; else throws with what to tell the visitor.
 * The body is read ONLY on failure: nothing consumes the success payload, and parsing it meant a 2xx with an empty
 * body read as a failure for a message that was delivered.
 */
export async function postContactMessage(contactUrl: string, formData: ContactMessage, userId?: string) {
  let response: Response;
  try {
    response = await contentFetch(contactUrl, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ ...formData, user_id: userId }),
    });
  } catch {
    throw new Error(NO_CONNECTION);
  }
  if (!response.ok) {
    const failure: unknown = await response.json().catch(() => null);
    throw new Error(apiErrorMessage(failure, NOT_SENT));
  }
}

/** The toast that says a contact message was sent, with the host's own words after it. */
export function contactSentToast(more?: string) {
  return {
    title: 'Message sent!',
    description: more
      ? `Thank you! Your message has been sent. ${more}`
      : 'Thank you! Your message has been sent successfully.',
    variant: 'success' as const,
  };
}

/** Time to read that the message was sent, before the page changes. */
const REDIRECT_DELAY_MS = 1500;

/** Opens `href` shortly after `sent` turns true. No `href`: the visitor stays. */
export function useRedirectOnceSent(sent: boolean, href?: string) {
  const runtime = useChatRuntime();
  useEffect(() => {
    if (!sent || !href) return undefined;
    // A relative address is the host's own page (`hostRoute`): it replaces this page in every mode, an embedded form's
    // included. An absolute one follows the navigation rule.
    const timer = setTimeout(
      () => executeNavigationImperative({ runtime, href, openIn: 'same-tab', hostRoute: isRelativeHref(href) }),
      REDIRECT_DELAY_MS,
    );
    return () => clearTimeout(timer);
  }, [sent, href, runtime]);
}

/**
 * useContactSubmission
 * --------------------
 * Provides a helper for submitting contact form data to `/api/contact`.
 * Handles loading state, success detection, toast notifications, and redirect (`<ContactForm>` shows its result in
 * place, and does either only when its host asks: `useContactForm`).
 * Follows the same pattern as useWaitlistRegistration for consistency.
 */
export function useContactSubmission(options: ContactSubmissionOptions = {}) {
  const { userId, successRedirectUrl, successToastMessage, onSuccess } = options;
  const { toast } = useToast();
  // Endpoint URL injected via context — hub provides hub default, embedded
  // app provides its proxied path. Throws if no provider is mounted.
  const { contactUrl } = useRequiredEndpointsRuntime();
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [isSuccess, setIsSuccess] = useState(false);

  const submit = useCallback(
    async (formData: ContactMessage) => {
      if (isSubmitting) return;

      setIsSubmitting(true);

      try {
        await postContactMessage(contactUrl, formData, userId);

        setIsSuccess(true);
        toast(contactSentToast(successToastMessage));
      } catch (error) {
        const message = error instanceof Error ? error.message : 'Something went wrong. Please try again.';
        toast({
          title: 'Failed to send message',
          description: message,
          variant: 'destructive',
        });
        throw error; // allow caller to handle if needed
      } finally {
        setIsSubmitting(false);
      }
    },
    [isSubmitting, toast, userId, successToastMessage, contactUrl],
  );

  useRedirectOnceSent(isSuccess, successRedirectUrl);

  // Call onSuccess callback if provided
  useEffect(() => {
    if (isSuccess && onSuccess) {
      onSuccess();
    }
  }, [isSuccess, onSuccess]);

  return { submit, isSubmitting, isSuccess, setIsSuccess } as const;
}
