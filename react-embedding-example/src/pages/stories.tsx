import { SecurityStoriesListPage } from '@flamingo-stack/openframe-frontend-core/components/help-center-pages'
import { EP } from '../config/endpoints'
import { HOME } from '../config/breadcrumbs'

/**
 * OpenSec's Latest list, config-only: the lib page reads `?urgency=` and `?page=`, fetches, paginates and renders.
 * This page supplies only the api route.
 */
export function StoriesPage() {
  return <SecurityStoriesListPage storiesEndpoint={EP.stories} breadcrumbs={[HOME]} />
}
