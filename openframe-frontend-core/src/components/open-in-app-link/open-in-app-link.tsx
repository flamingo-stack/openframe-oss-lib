'use client';

import type { ReactNode } from 'react';

import { useChatRuntime } from '../../contexts/chat-runtime-context';
import { navLinkTarget, newTabAnchorAttrs } from '../chat/utils/nav-anchor-props';
import { FollowedLink } from './followed-link';
import { LinkLook } from './link-look';

export interface OpenInAppLinkProps {
  /** An open link (`appLink`). Any other address of the web is opened the same way. */
  href: string;
  /** `mingo`: the assistant's quiet link. `button`: a small outlined button, for a card. */
  look?: 'mingo' | 'button';
  children: ReactNode;
}

/**
 * THE link that opens OpenFrame. The address says what to open, so nothing here depends on the person's system or
 * screen: the phone's app takes the link, else the launch page finds the desktop app or the web. It opens in a new tab,
 * which keeps the page it was pressed on, and through the host's own navigation, so inside OpenFrame it opens in place.
 */
export function OpenInAppLink(props: OpenInAppLinkProps) {
  // A page that mounts no chat runtime (Fae's chat) has no navigation to follow a link with: there it is an ordinary one,
  // whose tab the one navigation decision still names.
  const hasRuntime = useChatRuntime() !== null;
  if (hasRuntime) return <FollowedLink {...props} />;
  const { href, isNewTab } = navLinkTarget(null, props.href, null, { openIn: 'new-tab' });
  return <LinkLook {...props} linkProps={{ href, ...newTabAnchorAttrs(isNewTab, href) }} />;
}
