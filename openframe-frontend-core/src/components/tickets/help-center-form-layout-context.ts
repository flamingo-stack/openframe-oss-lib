'use client';

import { createContext, useContext } from 'react';
import type { ContactFormProps } from '../contact';

export type HelpCenterFormLayout = NonNullable<ContactFormProps['layout']>;

/** The new-ticket form's look, said once by the list (`HelpCenterList formLayout`) and read where the form is drawn. */
export const HelpCenterFormLayoutContext = createContext<HelpCenterFormLayout>('default');

export function useHelpCenterFormLayout(): HelpCenterFormLayout {
  return useContext(HelpCenterFormLayoutContext);
}
