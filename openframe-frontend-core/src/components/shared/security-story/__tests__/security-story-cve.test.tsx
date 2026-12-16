import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import {
  normalizeCveId,
  nvdCveUrl,
  SECURITY_STORY_CVE_BASE_PATH,
  securityStoryCvePath,
} from '../../../../utils/security-story-url';
import { StoryItDetails } from '../security-story-it-details';

const STORY = {
  cveIds: ['CVE-2025-53770', 'CVE-2025-53771'],
  itDetails: [{ label: 'Fix', value: 'The July 2025 update' }],
};

describe('a story CVE ids', () => {
  it('link to the host CVE pages when the host serves them', () => {
    render(<StoryItDetails story={STORY} cveBasePath={SECURITY_STORY_CVE_BASE_PATH} />);
    expect(screen.getByRole('link', { name: 'CVE-2025-53770' })).toHaveAttribute('href', '/cves/CVE-2025-53770');
    expect(screen.getByRole('link', { name: 'CVE-2025-53771' })).toHaveAttribute('href', '/cves/CVE-2025-53771');
    expect(screen.getByText('The July 2025 update')).toBeInTheDocument();
  });

  it('stay plain text on a host with no CVE pages', () => {
    render(<StoryItDetails story={STORY} />);
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
    expect(screen.getByText('CVE-2025-53770, CVE-2025-53771')).toBeInTheDocument();
  });
});

describe('CVE addresses', () => {
  it('spell a CVE id one way and refuse anything else', () => {
    expect(normalizeCveId(' cve-2025-53770 ')).toBe('CVE-2025-53770');
    expect(normalizeCveId('CVE-2025-123456')).toBe('CVE-2025-123456');
    expect(normalizeCveId('CVE-25-1')).toBeNull();
    expect(normalizeCveId('../etc')).toBeNull();
    expect(normalizeCveId(null)).toBeNull();
  });

  it('name the CVE page and its NVD entry', () => {
    expect(securityStoryCvePath('CVE-2025-53770')).toBe('/cves/CVE-2025-53770');
    expect(securityStoryCvePath('CVE-2025-53770', '/security/cves')).toBe('/security/cves/CVE-2025-53770');
    expect(nvdCveUrl('CVE-2025-53770')).toBe('https://nvd.nist.gov/vuln/detail/CVE-2025-53770');
  });
});
