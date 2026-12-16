import { queryString } from './query-string';
import { withQuery } from './search-params';

/** The scheme the OpenFrame desktop app registers: a link with it opens the app. */
export const OPENFRAME_APP_SCHEME = 'openframe-console';

/**
 * THE link that opens the OpenFrame desktop app at one of its routes (`openframe-console://<route>?<params>`): the
 * download's "Open the app", a story's "Fix with OpenFrame Mingo", and every other place a page hands off to the app.
 * Parameters left undefined are not sent.
 */
export function openFrameAppLink(route: string, params: Record<string, string | undefined> = {}): string {
  return withQuery(`${OPENFRAME_APP_SCHEME}://${route.replace(/^\/+/, '')}`, queryString(params));
}
