import { describe, expect, it } from 'vitest';

import { withCampaignTags } from '../campaign-url';
import { mailtoHref } from '../mailto';
import { queryString } from '../query-string';

describe('link builders', () => {
  it('encodes a space as %20 and leaves out undefined values', () => {
    expect(queryString({ a: 'x y', b: undefined, c: '/z' })).toBe('a=x%20y&c=%2Fz');
  });

  it('tags a link with its campaign, after any query and before a hash', () => {
    expect(withCampaignTags('/download', { source: 's', medium: 'story', campaign: 'x' })).toBe(
      '/download?utm_source=s&utm_medium=story&utm_campaign=x',
    );
    expect(withCampaignTags('/d?a=1#top', { source: 's', medium: 'm', campaign: 'c', content: 'k' })).toBe(
      '/d?a=1&utm_source=s&utm_medium=m&utm_campaign=c&utm_content=k#top',
    );
  });

  it('writes a mailto with an encoded subject and body', () => {
    expect(mailtoHref({ to: 'a@b.co' })).toBe('mailto:a@b.co');
    expect(mailtoHref({ subject: 'Hi there', body: 'a&b' })).toBe('mailto:?subject=Hi%20there&body=a%26b');
  });
});
