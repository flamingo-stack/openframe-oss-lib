/**
 * Per-source icon-name + label lookup. Keyed by `RagTableConfig.id` (the same
 * id used in `chat_source_rag_tables.rag_table_id` and on each
 * `ChatRef.sourceRepo`).
 *
 * Server-safe — lives in `src/utils/` (no `'use client'` banner) so
 * hub server-side rag-mappers + chat route handlers can call
 * `getSourceLabel()` / `getSourceIconName()` directly. The client-side
 * chat barrel re-exports from here for ergonomic client imports.
 *
 * Used by SOURCE-LEVEL chip surfaces:
 *   - The chip strip below an assistant message.
 *   - The tracking-row source glyph on inline entity cards.
 *
 * Why a small map here instead of a column on RAG_TABLE_CONFIGS:
 *   - The icon NAME is a small string; the resolver (icon-name → React
 *     component) lives in `src/components/chat/utils/icon-registry.ts`
 *     where it can stay client-only. Server-side consumers stay
 *     icon-component-free.
 *   - The mapping is intrinsic to the TABLE, not per-platform — same
 *     entry serves every (platform, source) binding.
 *
 * Per-table admin-UI bucket id (`SOURCE_CATEGORIES_BY_TABLE`) stays
 * hub-side because it depends on the hub's `RagSourceCategoryId` enum.
 */

/** Map RagTableConfig.id → icon_name (resolvable via `getIconComponent`). */
export const SOURCE_ICON_NAMES: Record<string, string> = {
  // Doc tables
  'openframe-docs': 'openframe',
  'data-room-docs': 'shield',
  'company-policies': 'book-open',

  // CMS / programs
  'blog-posts': 'newspaper',
  'product-releases': 'rocket',
  'case-studies': 'briefcase',
  'onboarding-guides': 'graduation-cap',
  webinars: 'video',
  events: 'calendar',
  podcasts: 'headphones',
  'customer-interviews': 'users',
  faqs: 'info',
  // Not a chat source: listed so the site menus and the admin sidebar draw the
  // media library with one glyph, from this registry like every other kind.
  media: 'image',

  // Admin sections that are not chat sources, and the case-study audiences:
  // listed so every glyph a menu, a sidebar or a dashboard tile shows is named
  // here and nowhere else.
  campaigns: 'megaphone-01',
  'contact-submissions': 'email',
  'code-documentation': 'book-open',
  'audience-msp': 'hierarchy-02',
  'audience-mssp': 'shield-lock',
  'audience-it-team': 'buildings',

  // Trust (single-record live source over the public Vanta projection): the icon its menu entry draws
  'trust-center': 'shield-check',
  // The public website's own pages (live source): the site's own mark, as a glyph in the slot's colour
  'website-pages': 'flamingo-logo-grey',
  'openframe-pricing': 'money-bill-dollar',
  // The OpenMSP vendor directory: the icon the site menu's "Tool directory" entry draws (it reads this one)
  vendors: 'package-search',

  // Financials
  'investor-updates': 'mail',
  'financial-kpis': 'chart-bar-01-ver',
  'financial-cap-table': 'chart-pie',
  'financial-pnl': 'money-bill-dollar',
  'financial-balance-sheet': 'bank',
  'financial-cash-flow': 'coins-exchange-currency',

  // ClickUp
  'clickup-roadmap': 'clickup',
  'clickup-delivery': 'clickup',
  'clickup-tasks-internal': 'clickup',

  // GitHub
  'github-commits': 'github',
  'github-pull-requests': 'github',
  'github-pr-reviews': 'github',
  'github-commits-public': 'github',
  'github-pull-requests-public': 'github',
  'github-pr-reviews-public': 'github',

  // HubSpot
  'hubspot-tickets': 'hubspot',
  'hubspot-tickets-anon': 'hubspot',
  'hubspot-tickets-self': 'hubspot',
  'hubspot-companies': 'hubspot',

  // Communications
  'slack-messages': 'slack',

  // People-hub employee content
  'what-i-shipped': 'rocket-02',
  'how-i-work': 'clipboard-list',
  'ai-prompts': 'chat-quote',
  'ai-digest-stories': 'newspaper',
  'security-stories': 'shield-exclamation',

  // Product-hub internal
  'design-docs': 'file-text',
  'product-features': 'puzzle-01',
  'market-proofs': 'message-quote',
  'bug-hunter': 'bug',
  'gtm-lab-segments': 'crosshair-01',
  'openframe-tenants': 'openframe',
  'recorded-calls': 'call',

  // Code intelligence
  'code-rules': 'bracket-curly-check',
  'code-graph-repos': 'coding-branch',
  'code-graph-deployments': 'package',
  'code-graph-files': 'file-code',
  'code-symbols': 'code-square',
  'code-duplicates': 'copy-01',
  'code-impact': 'coding-pull-request',
  'change-sets': 'coding-merge',
};

