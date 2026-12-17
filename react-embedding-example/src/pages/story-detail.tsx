import { useParams } from 'react-router-dom'
import { SecurityStoryDetailPage } from '@flamingo-stack/openframe-frontend-core/components/help-center-pages'
import { SECURITY_STORY_CVE_BASE_PATH } from '@flamingo-stack/openframe-frontend-core/utils'
import { EP } from '../config/endpoints'

/** This app's own download page, and the tag every Fix and try-free link carries (where the reader came from). */
const DOWNLOAD_PATH = '/download'
const SOURCE_TAG = 'embedding-example'

/** One security story: the lib page fetches `${EP.stories}/${slug}` itself; its CVE ids open this app's /cves/:id. */
export function StoryDetailRoute() {
  const { slug = '' } = useParams()
  return (
    <SecurityStoryDetailPage
      slug={slug}
      endpoint={EP.stories}
      host={{ downloadUrl: DOWNLOAD_PATH, sourceTag: SOURCE_TAG, cveBasePath: SECURITY_STORY_CVE_BASE_PATH }}
    />
  )
}
