import { SECURITY_STORY_BASE_PATH } from '../../../utils/security-story-url';
import type { PageBreadcrumbParent } from '../../navigation/page-breadcrumbs';

/** A story's pages are 1200px of content (800px of article, 40px, the 360px fix card) inside the article layout. */
export const SECURITY_STORY_WIDTH_CLASS = 'max-w-[1360px]';

/**
 * THE card a story's pages state a fact in (who it affects, what it could cost, a source, a step): a still surface, never a
 * link of its own, so nothing answers a hover. The cards that open a story are the site's content cards.
 */
export const SECURITY_STORY_FACT_CARD_CLASS = 'overflow-hidden rounded-lg border border-ods-border bg-ods-card';

/** Where a story stands on its site: under its list, under the home page. */
export function storyParents(listHref: string = SECURITY_STORY_BASE_PATH): PageBreadcrumbParent[] {
  return [
    { label: 'Home', href: '/' },
    { label: 'Stories', href: listHref },
  ];
}
