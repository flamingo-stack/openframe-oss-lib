'use client';

import Link from '../../../embed-shims/next-link';
import type { SecurityStoryEditor } from '../../../types/security-story';
import { INLINE_LINK_CLASS } from '../../../utils/security-story-copy';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';

/** Where author pages live on the site that has them: the address used when no host composes one. */
const AUTHOR_BASE_PATH = '/authors';

function PersonPageLink({ name, slug, url }: { name: string; slug: string; url: string }) {
  const link = useContentCardLink({ type: 'author', slug, basePath: AUTHOR_BASE_PATH, url });
  return (
    <Link {...link} className={INLINE_LINK_CLASS}>
      {name}
    </Link>
  );
}

/**
 * A person who worked on a story, by name: a link to their author page through the navigation every record's link uses
 * (`useContentCardLink`), so the host decides whether it is a page of its own or opens on the site that has it. Plain
 * text for a person with no public page.
 */
export function StoryPersonLink({ person }: { person: SecurityStoryEditor }) {
  return person.href && person.slug ? (
    <PersonPageLink name={person.name} slug={person.slug} url={person.href} />
  ) : (
    <>{person.name}</>
  );
}
