/**
 * The kinds of content a list of references is grouped by: each kind's heading and place in the order. ONE table for
 * the related-content section, an author's page and the hub's investor emails. Server-safe.
 *
 * A new kind is one entry. The hub derives the kinds it may suggest from these keys: one that does not resolve to a
 * source of its own there is left out, with an error in the log.
 */

export interface ContentRefGroupConfig {
  label: string;
  order: number;
}

export const CONTENT_REF_GROUPS: Record<string, ContentRefGroupConfig> = {
  investor_update: { label: 'Investor Updates', order: 1 },
  product_release: { label: 'Product Releases', order: 2 },
  podcast: { label: 'Podcasts', order: 3 },
  webinar: { label: 'Webinars', order: 4 },
  case_study: { label: 'Case Studies', order: 5 },
  event: { label: 'Events', order: 6 },
  blog_post_existing: { label: 'Blog Posts', order: 7 },
  customer_interview: { label: 'Customer Interviews', order: 8 },
  onboarding_guide: { label: 'Onboarding Guides', order: 9 },
  what_i_shipped: { label: 'What I Shipped', order: 10 },
  how_i_work: { label: 'How I Work', order: 11 },
  ai_prompt: { label: 'Squawkbox', order: 12 },
  security_advisory: { label: 'Security stories', order: 13 },
};

/** Human-readable label for a content_ref `type`. Returns null when the type
 *  isn't registered — caller decides the fallback. Use `getContentRefLabelOrTitleCase`
 *  to get a consistent title-cased fallback across all surfaces. */
export function getContentRefLabel(type: string): string | null {
  return CONTENT_REF_GROUPS[type]?.label ?? null;
}

/** Resolved label with a single shared fallback shape — title-cased version
 *  of the raw type string for any unregistered type. Both RelatedContentSection
 *  AND the investor-email builder consume this so cross-surface label rendering
 *  for unregistered types is identical (no drift between "podcast guest" and
 *  "Podcast Guest"). */
export function getContentRefLabelOrTitleCase(type: string): string {
  return CONTENT_REF_GROUPS[type]?.label ?? type.replace(/_/g, ' ').replace(/\b\w/g, ch => ch.toUpperCase());
}

/** Sort a set of present content_ref types into the canonical group order
 *  (registered types first in CONTENT_REF_GROUPS `order`, then unregistered
 *  types appended in insertion order). Used by RelatedContentSection AND the
 *  investor-email builder so cross-surface ordering stays identical. */
export function orderContentRefTypes(present: Iterable<string>): string[] {
  const presentSet = new Set(present);
  const registeredInOrder = Object.entries(CONTENT_REF_GROUPS)
    .sort(([, a], [, b]) => a.order - b.order)
    .map(([type]) => type)
    .filter(type => presentSet.has(type));
  const unregistered = [...presentSet].filter(type => !CONTENT_REF_GROUPS[type]);
  return [...registeredInOrder, ...unregistered];
}

/** Rows on one page of a group (`EntityList`). At least the hub's largest suggestion fill (`RELATED_SAME_TYPE_COUNT`),
 *  so a page's suggestions never need a pager. Server-safe, so a server page can read a group's first page. */
export const GROUP_PAGE_SIZE = 12;
