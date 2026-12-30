import type { SecurityStoryEditor } from '../../../types/security-story';
import { StoryRecordLink } from './security-story-record-link';

/** A person who worked on a story, by name: a link to their author page, or plain text when they have no public page. */
export function StoryPersonLink({ person }: { person: SecurityStoryEditor }) {
  return person.href && person.slug ? (
    <StoryRecordLink name={person.name} type="author" slug={person.slug} url={person.href} />
  ) : (
    <>{person.name}</>
  );
}
