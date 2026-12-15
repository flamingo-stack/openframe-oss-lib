'use client';

import { PolicyLink } from '../../ui/policy-link';

export interface LegalLinksProps {
  termsUrl: string;
  privacyPolicyUrl: string;
  /** The public status page: a third link, "System Status", when given (hosted installs only). */
  statusPageUrl?: string;
}

/**
 * "Terms of Service • Privacy Policy [• System Status]" — the quiet row at the foot of the login
 * card, which has no consent checkbox to carry the legal links. Wraps on a narrow card rather than
 * overflowing it.
 */
export function LegalLinks({ termsUrl, privacyPolicyUrl, statusPageUrl }: LegalLinksProps) {
  return (
    <div className="flex flex-wrap justify-center gap-x-[var(--spacing-system-xs)] text-ods-text-secondary text-h6">
      <PolicyLink href={termsUrl} tone="secondary">
        Terms of Service
      </PolicyLink>
      <span aria-hidden="true">•</span>
      <PolicyLink href={privacyPolicyUrl} tone="secondary">
        Privacy Policy
      </PolicyLink>
      {statusPageUrl && (
        <>
          <span aria-hidden="true">•</span>
          <PolicyLink href={statusPageUrl} tone="secondary">
            System Status
          </PolicyLink>
        </>
      )}
    </div>
  );
}
