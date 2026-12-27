import { SECURITY_STORY_BASE_PATH } from '../../../utils/security-story-url';
import type { PageBreadcrumbParent } from '../../navigation/page-breadcrumbs';

/** A story's pages are 1200px of content (800px of article, 40px, the 360px fix card) inside the article layout. */
export const SECURITY_STORY_WIDTH_CLASS = 'max-w-[1360px]';

/** Where a story stands on its site: under its list, under the home page. */
export function storyParents(listHref: string = SECURITY_STORY_BASE_PATH): PageBreadcrumbParent[] {
  return [
    { label: 'Home', href: '/' },
    { label: 'Stories', href: listHref },
  ];
}
