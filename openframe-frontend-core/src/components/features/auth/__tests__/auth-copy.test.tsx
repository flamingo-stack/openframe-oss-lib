import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { AuthBenefitsPanel } from '../auth-benefits-panel';
import { CompactAuthShell } from '../compact-auth-shell';

// OpenFrame is source-available, and marketing avoids open-source, cost-saving and unification language
// (CU-17tkuw6e3gk).
const RETIRED = /open[- ]source|open platform|all[- ]in[- ]one|unified|vendor tax|one place|\blean\b/i;

describe('the sign-in screens say who OpenFrame is for in the approved words', () => {
  it('on the panel beside the form', () => {
    const { container } = render(<AuthBenefitsPanel />);
    expect(screen.getByRole('heading').textContent).toBe('The AI-native platform for MSPs and IT teams');
    expect(container.textContent).not.toMatch(RETIRED);
  });

  it('on the phone app login', () => {
    const { container } = render(<CompactAuthShell>form</CompactAuthShell>);
    expect(container.textContent).toContain('for MSPs and IT teams.');
    expect(container.textContent).not.toMatch(RETIRED);
  });
});
