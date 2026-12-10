import Link from '../../../embed-shims/next-link';
import { INLINE_LINK_CLASS } from '../../../types/security-story';

/** A named piece of software or tool: a link to its page when it has one, else its name. */
export function StoryNamedLink({ name, url }: { name: string; url: string | null }) {
  return url ? (
    <Link className={INLINE_LINK_CLASS} href={url}>
      {name}
    </Link>
  ) : (
    <>{name}</>
  );
}
