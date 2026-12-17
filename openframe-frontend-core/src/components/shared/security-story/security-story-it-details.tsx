import { Fragment } from 'react';
import type { SecurityStory } from '../../../types/security-story';
import { securityStoryCvePath } from '../../../utils/security-story-url';
import { SecurityStoryFacts } from './security-story-facts';
import { StoryNamedLink } from './security-story-named-link';

/**
 * "Details for your IT person": the technical facts and the CVE ids. On a site that serves CVE pages (`cveBasePath`),
 * each CVE id links to its page; elsewhere it is plain text.
 */
export function StoryItDetails({
  story,
  cveBasePath,
}: {
  story: Pick<SecurityStory, 'itDetails' | 'cveIds'>;
  /** Where the host's CVE pages live (`securityStoryCvePath`); absent: the host has none. */
  cveBasePath?: string;
}) {
  const cves = story.cveIds.map((id, i) => (
    <Fragment key={id}>
      {i > 0 && ', '}
      {cveBasePath ? <StoryNamedLink name={id} url={securityStoryCvePath(id, cveBasePath)} /> : id}
    </Fragment>
  ));
  return (
    <SecurityStoryFacts
      facts={[
        ...(story.cveIds.length > 0 ? [{ label: 'Official names', value: cves, code: true }] : []),
        ...story.itDetails.map(d => ({ label: d.label, value: d.value })),
      ]}
    />
  );
}
