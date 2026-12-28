import { useEffect, useState } from 'react';

import { formatElapsed } from '../../../utils/format';

/**
 * The seconds a running row has been at it, ticking; the whole time once it ended. Null until it is worth saying. It is
 * counted from the start, never added up, so the clock rests while the page is hidden and is right the moment it is seen.
 */
export function useElapsed(
  startedAt: string | undefined,
  endedAt: string | undefined,
  running: boolean,
): string | null {
  const [now, setNow] = useState(() => Date.now());
  const ticking = running && startedAt !== undefined;
  useEffect(() => {
    if (!ticking) return undefined;
    let timer: ReturnType<typeof setInterval> | undefined;
    const tick = () => setNow(Date.now());
    const follow = () => {
      clearInterval(timer);
      if (document.hidden) return;
      tick();
      timer = setInterval(tick, 1000);
    };
    // At once, too: the row may have been on screen long before its work began.
    follow();
    document.addEventListener('visibilitychange', follow);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', follow);
    };
  }, [ticking]);
  const missingTimeRange = !startedAt || (!running && !endedAt);
  if (missingTimeRange) return null;
  return formatElapsed((endedAt ? Date.parse(endedAt) : now) - Date.parse(startedAt));
}
