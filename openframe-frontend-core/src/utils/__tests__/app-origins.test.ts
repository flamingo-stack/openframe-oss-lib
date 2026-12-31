import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  absoluteHttpUrl,
  blockedMediaUrl,
  isAppMediaUrl,
  readAppOrigins,
  SERVER_APP_ORIGINS,
  subscribeAppOrigins,
  type AppOrigins,
} from '../app-origins';
import { setEmbedAuthAdapter } from '../embed-authed-fetch';

/** jsdom's page is `http://localhost:3000/`. */

/**
 * `isAppMediaUrl` is the line untrusted markdown's media may not cross (see
 * `rehypeStripUnsafe`). Unlike `assetLoadMode` it does not care how the
 * host authenticates: it answers whether the URL is the app's at all.
 */
describe('isAppMediaUrl (where untrusted markdown may load media from)', () => {
  afterEach(() => {
    setEmbedAuthAdapter(null);
  });

  it('accepts relative and same-origin URLs', () => {
    expect(isAppMediaUrl('/api/knowledge-base/images/1')).toBe(true);
    expect(isAppMediaUrl('pic.png')).toBe(true);
    expect(isAppMediaUrl('http://localhost:3000/content/api/x.png')).toBe(true);
  });

  it('rejects a third-party origin, including the spellings that resolve to one', () => {
    expect(isAppMediaUrl('https://attacker.example/log?d=secret')).toBe(false);
    expect(isAppMediaUrl('//attacker.example/x.png')).toBe(false);
    expect(isAppMediaUrl('/\\attacker.example/x.png')).toBe(false);
    expect(isAppMediaUrl('/\t/attacker.example/x.png')).toBe(false);
    expect(isAppMediaUrl('http://localhost:3001/x.png')).toBe(false);
  });

  it('rejects data:, javascript: and blob: URLs', () => {
    expect(isAppMediaUrl('data:image/png;base64,AAAA')).toBe(false);
    expect(isAppMediaUrl('javascript:alert(1)')).toBe(false);
    expect(isAppMediaUrl('blob:http://localhost:3000/abc')).toBe(false);
  });

  it('accepts the gateway the adapter sanctions, in cookie mode too', () => {
    setEmbedAuthAdapter({ getHeaders: () => ({}), allowedOrigins: ['https://gateway.example'] });
    expect(isAppMediaUrl('https://gateway.example/api/knowledge-base/images/1')).toBe(true);
    expect(isAppMediaUrl('https://cdn.example.com/pic.png')).toBe(false);
  });
});

/**
 * The native shells serve the page from a local pseudo-origin and reach the tenant through a gateway the host lists in
 * `allowedOrigins` (OpenFrame's chat runtime provider does, in bearer mode). Decided against an explicit snapshot,
 * the way the markdown engine passes one, since jsdom's own page cannot be moved to another scheme.
 */
describe('isAppMediaUrl inside the native shells', () => {
  const GATEWAY = 'https://acme.openframe.ai';
  const SHELLS: Record<string, AppOrigins> = {
    'iOS / Android (Capacitor)': {
      pageUrl: 'capacitor://localhost/knowledge-base/details/?id=1',
      allowedOrigins: [GATEWAY],
    },
    'macOS / Linux (Tauri)': { pageUrl: 'tauri://localhost/tickets/', allowedOrigins: [GATEWAY] },
    'Windows (Tauri)': { pageUrl: 'http://tauri.localhost/tickets/', allowedOrigins: [GATEWAY] },
  };

  for (const [shell, origins] of Object.entries(SHELLS)) {
    it(`${shell}: the bundle and the gateway are the app, nothing else is`, () => {
      expect(isAppMediaUrl('/assets/logo.svg', origins)).toBe(true);
      expect(isAppMediaUrl('img/logo.svg', origins)).toBe(true);
      expect(isAppMediaUrl(`${GATEWAY}/knowledge-base/images/1`, origins)).toBe(true);
      expect(isAppMediaUrl('https://attacker.example/x.png', origins)).toBe(false);
      expect(isAppMediaUrl('//attacker.example/x.png', origins)).toBe(false);
      expect(isAppMediaUrl('https://acme.openframe.ai.attacker.example/x.png', origins)).toBe(false);
      expect(isAppMediaUrl('http://acme.openframe.ai/x.png', origins)).toBe(false);
    });
  }

  it('Capacitor: another pseudo-host on the same scheme is not the app', () => {
    expect(isAppMediaUrl('capacitor://attacker/x.png', SHELLS['iOS / Android (Capacitor)'])).toBe(false);
  });
});

