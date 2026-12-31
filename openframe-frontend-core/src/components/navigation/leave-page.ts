'use client';

import { useCallback } from 'react';
import { useRouter } from '../../embed-shims/next-navigation';
import { DEFAULT_RECORD_PARAM, entriesBehind, entryUrl, historyEntries, pageOf } from '../../utils/history-entries';

export interface LeavePageOptions {
  /** `to` is the only page to go back to: the control names it ("Back to device details"). Another page behind is not it. */
  exactly?: boolean;
  /** The query param that names the page's record, for a record opened on its list's own path. Default `id`. */
  recordParam?: string;
}

/** The nearest history entry behind that shows another page: the ones this page added for itself are skipped. */
function previousPage(recordParam: string): { steps: number; page: string } | null {
  const history = historyEntries();
  if (!history) return null;
  for (const { url, steps, isHere } of entriesBehind(history, window.location.href, recordParam)) {
    if (!isHere) return { steps, page: pageOf(url, recordParam) };
  }
  return null;
}

/**
 * THE way out of a page that is done with: Cancel, a save, a record just deleted, a session that ended. It goes back in
 * history to the page this one was opened over, as the user left it, so the browser's Back does not open this page again.
 * With no page behind (a link opened directly), or in a browser that does not list its history, `to` takes its place.
 */
export function leavePage(
  router: { replace: (href: string) => void },
  to: string,
  { exactly = false, recordParam = DEFAULT_RECORD_PARAM }: LeavePageOptions = {},
): void {
  const previous = previousPage(recordParam);
  const target = exactly ? entryUrl(to, window.location.href) : null;
  if (!previous || (exactly && (!target || previous.page !== pageOf(target, recordParam)))) router.replace(to);
  else window.history.go(-previous.steps);
}

/** `leavePage` as a control's handler. */
export function useLeavePage(to: string, { exactly, recordParam }: LeavePageOptions = {}): () => void {
  const router = useRouter();
  return useCallback(() => leavePage(router, to, { exactly, recordParam }), [router, to, exactly, recordParam]);
}
