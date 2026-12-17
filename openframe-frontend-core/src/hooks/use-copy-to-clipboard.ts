'use client';

import { useCallback, useEffect, useRef, useState } from 'react';
import { type ClipboardValue, writeClipboard } from '../utils/clipboard';
import { useToast } from './use-toast';

/** What a copy says. Set once on the hook, or per copy (one component copying a user and a password names each). */
export interface CopyToClipboardWords {
  successTitle?: string;
  successDescription?: string;
  errorTitle?: string;
  errorDescription?: string;
}

interface UseCopyToClipboardOptions extends CopyToClipboardWords {
  resetDelay?: number;
}

/**
 * Copy with a toast and a short-lived `copied` flag, through THE clipboard writer (`writeClipboard`). `copy` takes text
 * or text still being read, and answers whether it was copied. When the value could not be read, the toast says that
 * value's own error (a server's reason, for one); when the browser refused, it says `errorDescription`.
 */
export function useCopyToClipboard({
  successTitle = 'Copied',
  successDescription = 'Copied to clipboard',
  errorTitle = 'Copy failed',
  errorDescription = 'Could not copy to clipboard',
  resetDelay = 2000,
}: UseCopyToClipboardOptions = {}) {
  const { toast } = useToast();
  const [copied, setCopied] = useState(false);
  /** The pending reset of `copied`: replaced by the next copy, cleared when the component goes. */
  const resetTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  /** Set once the component is gone, so a copy the clipboard answers after that updates nothing. */
  const unmounted = useRef(false);

  useEffect(() => {
    unmounted.current = false;
    return () => {
      unmounted.current = true;
      if (resetTimer.current !== null) {
        clearTimeout(resetTimer.current);
        resetTimer.current = null;
      }
    };
  }, []);

  const copy = useCallback(
    async (value: ClipboardValue, words: CopyToClipboardWords = {}): Promise<boolean> => {
      const said = { successTitle, successDescription, errorTitle, errorDescription, ...words };
      try {
        await writeClipboard(value);
      } catch (error) {
        const unread =
          typeof value !== 'string' &&
          (await value.then(
            () => false,
            () => true,
          ));
        const reason = unread && error instanceof Error && error.message ? error.message : said.errorDescription;
        toast({ title: said.errorTitle, description: reason, variant: 'destructive' });
        return false;
      }
      toast({ title: said.successTitle, description: said.successDescription, variant: 'success' });
      // The copy landed either way; the toast is global. The state belongs to a component that may have gone while
      // the clipboard answered, and a timer scheduled now would outlive its cleanup.
      if (unmounted.current) return true;
      setCopied(true);
      if (resetTimer.current !== null) clearTimeout(resetTimer.current);
      resetTimer.current = setTimeout(() => {
        resetTimer.current = null;
        if (!unmounted.current) setCopied(false);
      }, resetDelay);
      return true;
    },
    [successTitle, successDescription, errorTitle, errorDescription, resetDelay, toast],
  );

  return { copy, copied };
}
