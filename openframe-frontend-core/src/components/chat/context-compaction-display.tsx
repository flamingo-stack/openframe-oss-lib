'use client';

import { forwardRef } from 'react';

import { ActivityRow } from './activity-row';
import type { ContextCompactionDisplayProps } from './types';

const ContextCompactionDisplay = forwardRef<HTMLDivElement, ContextCompactionDisplayProps>(
  ({ className, status, ...props }, ref) => (
    <div ref={ref} className={className} {...props}>
      {status === 'started' ? (
        <ActivityRow state="running" label="Context limit reached. Summarizing earlier messages." />
      ) : (
        <ActivityRow label="Earlier context summarized." />
      )}
    </div>
  ),
);

ContextCompactionDisplay.displayName = 'ContextCompactionDisplay';

export { ContextCompactionDisplay };
