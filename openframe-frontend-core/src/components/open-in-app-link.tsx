'use client';

import type { ComponentProps, ReactNode } from 'react';

import { useChatRuntime } from '../contexts/chat-runtime-context';
import { useNavLinkViaRuntime } from './chat/nav-link-anchor-via-runtime';
import { newTabAnchorAttrs } from './chat/utils/nav-anchor-props';
import { MingoLink } from './mingo-link';
import { Button } from './ui/button/button';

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
  // A page that mounts no chat runtime (Fae's chat) has no navigation to follow a link with: there it is an ordinary one.
  const hasRuntime = useChatRuntime() !== null;
  if (hasRuntime) return <FollowedLink {...props} />;
  return <LinkLook {...props} linkProps={{ href: props.href, ...newTabAnchorAttrs(true, props.href) }} />;
}

function FollowedLink(props: OpenInAppLinkProps) {
  return <LinkLook {...props} linkProps={useNavLinkViaRuntime({ href: props.href, openIn: 'new-tab' })} />;
}

function LinkLook({
  look = 'mingo',
  linkProps,
  children,
}: OpenInAppLinkProps & { linkProps: ComponentProps<typeof MingoLink>['linkProps'] }) {
  if (look === 'mingo') return <MingoLink linkProps={linkProps}>{children}</MingoLink>;
  return (
    <Button variant="outline" size="small" linkProps={linkProps}>
      {children}
    </Button>
  );
}