/** Lookup an icon name by RagTableConfig.id. Returns undefined when
 *  unknown so callers can decide whether to fall back to documentType
 *  or to the generic FileText glyph in the icon registry. */
export function getSourceIconName(tableId: string | null | undefined): string | undefined {
  if (!tableId) return undefined;
  return SOURCE_ICON_NAMES[tableId];
}

/**
 * Per-table display LABEL — used by SERVER-SIDE chip-strip rendering
 * (the row's "Customer Interviews (8 records)" chip below an assistant
 * message).
 *
 * The chip GRID + autocomplete DROPDOWN read their command label
 * from the DB (per-source `chat_admin_slash_commands.label`) — those
 * surfaces can carry per-source labels (e.g. "OpenFrame Commits" vs
 * "GitHub Commits" for the same table). This map is the TABLE-LEVEL
 * label used by sub-message chips where a SINGLE label per table is
 * sufficient regardless of which source's chat is rendering.
 */
export const SOURCE_LABELS_BY_TABLE: Record<string, string> = {
  // Doc tables
  'openframe-docs': 'OpenFrame Docs',
  'data-room-docs': 'Data Room',
  'company-policies': 'Company Policies',

  // CMS / programs
  'blog-posts': 'Blog Posts',
  'product-releases': 'Product Releases',
  'case-studies': 'Case Studies',
  'onboarding-guides': 'Onboarding Guides',
  webinars: 'Webinars',
  events: 'Events',
  podcasts: 'Podcasts',
  'customer-interviews': 'Customer Interviews',
  faqs: 'FAQs',

  // Trust
  'trust-center': 'Trust Center',
  'website-pages': 'Website',
  'openframe-pricing': 'OpenFrame pricing',
  vendors: 'Vendor Directory',

  // Financials
  'investor-updates': 'Investor Updates',
  'financial-kpis': 'Financial KPIs',
  'financial-cap-table': 'Cap Table',
  'financial-pnl': 'Profit & Loss',
  'financial-balance-sheet': 'Balance Sheet',
  'financial-cash-flow': 'Cash Flow',

  // ClickUp
  'clickup-roadmap': 'ClickUp Roadmap',
  'clickup-delivery': 'ClickUp Delivery',
  'clickup-tasks-internal': 'ClickUp Tasks',

  // GitHub
  'github-commits': 'GitHub Commits',
  'github-pull-requests': 'GitHub Pull Requests',
  'github-pr-reviews': 'GitHub PR Reviews',
  'github-commits-public': 'OpenFrame Commits',
  'github-pull-requests-public': 'OpenFrame Pull Requests',
  'github-pr-reviews-public': 'OpenFrame PR Reviews',

  // HubSpot
  'hubspot-tickets': 'HubSpot Tickets',
  // Anon + self share the "Tickets" root so the chip vocabulary is
  // uniform across logged-out (everyone's resolved support tickets,
  // anonymized → "Tickets") and logged-in (user-scoped → "My Tickets")
  // surfaces. The full-PII `hubspot-tickets` entry above is product-hub
  // internal only (admin view), kept as "HubSpot Tickets" to flag the
  // distinct scope.
  'hubspot-tickets-anon': 'Tickets',
  'hubspot-tickets-self': 'My Tickets',
  'hubspot-companies': 'HubSpot Companies',

  // Communications
  'slack-messages': 'OpenMSP Community',

  // People-hub employee content
  'what-i-shipped': 'What I Shipped',
  'how-i-work': 'How I Work',
  'ai-prompts': 'Squawkbox',
  'ai-digest-stories': 'AI Digest',
  'security-stories': 'Security stories',

  // Product-hub internal
  'design-docs': 'Design Docs',
  'product-features': 'Product Features',
  'market-proofs': 'Proofs',
  'bug-hunter': 'Bug Hunter',
  'gtm-lab-segments': 'GTM Lab segments',
  'openframe-tenants': 'OpenFrame Tenants',
  'recorded-calls': 'Recorded calls',

  // Code intelligence
  'code-rules': 'Code Rules',
  'code-graph-repos': 'Repositories',
  'code-graph-deployments': 'Deployments',
  'code-graph-files': 'Code Files',
  'code-symbols': 'Code Symbols',
  'code-duplicates': 'Duplicates',
  'code-impact': 'Change Impact',
  'change-sets': 'Change Sets',
};

/** Lookup a human-readable label by RagTableConfig.id. Falls back
 *  to the raw id (chip text becomes the table slug — visible bug
 *  that prompts an entry to land in `SOURCE_LABELS_BY_TABLE`). */
export function getSourceLabel(tableId: string): string {
  return SOURCE_LABELS_BY_TABLE[tableId] ?? tableId;
}

