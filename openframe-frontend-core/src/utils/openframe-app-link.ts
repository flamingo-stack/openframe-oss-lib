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

/** The app's route that opens Mingo with a playbook's command written in the message box (`?name=/disk-cleanup`). */
export const MINGO_PLAYBOOK_ROUTE = 'mingo/playbook';

/** Open Mingo with `command` written in its message box. A link never starts a run: the person sends it. */
export function mingoPlaybookLink(command: string, source?: string): string {
  return openFrameAppLink(MINGO_PLAYBOOK_ROUTE, { name: command, source });
}
