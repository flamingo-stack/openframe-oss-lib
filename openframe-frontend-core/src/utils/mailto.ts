import { queryString } from './query-string';
import { withQuery } from './search-params';

/** THE address of an email the reader sends (`mailto:`): who to, the subject and the body, each encoded once here. */
export function mailtoHref({ to = '', subject, body }: { to?: string; subject?: string; body?: string }): string {
  return withQuery(`mailto:${to}`, queryString({ subject, body }));
}
