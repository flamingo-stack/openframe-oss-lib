'use client';

import { useEffect, useMemo, useRef } from 'react';
import type { UseFormReturn, UseFormWatch } from 'react-hook-form';
import type { ContactFormData } from '../../schemas/contact-schema';

/** Values the host knows, by field; an empty one is not known. */
export type ContactKnownValues = Partial<Pick<ContactFormData, 'name' | 'email' | 'helpCategory' | 'message'>>;

/**
 * Fills the form with what its host knows, whenever it learns it (a signed-in reader's name and email arrive after the
 * form is drawn). What the visitor changed on this visit is never touched; a draft restored from an earlier one gives way.
 *
 * Returns the form for `useRescuedForm`, whose `watch` leaves these fills out: filling a field is not the visitor's edit,
 * so someone who only opens the page is not saved as an unfinished form.
 */
export function useKnownValues(
  form: Pick<UseFormReturn<ContactFormData>, 'watch' | 'getValues' | 'setValue' | 'getFieldState'>,
  known: ContactKnownValues | undefined,
) {
  const { watch, getValues, setValue, getFieldState } = form;
  const edited = useRef(new Set<string>());
  const filling = useRef(false);

  useEffect(() => {
    // Only the visitor's own change carries a type; a value set by code has none.
    const subscription = watch((_values, { name, type }) => {
      if (name && type === 'change') edited.current.add(name);
    });
    return () => subscription.unsubscribe();
  }, [watch]);

  useEffect(() => {
    if (!known) return;
    filling.current = true;
    for (const field of ['name', 'email', 'helpCategory', 'message'] as const) {
      const value = known[field];
      if (!value || edited.current.has(field) || getValues(field) === value) continue;
      // A line of error under the field goes once the field is filled.
      setValue(field, value, { shouldValidate: getFieldState(field).invalid });
    }
    filling.current = false;
  }, [known, getValues, setValue, getFieldState]);

  return useMemo(() => {
    const visitorWatch = ((callback: Parameters<typeof watch>[0]) =>
      watch((values, info) => {
        if (!filling.current) callback(values, info);
      })) as UseFormWatch<ContactFormData>;
    return { watch: visitorWatch, getValues, setValue };
  }, [watch, getValues, setValue]);
}
