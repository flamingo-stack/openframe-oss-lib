'use client';

import { useEffect, useMemo, useRef } from 'react';
import type { UseFormReturn, UseFormWatch } from 'react-hook-form';
import type { ContactFormData } from '../../schemas/contact-schema';

/** Every field of the form, in the order it is drawn. */
export const CONTACT_FIELDS = ['name', 'email', 'companySize', 'referralSource', 'helpCategory', 'message'] as const;

/**
 * Keeps the form at its `defaultValues` when one arrives after the form is drawn (a signed-in reader's name and email):
 * react-hook-form itself reads them once. What the visitor changed on this visit is never touched; a draft restored from
 * an earlier one gives way.
 *
 * Returns the form for `useRescuedForm`, whose `watch` leaves these fills out: a default is not the visitor's edit, so
 * someone who only opens the page is not saved as an unfinished form.
 */
export function useLateDefaults(
  form: Pick<UseFormReturn<ContactFormData>, 'watch' | 'getValues' | 'setValue' | 'resetField'>,
  defaultValues: Partial<ContactFormData>,
) {
  const { watch, getValues, setValue, resetField } = form;
  const edited = useRef(new Set<string>());
  const applied = useRef<Partial<ContactFormData> | null>(null);
  const filling = useRef(false);

  useEffect(() => {
    // Only the visitor's own change carries a type; a value set by code has none.
    const subscription = watch((_values, { name, type }) => {
      if (name && type === 'change') edited.current.add(name);
    });
    return () => subscription.unsubscribe();
  }, [watch]);

  useEffect(() => {
    const before = applied.current;
    applied.current = defaultValues;
    if (!before) {
      // The form is drawn before the page can hear a change: what else already stands in a field then, the visitor typed.
      // It is read before a saved draft is restored, which is not this visit's.
      for (const field of CONTACT_FIELDS) {
        if ((getValues(field) ?? '') !== (defaultValues[field] ?? '')) edited.current.add(field);
      }
      return;
    }
    filling.current = true;
    for (const field of CONTACT_FIELDS) {
      const value = defaultValues[field];
      // `resetField` and not `setValue`: the form comes back to this value once a message is sent.
      if (value && value !== before[field] && !edited.current.has(field)) resetField(field, { defaultValue: value });
    }
    filling.current = false;
  }, [defaultValues, getValues, resetField]);

  return useMemo(() => {
    const visitorWatch = ((callback: Parameters<typeof watch>[0]) =>
      watch((values, info) => {
        if (!filling.current) callback(values, info);
      })) as UseFormWatch<ContactFormData>;
    return { watch: visitorWatch, getValues, setValue };
  }, [watch, getValues, setValue]);
}
