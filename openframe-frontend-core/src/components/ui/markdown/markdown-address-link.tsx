'use client';

import type React from 'react';
import { useChatRuntime } from '../../../contexts/chat-runtime-context';
import Link from '../../../embed-shims/next-link';
import { renderedLinkRel } from '../../../utils/markdown-link';
import { NavLinkAnchorViaRuntime } from '../../chat/nav-link-anchor-via-runtime';
import { navLinkTarget } from '../../chat/utils/nav-anchor-props';

/** A link in rendered text: the accent, underlined from the left on hover. */
export const MARKDOWN_LINK_CLASS =
  "relative text-ods-accent no-underline transition-colors duration-200 after:absolute after:-bottom-0.5 after:left-0 after:h-0.5 after:w-0 after:bg-ods-accent after:transition-all after:duration-300 after:content-[''] hover:after:w-full";

/**
 * A link written in a text. One that names a page this host has too (the Privacy Policy, the Trust Center:
 * `navigation.ownPage`) opens it here, through the link every other link of the app is (`NavLinkAnchorViaRuntime`). Any
 * other address opens as it always did: another site in a new tab, a place on this page or this site in this one.
 */
export function MarkdownAddressLink({
  href,
  className,
  authoredRel,
  onClick,
  children,
}: {
  href: string | undefined;
  className: string;
  /** The author's SEO tokens (`<a rel="nofollow">`, the editor's Nofollow choice) are kept; every other authored token is
   *  dropped, and a new-tab link always gets noopener noreferrer. */
  authoredRel: string | undefined;
  onClick?: React.MouseEventHandler<HTMLAnchorElement>;
  children?: React.ReactNode;
}): React.ReactElement {
  const runtime = useChatRuntime();
  if (href && runtime && navLinkTarget(runtime, href).hostRoute) {
    return (
      <NavLinkAnchorViaRuntime href={href} className={className} rel={renderedLinkRel(authoredRel, false)}>
        {children}
      </NavLinkAnchorViaRuntime>
    );
  }
  const elsewhere = href?.startsWith('http') ?? false;
  return (
    <Link
      href={href}
      className={className}
      target={elsewhere ? '_blank' : undefined}
      rel={renderedLinkRel(authoredRel, elsewhere)}
      onClick={onClick}
    >
      {children}
    </Link>
  );
}
