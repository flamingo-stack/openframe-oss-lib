import { describe, expect, it } from 'vitest';
import { buildCoverImageUrl } from '../cover-image';

describe("a record's generated cover", () => {
  it('is in the folder beside the image proxy the host states, wherever it reaches the hub', () => {
    const at = (imageProxyUrlPrefix?: string) => buildCoverImageUrl({ imageProxyUrlPrefix }, 'T');
    expect(at('/api/image-proxy')).toBe('/images/cover.png?title=T');
    expect(at('/content/api/image-proxy')).toBe('/content/images/cover.png?title=T');
    expect(at('https://tenant.example/content/api/image-proxy?url=')).toBe(
      'https://tenant.example/content/images/cover.png?title=T',
    );
    expect(at()).toBe('/images/cover.png?title=T');
    // Only the route itself, never a name that merely contains it.
    expect(at('/my-image-proxy-cdn')).toBe('/images/cover.png?title=T');
  });

  it('is where the host says, when it says', () => {
    expect(
      buildCoverImageUrl({ imagesUrl: 'https://hub.example/images', imageProxyUrlPrefix: '/x/image-proxy' }, 'T'),
    ).toBe('https://hub.example/images/cover.png?title=T');
  });

  it('is square for a small slot, and names another site when asked', () => {
    expect(buildCoverImageUrl(null, 'A & B', { aspect: 'square', site: 'github.com' })).toBe(
      '/images/cover-square.png?title=A+%26+B&site=github.com',
    );
    expect(buildCoverImageUrl(null, 'T', { site: 'GitHub', outlet: 'github.com' })).toBe(
      '/images/cover.png?title=T&site=GitHub&outlet=github.com',
    );
  });
});
