import { useEffect, useState } from 'react';

import { formatElapsed } from '../utils/activity-time';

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
    const onVisibility = () => {
      clearInterval(timer);
      if (document.hidden) return;
      tick();
      timer = setInterval(tick, 1000);
    };
    if (!document.hidden) timer = setInterval(tick, 1000);
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [ticking]);
  if (!startedAt || (!running && !endedAt)) return null;
  return formatElapsed((endedAt ? Date.parse(endedAt) : now) - Date.parse(startedAt));
}
