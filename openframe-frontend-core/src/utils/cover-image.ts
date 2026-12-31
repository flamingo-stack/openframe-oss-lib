/**
 * THE generated cover of a record that has no picture of its own: the hub draws whose it is (the site's logo and
 * name, or those of the website it names), never its title: a cover always stands beside the title. Every card and page builds that address here;
 * none writes one.
 *
 *     <images>/cover.png?title=…          1200 x 630
 *     <images>/cover-square.png?title=…   1024 x 1024, for a small square slot: the site's logo alone
 *
 * `<images>` is the hub's folder of generated images, where the host reaches it:
 *   1. `endpoints.imagesUrl`, when the host states it;
 *   2. beside the image proxy the host already states (`/content/api/image-proxy` is served with `/content/images`);
 *   3. `/images`, on the hub itself.
 *
 * Whose card it is (logo, name, colours) is the server's to say, from the site that serves it: nothing is stated here. An
 * image that cannot be loaded falls back in the card (`onError`). A Next host that states `images.localPatterns` lists the
 * folder there, beside its image proxy.
 */

/** The slice of `ChatRuntime.endpoints` this module needs. */
export interface CoverImageEndpoints {
  /** The folder of the hub's generated images, with no slash at its end. */
  imagesUrl?: string;
  /** The hub's image proxy: the folder is beside the API it belongs to. */
  imageProxyUrlPrefix?: string;
}

export interface BuildCoverImageOptions {
  /** Whose name stands on the cover, when it is not the site's own. Skipped when empty. */
  site?: string;
  /** The host of that name's website (`news.example.com`): the cover takes its logo and colour. Skipped when empty. */
  domain?: string | null;
  /** `wide` (the default), or `square` for a small square slot. */
  aspect?: 'wide' | 'square';
}

/** The folder on the hub itself. */
const IMAGES_PATH = '/images';
const COVER_FILE: Record<NonNullable<BuildCoverImageOptions['aspect']>, string> = {
  wide: 'cover.png',
  square: 'cover-square.png',
};

/** The proxy's route and everything after it: what is left is where the host reaches the hub. */
const IMAGE_PROXY_ROUTE = /(?:\/api)?\/image-proxy(?:[?/].*)?$/;

function imagesFolder(endpoints?: CoverImageEndpoints | null): string {
  if (endpoints?.imagesUrl) return endpoints.imagesUrl;
  const proxy = endpoints?.imageProxyUrlPrefix;
  return proxy && IMAGE_PROXY_ROUTE.test(proxy) ? proxy.replace(IMAGE_PROXY_ROUTE, IMAGES_PATH) : IMAGES_PATH;
}

/** The address of a record's generated cover. Pure: server and browser build the same one. */
export function buildCoverImageUrl(
  endpoints: CoverImageEndpoints | null | undefined,
  title: string,
  { site, domain, aspect = 'wide' }: BuildCoverImageOptions = {},
): string {
  const params = new URLSearchParams({ title });
  if (site) params.set('site', site);
  if (domain) params.set('domain', domain);
  return `${imagesFolder(endpoints)}/${COVER_FILE[aspect]}?${params.toString()}`;
}