/**
 * Default `documentType → RagTableConfig.id` reverse map.
 *
 * Mirrors the canonical lookup the hub registers via
 * `lib/config/rag-table-config.ts:tableIdForDocumentType()` — same vocabulary
 * the LLM emits inside record links (`record://<type>/<id>`), same tableIds the
 * retrieval layer routes by, and same set of keys covered by
 * `SOURCE_ICON_NAMES` / `SOURCE_LABELS_BY_TABLE` above.
 *
 * Server-safe (no `'use client'` banner), keyed by string for forward
 * compatibility — adding a new RAG table is a single-line edit here so
 * lib-based embedders pick it up without re-publishing.
 *
 * Embedders that need a CUSTOM mapping (e.g. polymorphic types whose
 * tableId depends on per-tenant config) still pass their own
 * `tableIdForDocumentType` callback to `useSseChatAdapter`; this default
 * only applies when no callback is supplied.
 *
 * Inverse mapping audited 2026-05-24 against the hub registry — every
 * entry in `RAG_TABLE_CONFIGS` with a `documentType` is represented.
 */
export const DEFAULT_DOCUMENT_TYPE_TO_TABLE_ID: Record<string, string> = {
  // Doc tables
  markdown: 'openframe-docs',
  data_room_doc: 'data-room-docs',
  policy_doc: 'company-policies',

  // CMS / programs
  blog_post: 'blog-posts',
  product_release: 'product-releases',
  case_study: 'case-studies',
  onboarding_guide: 'onboarding-guides',
  webinar: 'webinars',
  event: 'events',
  podcast: 'podcasts',
  customer_interview: 'customer-interviews',
  faq: 'faqs',

  // Trust
  trust_center: 'trust-center',
  site_page: 'website-pages',
  openframe_price: 'openframe-pricing',
  vendor: 'vendors',

  // Financials
  investor_update: 'investor-updates',
  financial_kpi: 'financial-kpis',
  cap_table: 'financial-cap-table',
  profit_loss: 'financial-pnl',
  balance_sheet: 'financial-balance-sheet',
  cash_flow: 'financial-cash-flow',

  // ClickUp
  roadmap_item: 'clickup-roadmap',
  delivery_item: 'clickup-delivery',
  internal_task: 'clickup-tasks-internal',

  // GitHub
  github_commit: 'github-commits',
  github_pull_request: 'github-pull-requests',
  github_pr_review: 'github-pr-reviews',
  github_commit_public: 'github-commits-public',
  github_pull_request_public: 'github-pull-requests-public',
  github_pr_review_public: 'github-pr-reviews-public',

  // HubSpot
  hubspot_ticket: 'hubspot-tickets',
  hubspot_ticket_anon: 'hubspot-tickets-anon',
  hubspot_ticket_self: 'hubspot-tickets-self',
  hubspot_company: 'hubspot-companies',

  // Communications
  slack_message: 'slack-messages',

  // People-hub employee content
  what_i_shipped: 'what-i-shipped',
  how_i_work: 'how-i-work',
  ai_prompt: 'ai-prompts',
  ai_digest_story: 'ai-digest-stories',
  security_advisory: 'security-stories',

  // Product-hub internal
  design_doc: 'design-docs',
  product_feature: 'product-features',
  market_proof: 'market-proofs',
  bug_hunter_issue: 'bug-hunter',
  market_segment: 'gtm-lab-segments',
  openframe_tenant: 'openframe-tenants',
  recorded_call: 'recorded-calls',

  // Code intelligence
  code_rule: 'code-rules',
  code_repo: 'code-graph-repos',
  code_deployment: 'code-graph-deployments',
  code_file: 'code-graph-files',
  code_symbol: 'code-symbols',
  code_duplicate: 'code-duplicates',
  code_impact: 'code-impact',
  change_set: 'change-sets',
};

/**
 * Default `tableIdForDocumentType` resolver used by `useSseChatAdapter` when
 * the caller didn't pass an explicit callback. Returns `null` for
 * unrecognized document types so downstream `discussRef` / `displayRef`
 * still short-circuits gracefully on stale or custom types.
 */
export function defaultTableIdForDocumentType(documentType: string): string | null {
  return DEFAULT_DOCUMENT_TYPE_TO_TABLE_ID[documentType] ?? null;
}

/**
 * The reverse lookup: a table's canonical `documentType`. The map above is
 * 1:1 (the hub's per-source contract test pins one type per table), so a row
 * that names its table but arrived with no type still has one. `null` for a
 * table the map does not list.
 */
export function defaultDocumentTypeForTableId(tableId: string): string | null {
  for (const [documentType, table] of Object.entries(DEFAULT_DOCUMENT_TYPE_TO_TABLE_ID)) {
    if (table === tableId) return documentType;
  }
  return null;
}
