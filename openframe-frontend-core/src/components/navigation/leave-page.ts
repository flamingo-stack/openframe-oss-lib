'use client';

import { useCallback } from 'react';
import { useRouter } from '../../embed-shims/next-navigation';
import { DEFAULT_RECORD_PARAM, entryUrl, historyEntries, pageOf } from '../../utils/history-entries';

export interface LeavePageOptions {
  /** `to` is the only page to go back to: the control names it ("Back to device details"). Another page behind is not it. */
  exactly?: boolean;
  /** The query param that names the page's record, for a record opened on its list's own path. Default `id`. */
  recordParam?: string;
}

/** The nearest history entry behind that shows another page: the ones this page added for itself are skipped. */
function previousPage(recordParam: string): { steps: number; page: string } | null {
  const history = historyEntries();
  const pageAt = (index: number) => {
    const url = entryUrl(history?.entries[index]?.url);
    return url && pageOf(url, recordParam);
  };
  if (!history) return null;
  const here = pageAt(history.index);
  for (let index = history.index - 1; index >= 0; index--) {
    const page = pageAt(index);
    // An entry the API cannot read is not a page to land on.
    if (page === null) return null;
    if (page !== here) return { steps: history.index - index, page };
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
