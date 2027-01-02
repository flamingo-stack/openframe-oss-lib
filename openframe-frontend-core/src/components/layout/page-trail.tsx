'use client';

import {
  isBelowTopLevel,
  type PageBreadcrumbParent,
  PageBreadcrumbs,
  type PageBreadcrumbsProps,
} from '../navigation/page-breadcrumbs';
import { useLoadingScope } from '../ui/loading-scope';
import { useHandPageTrail } from './page-trail-slot';

export interface PageTrailProps extends Pick<
  PageBreadcrumbsProps,
  'current' | 'loading' | 'onLeave' | 'recordParam' | 'className'
> {
  /** The levels above the page, outermost first. In an app shell, those between its section and the page. */
  parents: readonly PageBreadcrumbParent[];
}

/**
 * Where a page sits, for a page that draws its own title: a row of links above it. In an app shell whose header draws
 * the breadcrumbs (`PageTrailSlot`) the levels and the page's name go there and nothing is drawn here. `PageLayout` and
 * `TitleBlock` do the same with their `breadcrumbs`.
 */
export function PageTrail({ parents, current, loading: loadingProp, onLeave, recordParam, className }: PageTrailProps) {
  const scoped = useLoadingScope();
  const loading = !!loadingProp || (scoped && current === '');
  const inHeader = useHandPageTrail(parents, { title: current, loading, onLeave, recordParam });
  if (inHeader || !isBelowTopLevel(parents)) return null;
  return (
    <PageBreadcrumbs
      size="page"
      parents={parents}
      current={current}
      loading={loading}
      onLeave={onLeave}
      recordParam={recordParam}
      className={className}
    />
  );
}
