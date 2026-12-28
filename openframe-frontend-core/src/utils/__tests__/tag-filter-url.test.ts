import { describe, expect, it } from 'vitest';
import { TAG_FILTER_PARAM, tagFilterHref, tagSlugsFromUrl, tagSlugsToUrl } from '../tag-filter-url';

describe('a list filtered by tags, in its address', () => {
  it('reads each slug once, without blanks', () => {
    expect(tagSlugsFromUrl(' a, b,,a ')).toEqual(['a', 'b']);
    expect(tagSlugsFromUrl(null)).toEqual([]);
  });

  it("reads back what it writes, and what a badge's link says", () => {
    expect(tagSlugsFromUrl(tagSlugsToUrl(['email-security', 'firewall']))).toEqual(['email-security', 'firewall']);
    expect(tagFilterHref('/blog', 'firewall')).toBe('/blog?tags=firewall');
    const { searchParams } = new URL(tagFilterHref('/blog', 'firewall'), 'https://x.test');
    expect(tagSlugsFromUrl(searchParams.get(TAG_FILTER_PARAM))).toEqual(['firewall']);
  });
});
