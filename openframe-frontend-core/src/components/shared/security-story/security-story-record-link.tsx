'use client';

import Link from '../../../embed-shims/next-link';
import { INLINE_LINK_CLASS } from '../../../utils/security-story-copy';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';

/**
 * A record a story names (a person, a product), linked through the navigation every record's link uses
 * (`useContentCardLink`): the host decides whether it opens in place or on the site that has it.
 */
export function StoryRecordLink({
  name,
  ...record
}: { name: string } & Pick<Parameters<typeof useContentCardLink>[0], 'type' | 'slug' | 'basePath' | 'url'>) {
  const link = useContentCardLink(record);
  return (
    <Link {...link} className={INLINE_LINK_CLASS}>
      {name}
    </Link>
  );
}
