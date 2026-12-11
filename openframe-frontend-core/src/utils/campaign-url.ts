import { queryString } from './query-string';

/** The campaign tags a link carries (`utm_*`), named as the analytics tools read them. */
export interface CampaignTags {
  source: string;
  medium: string;
  campaign: string;
  content?: string;
  term?: string;
}

/**
 * THE link with its campaign tags: `url` with `utm_source`, `utm_medium`, `utm_campaign` (and `utm_content`,
 * `utm_term` when given) added to whatever query it already has. A relative address stays relative.
 */
export function withCampaignTags(url: string, tags: CampaignTags): string {
  const search = queryString({
    utm_source: tags.source,
    utm_medium: tags.medium,
    utm_campaign: tags.campaign,
    utm_content: tags.content || undefined,
    utm_term: tags.term || undefined,
  });
  const [beforeHash, hash] = url.split('#', 2);
  const separator = beforeHash.includes('?') ? '&' : '?';
  return `${beforeHash}${separator}${search}${hash !== undefined ? `#${hash}` : ''}`;
}
