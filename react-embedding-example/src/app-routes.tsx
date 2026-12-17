import { Routes, Route } from 'react-router-dom'
import { AppShell } from './components/app-shell'
import { PageError } from './components/page-state'
import { HomePage } from './pages/home'
import { OnboardingCatalogPage } from './pages/onboarding-catalog'
import { OnboardingDetailPage } from './pages/onboarding-detail'
import { RoadmapPage } from './pages/roadmap'
import { DeliveryPage } from './pages/delivery'
import { ReleasesPage } from './pages/releases'
import { ReleaseDetailRoute } from './pages/release-detail'
import { StoriesPage } from './pages/stories'
import { StoryDetailRoute } from './pages/story-detail'
import { CveDetailRoute } from './pages/cve-detail'
import { LegalPage } from './pages/legal'
import { ContactPage } from './pages/contact'
import { CaseStudiesPage } from './pages/case-studies'
import { TicketsPage } from './pages/tickets'
import { ScheduleACallPage } from './pages/schedule-a-call'
import { SingleLinkEmbedPage } from './pages/single-link-embed'
import { AuthorsPage } from './pages/authors'
import { FaqsPage } from './pages/faqs'
import { TrustCenterPage } from './pages/trust-center'
import { DownloadPage } from './pages/download'
import { KnowledgeBasePage } from './pages/knowledge-base'
import { McpPlaygroundPage } from './pages/mcp-playground'
import { DebugPage } from './pages/debug'
import { DOCS_BASE_ROUTE } from './config/content'

// react-router patterns are relative (no leading slash); strip it once.
const DOCS_ROUTE_PATH = DOCS_BASE_ROUTE.replace(/^\/+/, '')

// One registry → every surface. Adding a surface is one <Route>.
export function AppRoutes() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route index element={<HomePage />} />
        <Route path="onboarding-guides" element={<OnboardingCatalogPage />} />
        <Route path="onboarding-guides/:slug" element={<OnboardingDetailPage />} />
        <Route path="debug" element={<DebugPage />} />
        <Route path="roadmap" element={<RoadmapPage />} />
        <Route path="bug-fixes-and-enhancements" element={<DeliveryPage />} />
        <Route path="releases" element={<ReleasesPage />} />
        <Route path="releases/:slug" element={<ReleaseDetailRoute />} />
        <Route path="stories" element={<StoriesPage />} />
        <Route path="stories/:slug" element={<StoryDetailRoute />} />
        <Route path="cves/:id" element={<CveDetailRoute />} />
        <Route path="authors" element={<AuthorsPage />} />
        <Route path="faqs" element={<FaqsPage />} />
        <Route path="trust-center" element={<TrustCenterPage />} />
        <Route path="download" element={<DownloadPage />} />
        <Route path="legal/:docType" element={<LegalPage />} />
        <Route path="contact" element={<ContactPage />} />
        <Route path="case-studies" element={<CaseStudiesPage />} />
        <Route path="tickets" element={<TicketsPage />} />
        <Route path="schedule-a-call" element={<ScheduleACallPage />} />
        <Route path="schedule-a-call/*" element={<ScheduleACallPage />} />
        <Route path="single-link-embed" element={<SingleLinkEmbedPage />} />
        <Route path="mcp" element={<McpPlaygroundPage />} />
        {/* DocsHubPage embed proof — same component the hub mounts at
         *  flamingo.so/knowledge-base and openframe.so/knowledge-base.
         *  Path read from `DOCS_BASE_ROUTE` so `ask-ai.tsx`'s chat baseRoute
         *  and the actual mount point can't drift apart. */}
        <Route path={DOCS_ROUTE_PATH} element={<KnowledgeBasePage />} />
        <Route path={`${DOCS_ROUTE_PATH}/*`} element={<KnowledgeBasePage />} />
        <Route path="*" element={<PageError title="Page not found" />} />
      </Route>
    </Routes>
  )
}
