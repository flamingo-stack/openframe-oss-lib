'use client';

import type { RefObject } from 'react';

import { useContentMdUp } from '../../../hooks/ui/use-content-breakpoint';
import { useHeaderHeight } from '../../../hooks/ui/use-header-height';
import { useBetweenAnchors } from '../../ui/sticky-action-bar';

/**
 * Whether a story page's phone bottom bar shows: on a phone-width content area, past the meta row and before the fix
 * card. Once the card is reached the bar is gone for good, so the action is never shown twice and the bar never covers
 * the article's end.
 */
export function useSecurityStoryPhoneBar({
  metaRef,
  railRef,
}: {
  metaRef: RefObject<HTMLDivElement | null>;
  railRef: RefObject<HTMLDivElement | null>;
}): boolean {
  // The meta row counts as passed once it is under the site header, at the height the header has here.
  const headerBottom = useHeaderHeight(undefined, { stuckOnly: true });
  const beforeRail = useBetweenAnchors({ after: metaRef, before: railRef, topOffset: headerBottom });
  const contentMdUp = useContentMdUp();
  return contentMdUp === false && beforeRail;
}
