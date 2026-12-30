'use client';

import { useEffect } from 'react';

/** Drawn as an error boundary's fallback: tells the record field around it that its list failed. */
export function RecordListFailed({ onFailed }: { onFailed: () => void }) {
  useEffect(onFailed, [onFailed]);
  return null;
}
