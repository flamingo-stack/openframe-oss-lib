import Link from '../../../embed-shims/next-link';
import { INLINE_LINK_CLASS } from '../../../utils/security-story-copy';
import { safeHref } from '../../chat/utils/compact-card-classes';

/** A named piece of software or tool: a link to its page when it has one (a web address only), else its name. */
export function StoryNamedLink({ name, url }: { name: string; url: string | null }) {
  const href = safeHref(url);
  return href ? (
    <Link className={INLINE_LINK_CLASS} href={href}>
      {name}
    </Link>
  ) : (
    <>{name}</>
  );
}
