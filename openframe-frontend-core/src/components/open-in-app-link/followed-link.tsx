'use client';

import { useNavLinkViaRuntime } from '../chat/nav-link-anchor-via-runtime';
import { LinkLook } from './link-look';
import type { OpenInAppLinkProps } from './open-in-app-link';

/** The link through the host's own navigation. Only under a chat runtime, which the hook needs. */
export function FollowedLink(props: OpenInAppLinkProps) {
  return <LinkLook {...props} linkProps={useNavLinkViaRuntime({ href: props.href, openIn: 'new-tab' })} />;
}
