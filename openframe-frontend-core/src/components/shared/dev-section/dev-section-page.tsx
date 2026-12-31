'use client';

/**
 * DevSectionPage — full-page wrapper for a dev-center section
 * (`/roadmap`, `/bug-fixes-and-enhancements`, `/releases`).
 *
 * Mounts the lib's canonical `PageLayout` directly (no in-app wrapper)
 * so its breadcrumbs stay in lockstep with whatever the design system
 * ships.
 *
 * Composition: `PageShell` → `PageLayout` (title and breadcrumbs) →
 * `DevSectionView` (icon hero + search + filter pills) → list body.
 *
 * Adding a new section is one entry in `OPENFRAME_DEV_SECTIONS` plus a
 * single-line page file mounting this factory with the new key.
 */

import type { ReactNode } from 'react';
import { useHelpCenterTitleSize } from '../../../contexts/help-center-title-size-context';
import {
  OPENFRAME_DEV_SECTIONS,
  type OpenframeDevSectionKey,
} from '../../../utils/dev-sections/openframe-dev-sections';
import { SharedPageFaq } from '../../faq/faq-section';
import type { PageBreadcrumbParent } from '../../navigation/page-breadcrumbs';
import { PageShell, PageLayout } from '../../ui';
import { DevSectionView } from './dev-section-view';

export interface DevSectionPageProps {
  sectionKey: OpenframeDevSectionKey;
  /** The page-specific list body (e.g. `<RoadmapList />`). */
  children: ReactNode;
  /** Optional slot rendered BETWEEN the hero and search/filter — see
   *  `DevSectionView.preControls`. Used by surfaces that want an entry
   *  action (e.g. Help Center's "Open a new ticket" form) above the
   *  controls instead of below them. */
  preControls?: ReactNode;
  /** The levels above the page, outermost first (`Home`): where it sits. In an app shell its header draws them. Omitted: no trail. */
  breadcrumbs?: readonly PageBreadcrumbParent[];
  /** Override the hero title. Defaults to the (OpenFrame-specific) copy in
   *  `OPENFRAME_DEV_SECTIONS[sectionKey].hero.title`. Set this to brand the
   *  section for a non-OpenFrame embed. */
  title?: string;
  /** Override the hero subtitle/description. Defaults to
   *  `OPENFRAME_DEV_SECTIONS[sectionKey].hero.description`. */
  subtitle?: string;
  /** Render the standalone `<PageShell>` (own `<main>` + bg + max-width). Default
   *  `true` — the contract for marketing/hub surfaces with no app shell. Pass
   *  `false` when the host layout already provides the page container (e.g.
   *  openframe-frontend's `AppLayout` `<main>`): then only the
   *  `page-shell-content` padding box is rendered, avoiding a nested `<main>`. */
  shell?: boolean;
}

export function DevSectionPage({
  sectionKey,
  children,
  preControls,
  breadcrumbs,
  title,
  subtitle,
  shell = true,
}: DevSectionPageProps) {
  const titleSize = useHelpCenterTitleSize();
  const section = OPENFRAME_DEV_SECTIONS[sectionKey];

  const inner = (
    // Unified header: title/description route through the canonical (frozen)
    // `PageLayout` `TitleBlock` — same as FAQ / Legal / detail pages, sized by the
    // host's `HelpCenterTitleSizeProvider` — so every help-center surface shares
    // one header. `DevSectionView` then
    // renders ONLY its search + filter controls (`showHeading={false}`), no
    // duplicate title. (The hero icon is intentionally dropped: TitleBlock is
    // frozen and renders title-only.)
    <PageLayout
      title={title ?? section.hero.title}
      subtitle={subtitle ?? section.hero.description}
      titleSize={titleSize}
      titleWrap
      breadcrumbs={breadcrumbs}
    >
      <DevSectionView sectionKey={sectionKey} showHeading={false} preControls={preControls}>
        {children}
      </DevSectionView>
      <SharedPageFaq />
    </PageLayout>
  );

  // `shell` true → standalone `<PageShell>` (own <main> + bg + max-width).
  // false → padding-only box (no nested <main>) for hosts whose layout already
  // provides the container; both consume the host's `--page-shell-*` vars.
  return shell ? <PageShell>{inner}</PageShell> : <div className="page-shell-content">{inner}</div>;
}
