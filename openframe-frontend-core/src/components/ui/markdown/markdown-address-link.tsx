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

/** An address of a page, here or on another site. A place on this page (`#x`) and a `mailto:` are the browser's. */
const isPageAddress = (href: string | undefined): href is string => !!href && /^(https?:)?\/\/|^\//i.test(href);

/**
 * A link a person wrote (in an article, a document or a legal page, the preview card of one, a release's documentation
 * link): the link every other one of the app is. The one
 * decision says where it goes and in which tab (`navLinkTarget`), and the one executor follows it
 * (`NavLinkAnchorViaRuntime`), so a page this host has too opens here (`navigation.ownPage`). Outside a runtime there is
 * nothing to route through: the browser follows it, in the tab the same decision names.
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
  authoredRel?: string;
  onClick?: React.MouseEventHandler<HTMLAnchorElement>;
  children?: React.ReactNode;
}): React.ReactElement {
  const runtime = useChatRuntime();
  const isNewTab = isPageAddress(href) && navLinkTarget(runtime, href).isNewTab;
  const rel = renderedLinkRel(authoredRel, isNewTab);
  if (runtime && isPageAddress(href)) {
    return (
      <NavLinkAnchorViaRuntime href={href} className={className} rel={rel}>
        {children}
      </NavLinkAnchorViaRuntime>
    );
  }
  return (
    <Link href={href} className={className} target={isNewTab ? '_blank' : undefined} rel={rel} onClick={onClick}>
      {children}
    </Link>
  );
}
