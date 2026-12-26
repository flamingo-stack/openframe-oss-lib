import type { SecurityStoryEditor } from '../../../types/security-story';
import { StoryRecordLink } from './security-story-record-link';

/** Where author pages live on the site that has them: the address used when no host composes one. */
const AUTHOR_BASE_PATH = '/authors';

/** A person who worked on a story, by name: a link to their author page, or plain text when they have no public page. */
export function StoryPersonLink({ person }: { person: SecurityStoryEditor }) {
  return person.href && person.slug ? (
    <StoryRecordLink
      name={person.name}
      type="author"
      slug={person.slug}
      basePath={AUTHOR_BASE_PATH}
      url={person.href}
    />
  ) : (
    <>{person.name}</>
  );
}
