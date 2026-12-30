// ONE factory for both lib runtime contexts. Every endpoint comes from EP, so the
// `/content` base is the single source. Mounted (memoized) in app-providers.tsx.
import type { ChatRuntime, EndpointsRuntime } from '@flamingo-stack/openframe-frontend-core/contexts'
import { platformOfUrl } from '@flamingo-stack/openframe-frontend-core/platform-domains'
import type { LegalDocumentSummary } from '@flamingo-stack/openframe-frontend-core/components'
import { buildListUrl, type OwnRoutes, ownRouteOf } from '@flamingo-stack/openframe-frontend-core/utils'
import { CONTENT_PREFIX } from '../../proxy/content-prefix.mjs'
import { DOCS_BASE_ROUTE } from '../config/content'
import { EP, HUB_PUBLIC_ORIGIN } from '../config/endpoints'

// A page each of our sites has for itself (its FAQs, its contact form): this app shows the one of the hub it is pointed
// at, and another site's opens there.
const ofThisHub =
  (route: string): NonNullable<OwnRoutes[`/${string}`]> =>
  (_matched, site) =>
    site === platformOfUrl(HUB_PUBLIC_ORIGIN) ? route : null

// THIS app's routes (see app-routes.tsx) by the path each page has on our sites, declared once. A record or a written
// address of one of them opens here (a relative route, soft-navigated); every other opens where the hub answers, in a
// new tab. A page added to the app is one line here, and nothing in the lib.
const OWN_ROUTES: OwnRoutes = {
  '/onboarding-guides': '/onboarding-guides',
  '/onboarding-guides/:slug': (slug) => `/onboarding-guides/${encodeURIComponent(slug)}`,
  '/releases': '/releases',
  '/releases/:slug': (slug) => `/releases/${encodeURIComponent(slug)}`,
  '/stories': '/stories',
  '/stories/:slug': (slug) => `/stories/${encodeURIComponent(slug)}`,
  '/cves/:id': (id) => `/cves/${encodeURIComponent(id)}`,
  '/case-studies': '/case-studies',
  '/authors': '/authors',
  '/knowledge-base': DOCS_BASE_ROUTE,
  '/knowledge-base/*': (path) => `${DOCS_BASE_ROUTE}/${path}`,
  '/roadmap': '/roadmap',
  '/bug-fixes-and-enhancements': '/bug-fixes-and-enhancements',
  // The company site shows the three lists as tabs of one page.
  '/roadmap-and-releases': '/roadmap',
  '/roadmap-and-releases?tab=roadmap': '/roadmap',
  '/roadmap-and-releases?tab=delivery': '/bug-fixes-and-enhancements',
  '/roadmap-and-releases?tab=product-releases': '/releases',
  '/trust-center': '/trust-center',
  '/download': '/download',
  '/faqs': ofThisHub('/faqs'),
  '/tickets': '/tickets',
  '/contact': ofThisHub('/contact'),
}

// The legal pages are the hub's list, each at the path the hub gives it: a document added there opens here too.
const legalRoutes = (documents: readonly LegalDocumentSummary[]): OwnRoutes =>
  Object.fromEntries(documents.filter((doc) => doc.published).map((doc) => [doc.route, `/legal/${doc.docType}`]))

