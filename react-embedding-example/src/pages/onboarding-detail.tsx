import { useParams } from 'react-router-dom'
import { OnboardingGuideDetailView } from '@flamingo-stack/openframe-frontend-core/components/onboarding-guides'
import { EP } from '../config/endpoints'
import { HOME } from '../config/breadcrumbs'

/**
 * Onboarding guide detail — config-only. The lib `<OnboardingGuideDetailView>`
 * fetches the guide internally; this page supplies only the route **slug** and
 * the **api route** (`EP.onboardingBySlug`). Caption `<track>` URLs are built
 * by the view itself via the runtime endpoints (proxied automatically — see
 * README "Video captions").
 */
export function OnboardingDetailPage() {
  const { slug = '' } = useParams()
  return (
    <OnboardingGuideDetailView
      slug={slug}
      guideEndpoint={EP.onboardingBySlug}
      breadcrumbs={[HOME, { label: 'Getting Started', href: '/onboarding-guides' }]}
    />
  )
}
