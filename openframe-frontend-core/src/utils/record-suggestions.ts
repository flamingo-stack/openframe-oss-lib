/**
 * How much a record's page suggests at its end: the counts and the kinds. One owner for the page that draws the
 * sections, the request it makes, its loading state and a host that reads the suggestions on its server (the hub), so
 * the four never disagree. Pure and server-safe.
 */

/** Records of the page's own kind. At most a list's page (`GROUP_PAGE_SIZE`), so no pager appears. */
export const RELATED_SAME_TYPE_COUNT = 10;

/** Records of every other kind. */
export const RELATED_OTHER_TYPES_COUNT = 3;

/** Questions of the record's FAQ block. */
export const RECORD_FAQ_COUNT = 10;

/** A record page the library draws itself, by its type. */
export type SharedRecordType = 'product_release' | 'onboarding_guide' | 'security_advisory';

/** The kinds each of those pages suggests, its own first. */
export const SHARED_RECORD_RELATED_TYPES: Readonly<Record<SharedRecordType, readonly string[]>> = {
  product_release: ['product_release', 'blog_post_existing', 'case_study', 'webinar', 'onboarding_guide'],
  // No sibling guides: the page's own "More in <section>" has them.
  onboarding_guide: ['blog_post_existing', 'case_study', 'product_release', 'webinar'],
  // A story leads to other stories and nothing else.
  security_advisory: ['security_advisory'],
};