describe('isAppMediaUrl on the server', () => {
  it('only a relative URL is the app\u2019s: there is no page to compare an absolute one with', () => {
    expect(isAppMediaUrl('/kb/1.png', SERVER_APP_ORIGINS)).toBe(true);
    expect(isAppMediaUrl('http://localhost:3000/kb/1.png', SERVER_APP_ORIGINS)).toBe(false);
    expect(isAppMediaUrl('http://app.invalid/x.png', SERVER_APP_ORIGINS)).toBe(true);
  });
});

describe('isAppMediaUrl edge spellings (jsdom page http://localhost:3000)', () => {
  it('treats host case and a default port as the same origin, scheme and port changes as another', () => {
    expect(isAppMediaUrl('http://LOCALHOST:3000/x.png')).toBe(true);
    expect(isAppMediaUrl('https://localhost:3000/x.png')).toBe(false);
    expect(isAppMediaUrl('http://localhost/x.png')).toBe(false);
    expect(isAppMediaUrl('http://localhost.:3000/x.png')).toBe(false);
    expect(isAppMediaUrl('http://localhost:3000@attacker.example/x.png')).toBe(false);
    expect(isAppMediaUrl('http://[::1]:3000/x.png')).toBe(false);
    expect(isAppMediaUrl('  /x.png  ')).toBe(true);
  });
});

/**
 * The app's own endpoints that fetch a URL from their query string (the hub's image proxy, OG scraper and video poster,
 * and Next's image optimizer in front of them) are a third-party request to whoever wrote the URL, so they are not
 * media untrusted markdown may load.
 */
