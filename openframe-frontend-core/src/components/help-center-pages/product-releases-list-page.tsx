'use client';

/**
 * `<ProductReleasesListPage>` — the full `/releases` list page: `DevSectionPage
 * sectionKey="releases"` chrome wrapping the self-contained `<ProductReleasesView>`.
 * Hosts configure the api route (+ optional SSR `initialData`
 * and a custom card-prop builder). A card opens the address the
 * server answers for its release (`resolveContentHref`).
 */

import type { ReactNode } from 'react';
import type { ProductRelease, ProductReleaseListResponse } from '../../types/product-release';
import type { PageBreadcrumbParent } from '../navigation/page-breadcrumbs';
import { DevSectionPage } from '../shared/dev-section';
import { ProductReleasesView, type ProductReleaseCardExtras } from '../shared/product-release';

export interface ProductReleasesListPageProps {
  /** GET list endpoint (the api route). Default `/api/releases`. */
  releasesEndpoint?: string;
  /** Derive the per-card prop bundle (defaults to the lib's rich builder). */
  buildCardProps?: (release: ProductRelease) => ProductReleaseCardExtras;
  /** Optional SSR hydrate for the first page (hub server-fetch). */
  initialData?: ProductReleaseListResponse;
  /** The levels above the page, outermost first (`Home`): where it sits. In an app shell its header draws them. Omitted: no trail. */
  breadcrumbs?: readonly PageBreadcrumbParent[];
  title?: string;
  subtitle?: string;
  /** Optional slot rendered below the list, inside the page chrome. */
  belowContent?: ReactNode;
  /** Render the standalone `<PageShell>`. Default true. Pass false when the host
   *  layout already provides the page container (forwarded to `DevSectionPage`). */
  shell?: boolean;
}

export function ProductReleasesListPage({
  releasesEndpoint,
  buildCardProps,
  initialData,
  breadcrumbs,
  title,
  subtitle,
  belowContent,
  shell,
}: ProductReleasesListPageProps) {
  return (
    <DevSectionPage sectionKey="releases" breadcrumbs={breadcrumbs} title={title} subtitle={subtitle} shell={shell}>
      <ProductReleasesView endpoint={releasesEndpoint} buildCardProps={buildCardProps} initialData={initialData} />
      {belowContent}
    </DevSectionPage>
  );
}
