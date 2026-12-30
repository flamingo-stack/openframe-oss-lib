import { SECURITY_STORY_BASE_PATH } from '../../../utils/security-story-url';
import type { PageBreadcrumbParent } from '../../navigation/page-breadcrumbs';

/** Where a story stands on its site: under its list, under the home page. */
export function storyParents(listHref: string = SECURITY_STORY_BASE_PATH): PageBreadcrumbParent[] {
  return [
    { label: 'Home', href: '/' },
    { label: 'Stories', href: listHref },
  ];
}