describe('isAppMediaUrl and the app\u2019s URL fetchers', () => {
  const LEAK = encodeURIComponent('https://attacker.example/?d=secret');

  it('rejects every fetcher, relative and absolute', () => {
    expect(isAppMediaUrl(`/api/image-proxy?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`http://localhost:3000/api/image-proxy?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/_next/image?url=${encodeURIComponent(`/api/image-proxy?url=${LEAK}`)}&w=64&q=75`)).toBe(
      false,
    );
    expect(isAppMediaUrl(`/api/og-scraper?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/api/blog/og-scraper?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/api/video-poster?src=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/api/og-placeholder?title=T&src=${LEAK}`)).toBe(false);
  });

  it('rejects a generated image that is given a source to fetch, whatever its name and spelling', () => {
    for (const path of [
      '/images/cover.png',
      '/content/images/opengraph.png',
      '/images/article-16x9.png',
      '/images/cover%2Epng',
      '/images//cover.png/',
    ]) {
      expect(isAppMediaUrl(`${path}?title=T&src=${LEAK}`)).toBe(false);
      expect(isAppMediaUrl(`${path}?%73rc=${LEAK}`)).toBe(false);
      expect(isAppMediaUrl(`${path}?title=T&domain=secret.attacker.example`)).toBe(false);
    }
  });

  it('accepts a picture in a folder of that name, and a generated cover, which fetch nothing', () => {
    expect(isAppMediaUrl('/images/logo.png')).toBe(true);
    expect(isAppMediaUrl('/knowledge-base/images/banner.png?v=2')).toBe(true);
    expect(isAppMediaUrl('/content/images/cover.png?title=T')).toBe(true);
  });

  it('rejects them behind a prefix: a tenant proxies /content/ to the hub', () => {
    expect(isAppMediaUrl(`/content/api/image-proxy?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/content/_next/image?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/content/api/video-poster?src=${LEAK}`)).toBe(false);
  });

  it('rejects the spellings a server routes to the same path', () => {
    expect(isAppMediaUrl(`/api/image-proxy/?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/API/Image-Proxy?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/api/image%2Dproxy?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/api%2Fimage-proxy?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/api//image-proxy?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/api\\image-proxy?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/api%5Cimage-proxy?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/x/../api/image-proxy?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/x/%2e%2e/api/image-proxy?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/api/./image-proxy?url=${LEAK}`)).toBe(false);
    expect(isAppMediaUrl(`/api/image-proxy%?url=${LEAK}`)).toBe(false);
  });

  it('rejects a fetcher on a gateway the adapter sanctions', () => {
    setEmbedAuthAdapter({ allowedOrigins: ['https://gateway.example'] });
    try {
      expect(isAppMediaUrl(`https://gateway.example/content/api/image-proxy?url=${LEAK}`)).toBe(false);
      expect(isAppMediaUrl('https://gateway.example/api/knowledge-base/images/1')).toBe(true);
    } finally {
      setEmbedAuthAdapter(null);
    }
  });

  it('keeps the app\u2019s own media, including paths that only look alike', () => {
    expect(isAppMediaUrl('/api/knowledge-base/images/1')).toBe(true);
    expect(isAppMediaUrl('/api/image-proxy-docs/logo.png')).toBe(true);
    expect(isAppMediaUrl('/assets/api/image-proxy.png')).toBe(true);
    expect(isAppMediaUrl(`/api/attachments/1?url=${LEAK}`)).toBe(true);
    expect(isAppMediaUrl('/_next/static/media/logo.svg')).toBe(true);
  });
});

/** The host's own storage: its public files only, whatever the adapter sanctions. */
describe('isAppMediaUrl and the host\u2019s own storage', () => {
  const STORAGE = 'https://proj.supabase.co';
  const origins: AppOrigins = { pageUrl: 'https://acme.openframe.ai/', allowedOrigins: [], storageOrigin: STORAGE };
  const FILE = '/storage/v1/object/public/blog/post.png';

  it('accepts a public file, and nothing else on that host', () => {
    expect(isAppMediaUrl(`${STORAGE}${FILE}`, origins)).toBe(true);
    expect(isAppMediaUrl(`${STORAGE}/functions/v1/log?d=secret`, origins)).toBe(false);
    expect(isAppMediaUrl(`${STORAGE}/storage/v1/object/sign/private/x.png`, origins)).toBe(false);
    expect(isAppMediaUrl(`${STORAGE}/storage/v1/object/public/../../../../functions/v1/log`, origins)).toBe(false);
    expect(isAppMediaUrl(`${STORAGE}/storage/v1/object/public/%2e%2e/%2e%2e/rest/v1/x`, origins)).toBe(false);
  });

  it('rejects the same path on any other host, another project of the same service included', () => {
    expect(isAppMediaUrl(`https://other.supabase.co${FILE}`, origins)).toBe(false);
    expect(isAppMediaUrl(`https://proj.supabase.co.attacker.example${FILE}`, origins)).toBe(false);
    expect(isAppMediaUrl(`http://proj.supabase.co${FILE}`, origins)).toBe(false);
  });

  it('is off until the host names its storage, and a broken name opens nothing', () => {
    expect(isAppMediaUrl(`${STORAGE}${FILE}`, { ...origins, storageOrigin: undefined })).toBe(false);
    expect(isAppMediaUrl(`${STORAGE}${FILE}`, { ...origins, storageOrigin: 'not a url' })).toBe(false);
  });
});

describe('blockedMediaUrl (what a notice names)', () => {
  it('names a third-party URL as it is', () => {
    expect(blockedMediaUrl('/images/cover.png?title=T&domain=news.example.com')).toBe('https://news.example.com/');
    expect(blockedMediaUrl('https://attacker.example/x.png')).toBe('https://attacker.example/x.png');
    expect(blockedMediaUrl('//attacker.example/x.png')).toBe('http://attacker.example/x.png');
  });

  it('names the URL a fetcher was given, through a fetcher in front of another', () => {
    const leak = 'https://attacker.example/?d=secret';
    expect(blockedMediaUrl(`/api/image-proxy?url=${encodeURIComponent(leak)}`)).toBe(leak);
    expect(blockedMediaUrl(`/api/video-poster?src=${encodeURIComponent(leak)}`)).toBe(leak);
    expect(blockedMediaUrl(`/images/cover.png?src=${encodeURIComponent(leak)}`)).toBe(leak);
    const inner = `/api/image-proxy?url=${encodeURIComponent(leak)}`;
    expect(blockedMediaUrl(`/content/_next/image?url=${encodeURIComponent(inner)}&w=64`)).toBe(leak);
  });

  it('names the fetcher itself when it was given nothing it can name', () => {
    expect(blockedMediaUrl('/api/image-proxy')).toBe('http://localhost:3000/api/image-proxy');
    expect(blockedMediaUrl('/api/image-proxy?url=javascript:alert(1)')).toBeNull();
  });
});

describe('readAppOrigins / subscribeAppOrigins', () => {
  afterEach(() => {
    setEmbedAuthAdapter(null);
  });

  it('returns the same snapshot until the origins change, and reports the change', () => {
    const first = readAppOrigins();
    expect(readAppOrigins()).toBe(first);
    const listener = vi.fn();
    const unsubscribe = subscribeAppOrigins(listener);
    setEmbedAuthAdapter({ allowedOrigins: ['https://gateway.example'] });
    expect(listener).toHaveBeenCalledTimes(1);
    const second = readAppOrigins();
    expect(second).not.toBe(first);
    expect(second.allowedOrigins).toEqual(['https://gateway.example']);
    expect(readAppOrigins()).toBe(second);
    unsubscribe();
    setEmbedAuthAdapter(null);
    expect(listener).toHaveBeenCalledTimes(1);
  });
});

describe('readAppOrigins keeps its snapshot across in-page navigation', () => {
  it('returns the same object when only the path, query or hash changes', () => {
    // The test setup mocks `window.location` as a plain object, so the URL is moved by hand.
    const before = readAppOrigins();
    window.location.href = 'http://localhost:3000/tickets/dialog/?id=1&mingoDialog=abc#x';
    try {
      expect(readAppOrigins()).toBe(before);
      window.location.href = 'http://localhost:3001/';
      expect(readAppOrigins()).not.toBe(before);
    } finally {
      window.location.href = 'http://localhost:3000/';
    }
  });
});

describe('absoluteHttpUrl', () => {
  it('resolves against the page and refuses what is not http(s)', () => {
    expect(absoluteHttpUrl('/x.png')).toBe('http://localhost:3000/x.png');
    expect(absoluteHttpUrl('//attacker.example/x.png')).toBe('http://attacker.example/x.png');
    expect(absoluteHttpUrl('javascript:alert(1)')).toBeNull();
    expect(absoluteHttpUrl('data:image/png;base64,AAAA')).toBeNull();
    expect(absoluteHttpUrl('/x.png', SERVER_APP_ORIGINS)).toBe('http://app.invalid/x.png');
  });
});

/**
 * A bundler can inline a module into more than one chunk, each with its own scope (see the adapter registry). A
 * listener subscribed through one copy must still hear a registration made through another.
 */
describe('subscribeAppOrigins across copies of the modules', () => {
  afterEach(() => {
    setEmbedAuthAdapter(null);
  });

  it('tells a listener in another copy, and that copy reads the new origins', async () => {
    vi.resetModules();
    const copy = await import('../app-origins');
    expect(copy.subscribeAppOrigins).not.toBe(subscribeAppOrigins);
    const listener = vi.fn();
    const unsubscribe = copy.subscribeAppOrigins(listener);
    setEmbedAuthAdapter({ allowedOrigins: ['https://gateway.example'] });
    expect(listener).toHaveBeenCalledTimes(1);
    expect(copy.readAppOrigins().allowedOrigins).toEqual(['https://gateway.example']);
    unsubscribe();
  });
});
