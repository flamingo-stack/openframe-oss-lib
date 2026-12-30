/**
 * What a record's page suggests at its end: how many, and which kinds. THE one owner, for the sections on the page, the
 * request they make, their loading state and a host that reads the suggestions on its server (the hub), for a page of
 * the library and a page of the hub alike. Pure and server-safe.
 */

/** Records of the page's own kind. At most a list's page (`GROUP_PAGE_SIZE`), so no pager appears. */
export const RELATED_SAME_TYPE_COUNT = 10;

/** Records of every other kind. */
export const RELATED_OTHER_TYPES_COUNT = 3;

/** Questions of the record's FAQ block. */
export const RECORD_FAQ_COUNT = 10;

/** What People Hub shows of the company's content, beside its own two feeds and prompts. */
const PEOPLE_HUB_CONTENT = ['blog_post_existing', 'case_study', 'product_release', 'podcast', 'webinar'] as const;

/**
 * The kinds each record's page suggests, its own first: its own family, then the ones that follow from it. A page not
 * named here suggests every kind its server may. What a site may show is the server's to say, whatever is named here.
 */
export const RECORD_RELATED_TYPES: Readonly<Record<string, readonly string[]>> = {
  // A post leads to every kind.
  blog_post: [
    'blog_post_existing',
    'case_study',
    'product_release',
    'podcast',
    'webinar',
    'event',
    'onboarding_guide',
    'customer_interview',
  ],
  case_study: [
    'case_study',
    'blog_post_existing',
    'product_release',
    'webinar',
    'onboarding_guide',
    'customer_interview',
  ],
  product_release: ['product_release', 'blog_post_existing', 'case_study', 'webinar', 'onboarding_guide'],
  // No sibling guides: the page's own "More in <section>" has them.
  onboarding_guide: ['blog_post_existing', 'case_study', 'product_release', 'webinar'],
  // Media stays with media and posts: no releases, case studies or guides on a podcast's page.
  podcast: ['podcast', 'blog_post_existing', 'webinar', 'event'],
  webinar: ['webinar', 'blog_post_existing', 'case_study', 'podcast', 'event', 'onboarding_guide'],
  event: ['event', 'blog_post_existing', 'podcast', 'webinar'],
  // A story leads to other stories and nothing else.
  security_advisory: ['security_advisory'],
  // The internal hubs' pages: only kinds the hub that has the page also has a page for.
  customer_interview: ['customer_interview', 'case_study', 'blog_post_existing'],
  what_i_shipped: ['what_i_shipped', 'how_i_work', ...PEOPLE_HUB_CONTENT],
  how_i_work: ['how_i_work', 'ai_prompt', 'what_i_shipped', ...PEOPLE_HUB_CONTENT],
  ai_prompt: ['ai_prompt', 'how_i_work', 'what_i_shipped', ...PEOPLE_HUB_CONTENT],
  design_doc: ['case_study', 'customer_interview'],
  recorded_call: ['customer_interview', 'case_study'],
};
