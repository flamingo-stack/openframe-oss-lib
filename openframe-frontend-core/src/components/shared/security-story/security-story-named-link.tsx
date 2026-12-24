import Link from '../../../embed-shims/next-link';
import { INLINE_LINK_CLASS } from '../../../utils/security-story-copy';
import { safeHref } from '../../chat/utils/compact-card-classes';
import { navLinkTarget, newTabAnchorAttrs } from '../../chat/utils/nav-anchor-props';

/** A named person, piece of software or tool: a link to its page when it has one (another site's in a new tab), else its name. */
export function StoryNamedLink({ name, url }: { name: string; url: string | null }) {
  const href = safeHref(url);
  return href ? (
    <Link className={INLINE_LINK_CLASS} href={href} {...newTabAnchorAttrs(navLinkTarget(null, href).isNewTab, href)}>
      {name}
    </Link>
  ) : (
    <>{name}</>
  );
}
