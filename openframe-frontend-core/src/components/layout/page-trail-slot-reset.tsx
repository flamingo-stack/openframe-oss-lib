'use client';

import type { ReactNode } from 'react';
import { PageTrailSlotContext } from './page-trail-slot';

/**
 * For window chrome opened from inside a column (a modal, a drawer): a page title in it
 * keeps its own trail. Context crosses a portal.
 */
export function PageTrailSlotReset({ children }: { children: ReactNode }) {
  return <PageTrailSlotContext.Provider value={null}>{children}</PageTrailSlotContext.Provider>;
}
