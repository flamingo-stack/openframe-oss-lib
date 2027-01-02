'use client';

/**
 * `<OnboardingGuidesCatalogPage>` — the full `/onboarding-guides` catalog page:
 * `DevSectionPage sectionKey="onboarding"` chrome wrapping the self-contained
 * `<OnboardingGuidesCatalogView>` (RAG search + section pills + guide grid).
 * Supports both SSR (`initialGuides`/`initialSections`) and self-fetch
 * (`guidesEndpoint`/`sectionsEndpoint`) modes — forwarded to the view verbatim.
 */

import type { ReactNode } from 'react';
import type { OnboardingGuide } from '../chat/types/entities/onboarding-guide';
import type { PageBreadcrumbParent } from '../navigation/page-breadcrumbs';
import { OnboardingGuidesCatalogView } from '../onboarding-guides';
import { DevSectionPage } from '../shared/dev-section';

type SectionSummary = { section: string; section_order: number; count: number };

export interface OnboardingGuidesCatalogPageProps {
  /** Self-fetch: GET list endpoint (the api route). Appends `?section=`. */
  guidesEndpoint?: string;
  /** Self-fetch: GET section-summary endpoint (the api route). */
  sectionsEndpoint?: string;
  /** Controlled / SSR: server-fetched guides + sections + active section. */
  initialGuides?: OnboardingGuide[];
  initialSections?: SectionSummary[];
  initialSection?: string;
  /** Base path the catalog is mounted under (the `?section=` push target). */
  basePath?: string;
  /** The levels above the page, outermost first (`Home`): where it sits. In an app shell its header draws them. Omitted: no trail. */
  breadcrumbs?: readonly PageBreadcrumbParent[];
  title?: string;
  subtitle?: string;
  /** Optional slot rendered below the catalog, inside the page chrome. */
  belowContent?: ReactNode;
  /** Render the standalone `<PageShell>`. Default true. Pass false when the host
   *  layout already provides the page container (forwarded to `DevSectionPage`). */
  shell?: boolean;
}

export function OnboardingGuidesCatalogPage({
  guidesEndpoint,
  sectionsEndpoint,
  initialGuides,
  initialSections,
  initialSection,
  basePath,
  breadcrumbs,
  title,
  subtitle,
  belowContent,
  shell,
}: OnboardingGuidesCatalogPageProps) {
  return (
    <DevSectionPage sectionKey="onboarding" breadcrumbs={breadcrumbs} title={title} subtitle={subtitle} shell={shell}>
      <OnboardingGuidesCatalogView
        guidesEndpoint={guidesEndpoint}
        sectionsEndpoint={sectionsEndpoint}
        initialGuides={initialGuides}
        initialSections={initialSections}
        initialSection={initialSection}
        basePath={basePath}
      />
      {belowContent}
    </DevSectionPage>
  );
}
