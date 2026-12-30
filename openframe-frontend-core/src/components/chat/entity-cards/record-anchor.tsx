'use client';

import { type AnchorHTMLAttributes, forwardRef, type ReactNode } from 'react';
import Link from '../../../embed-shims/next-link';
import type { RecordLinkTarget } from '../utils/card-destination';
import { newTabAnchorAttrs } from '../utils/nav-anchor-props';
import { RecordNavWrap } from './record-nav-wrap';

/**
 * A record's link: the anchor every surface that opens a record draws (a citation, a row of the sources strip, a chip in
 * a sentence, a search result), over the destination `resolveRecordDestination` answered. The card's own click router
 * (`RecordNavWrap`) routes the primary click with the destination's `hostRoute`, so a route of the host's own stays on
 * the host in every mode, embed included; the anchor's `target`/`rel` carry the same new-tab decision. The ref and any
 * other anchor attributes reach the `<a>`, so a menu row can be the anchor itself (`DropdownMenuItem asChild`).
 */
export const RecordAnchor = forwardRef<
  HTMLAnchorElement,
  Omit<AnchorHTMLAttributes<HTMLAnchorElement>, 'href' | 'target' | 'rel'> & {
    destination: RecordLinkTarget;
    ariaLabel?: string;
    ariaHidden?: boolean;
    children: ReactNode;
  }
>(function RecordAnchorLink({ destination, ariaLabel, ariaHidden, children, ...anchorProps }, ref) {
  const { url, targetPlatform, path, hostRoute, isNewTab } = destination;
  return (
    <RecordNavWrap href={url} path={path} targetPlatform={targetPlatform} isNewTab={isNewTab} hostRoute={hostRoute}>
      <Link
        ref={ref}
        {...anchorProps}
        href={url}
        aria-label={ariaLabel ?? anchorProps['aria-label']}
        aria-hidden={ariaHidden || anchorProps['aria-hidden'] || undefined}
        {...newTabAnchorAttrs(isNewTab, url, targetPlatform)}
      >
        {children}
      </Link>
    </RecordNavWrap>
  );
});
