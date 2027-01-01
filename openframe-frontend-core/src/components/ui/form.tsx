import type { ComponentPropsWithoutRef } from 'react';
import { HUBSPOT_DO_NOT_COLLECT_FORM_PROPS } from '../../utils/hubspot-collected-forms';

/** THE form element: HubSpot's collected-forms script never reads it. Pass `noValidate` when the form words its own errors. */
export function Form(props: ComponentPropsWithoutRef<'form'>) {
  // oxlint-disable-next-line flamingo/no-raw-form -- This is the form primitive the rule sends everyone else to.
  return <form {...props} {...HUBSPOT_DO_NOT_COLLECT_FORM_PROPS} />;
}