// The embedder is platform-agnostic: it does NOT set `source` (the lib types it as
// optional). The chat wire resolves source server-side from the proxied hub's
// currentPlatform(); client-side link decisions fall back to an origin comparison; and
// the chat-history localStorage namespace falls back to a lib constant. So pointing
// HUB_ORIGIN at any platform's hub just works — no platform knob anywhere on the client.
export function buildChatRuntime(
  navigate: ChatRuntime['navigation']['navigate'],
  legalDocuments: readonly LegalDocumentSummary[],
): Omit<ChatRuntime, 'source'> {
  const routes: OwnRoutes = { ...OWN_ROUTES, ...legalRoutes(legalDocuments) }
  return {
    endpoints: {
      chatStreamUrl: EP.chatStream,
      // Conversation history: the rail of past chats, archive and rename. The
      // hub lists the conversations of the identity the proxy's credentials
      // resolve to (the /debug page's key and act-as email).
      chatConversationsUrl: EP.chatConversations,
      commandsUrl: EP.commands,
      // The chat's empty-state config (greeting + enabled RAG tables + quick-action
      // chips WITH icons). Injected at SSR in the host; the embedder fetches it here
      // (see EP.emptyState). Without this, the chat shows no quick actions.
      emptyStateUrl: EP.emptyState,
      // OpenFrame agent-mode: EmbeddableChat fetches the per-agent display config
      // (greeting + suggested prompts + source chips) from here when an
      // `activeAgentSlug` is set. See ask-ai.tsx's agent chooser.
      aiAgentConfigUrl: (slug: string) => EP.aiAgent(slug),
      // In-source RAG search bar (mounted inside <DocsHubPage>) reads this
      // automatically — no need to thread `searchEndpoint` as a prop. Same
      // injection pattern tickets uses for `findTicketUrl`.
      searchUrl: EP.search,
      // POST link-resolver behind `handlers.onResolveLink` (threaded into the
      // markdown renderer). Without this, relative hrefs like
      // `./getting-started/intro.md` fall through to a verbatim content fetch
      // and 404. Same fall-back chain as `searchUrl`.
      docsResolveLinkUrl: EP.resolveLink,
      // The lib's shared list-URL builder, based at the proxy prefix so it
      // emits `/content/api/...` (the proxy rewrites `/content` → the hub).
      // No hand-rolled per-type table — the lib owns the shapes.
      buildListUrl: (type, ids) => buildListUrl(type, ids, CONTENT_PREFIX),
      attachmentUploadUrl: EP.attachmentUpload,
      // Relative is correct HERE: the proxy is same-origin to the SPA, and the lib's
      // embedAuthedFetch (used by uploads + tickets) rejects cross-origin/absolute URLs.
      attachmentViewUrlPrefix: EP.attachmentViewPrefix,
      identityUrl: EP.identity,
      imageProxyUrlPrefix: EP.imageProxy,
      // Caption <track> URLs (main + highlight) for every video surface —
      // release detail, onboarding guides, walkthrough widget — base here.
      captionsUrlPrefix: EP.captions,
      // Help Center tickets — reads/writes + live stream + unread state,
      // all proxied under `/content` like every other endpoint (the bare
      // `/api/chat/agent/*` fallback in vite.config.ts is no longer relied
      // on for tickets).
      findTicketUrl: EP.findTicket,
      ticketActionUrl: EP.ticketAction,
      listEngagementsUrl: EP.listEngagements,
      ticketStreamUrl: EP.ticketStream,
      ticketReadUrl: EP.ticketRead,
    },
    navigation: {
      // 'host' = this app owns routing: every same-tab link the lib opens goes
      // through `navigate` (react-router, see app-providers.tsx), as in the hub and
      // the OpenFrame app.
      mode: 'host',
      navigate,
      // A record or a written address of a page this app has too opens here, whoever wrote it.
      ownPage: (href) => ownRouteOf(href, routes),
    },
    // A record with no picture gets the hub's generated cover with no wiring here: the lib finds its folder beside the
    // image proxy above. A host that serves it elsewhere states `endpoints.imagesUrl`.
  }
}

export function buildEndpointsRuntime(): EndpointsRuntime {
  return {
    announcementsUrl: EP.announcements,
    accessCode: { validateUrl: EP.accessValidate, consumeUrl: EP.accessConsume },
    contactUrl: EP.contact,
    storageViewBaseUrl: EP.storageView,
    faqsUrl: EP.faqs,
    relatedContentUrl: EP.relatedContent,
    iconsUrl: EP.icons,
    // The YouTube player draws the sharpest poster each video has (else hqdefault).
    youtubePosterBaseUrl: EP.youtubePoster,
  }
}
