import { useParams } from 'react-router-dom'
import { SecurityStoryDetailPage } from '@flamingo-stack/openframe-frontend-core/components/help-center-pages'
import { EP } from '../config/endpoints'

/** One OpenSec story: the lib page fetches `${EP.stories}/${slug}` itself. */
export function StoryDetailRoute() {
  const { slug = '' } = useParams()
  return <SecurityStoryDetailPage slug={slug} endpoint={EP.stories} backButton={{ label: 'Latest', href: '/stories' }} />
}
