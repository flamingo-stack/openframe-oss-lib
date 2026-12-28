// ONE factory for both lib runtime contexts. Every endpoint comes from EP, so the
// `/content` base is the single source. Mounted (memoized) in app-providers.tsx.
import type { ChatRuntime, EndpointsRuntime } from '@flamingo-stack/openframe-frontend-core/contexts'
import { buildListUrl, makeEmbedderComposeContentUrl, sharedPageHref } from '@flamingo-stack/openframe-frontend-core/utils'
import { CONTENT_PREFIX } from '../../proxy/content-prefix.mjs'
import { DOCS_BASE_ROUTE } from '../config/content'
import { EP, HUB_PUBLIC_ORIGIN } from '../config/endpoints'

// The pages THIS embedder serves the hub's content on (see app-routes.tsx), named once. The lib's one embedder composer
// opens a record of those there (a relative route, soft-navigated), `ownPage` does the same for the address of one, and
// every other record or address opens where the hub answers, in a new tab.
const CONTENT_ROUTES = {
  onboardingGuide: (slug: string) => `/onboarding-guides/${slug}`,
  release: (slug: string) => `/releases/${slug}`,
  securityStory: (slug: string) => `/stories/${slug}`,
  knowledgeBase: DOCS_BASE_ROUTE,
  roadmap: '/roadmap',
  delivery: '/bug-fixes-and-enhancements',
  releases: '/releases',
  onboardingGuides: '/onboarding-guides',
  securityStories: '/stories',
  securityCve: (cveId: string) => `/cves/${cveId}`,
  legalDocument: (docType: string) => `/legal/${docType}`,
  trustCenter: '/trust-center',
  downloads: '/download',
  faqs: '/faqs',
}

// The embedder is platform-agnostic: it does NOT set `source` (the lib types it as
// optional). The chat wire resolves source server-side from the proxied hub's
// currentPlatform(); client-side link decisions fall back to an origin comparison; and
// the chat-history localStorage namespace falls back to a lib constant. So pointing
// HUB_ORIGIN at any platform's hub just works — no platform knob anywhere on the client.
export function buildChatRuntime(navigate: ChatRuntime['navigation']['navigate']): Omit<ChatRuntime, 'source'> {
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
      docsSearchUrl: EP.docsSearch,
      // POST link-resolver behind `handlers.onResolveLink` (threaded into the
      // markdown renderer). Without this, relative hrefs like
      // `./getting-started/intro.md` fall through to a verbatim content fetch
      // and 404. Same fall-back chain as `docsSearchUrl`.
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
      // An address of a page this app has too (a legal document, the trust center) opens here, whoever wrote it.
      ownPage: (href) => sharedPageHref(href, CONTENT_ROUTES),
    },
    // OG-placeholder fallback: NO wiring needed. The lib owns the default URL
    // construction now and derives the route's base from `imageProxyUrlPrefix`
    // above (sibling API route, same `/content/api` base) — so entity cards
    // with no cover image get the branded placeholder automatically. To point
    // it elsewhere, set `endpoints.ogPlaceholderUrl` explicitly.
    // The lib's embedder composer: this app's own pages for the records it shows, the hub's address for the rest.
    composeContentUrl: makeEmbedderComposeContentUrl({ contentOrigin: HUB_PUBLIC_ORIGIN, routes: CONTENT_ROUTES }),
  }
}

export function buildEndpointsRuntime(): EndpointsRuntime {
  return {
    announcementsUrl: EP.announcements,
    accessCode: { validateUrl: EP.accessValidate, consumeUrl: EP.accessConsume },
    contactUrl: EP.contact,
    storageViewBaseUrl: EP.storageView,
    faqsUrl: EP.faqs,
    iconsUrl: EP.icons,
    // The YouTube player draws the sharpest poster each video has (else hqdefault).
    youtubePosterBaseUrl: EP.youtubePoster,
  }
}
