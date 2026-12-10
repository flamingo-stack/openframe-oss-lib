import type { ReactNode } from 'react';

import { cn } from '../../../utils/cn';
import { AppWindowFrame } from '../../ui/app-window-frame';
import { MINGO, MINGO_RUN_FILL_HOST_CLASS, mingoRunFrameClass } from './security-story-mingo-script';

/** Mingo's window in its host: on its own, or on the host's box when it fills it (`fill`). */
export function SecurityStoryMingoFrame({
  fill,
  className,
  children,
}: {
  fill?: boolean;
  className?: string;
  children: ReactNode;
}) {
  const frame = (
    <AppWindowFrame agent={MINGO} title="Mingo" className={cn(mingoRunFrameClass(fill), !fill && className)}>
      {children}
    </AppWindowFrame>
  );
  return fill ? <div className={cn(MINGO_RUN_FILL_HOST_CLASS, className)}>{frame}</div> : frame;
}
