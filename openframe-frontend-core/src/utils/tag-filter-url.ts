/**
 * A list filtered by tags, in its address: `?tags=email-security,firewall`. THE one spelling of it, for the badge that
 * links to a list (`EntityTagBadges`) and for every list that reads and writes it.
 */

/** The query parameter that holds the tags, comma-separated slugs. */
export const TAG_FILTER_PARAM = 'tags';

/** The tag slugs of a list's address, each once. */
export function tagSlugsFromUrl(value: string | null | undefined): string[] {
  const slugs = (value ?? '').split(',').map(slug => slug.trim());
  return [...new Set(slugs.filter(Boolean))];
}

/** The tag slugs as the parameter's value. */
export function tagSlugsToUrl(slugs: readonly string[]): string {
  return slugs.join(',');
}

/** The address of a list showing one tag. */
export function tagFilterHref(basePath: string, slug: string): string {
  return `${basePath}?${TAG_FILTER_PARAM}=${slug}`;
}
