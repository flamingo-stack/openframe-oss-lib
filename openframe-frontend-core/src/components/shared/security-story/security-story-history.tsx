import Link from '../../../embed-shims/next-link';
import type { SecurityStory } from '../../../types/security-story';
import { HOW_WE_CHECK, INLINE_LINK_CLASS } from '../../../utils/security-story-copy';
import { safeHref } from '../../chat/utils/compact-card-classes';
import { Timeline, type TimelineEvent } from '../../ui/timeline';
import { P } from '../../ui/typography';
import { StoryPersonLink } from './security-story-person-link';

/**
 * How the story was made (with the host's page on how stories are checked), who edited and checked it, and what changed
 * since it was published, on THE timeline every history draws (a person's activity on their profile, the desk's history
 * of the same story): each correction as an event, newest first, then the editor and everyone who fact checked it, with
 * their photo and a link to their page.
 */
export function StoryHistory({
  story,
  policyHref,
}: {
  story: Pick<SecurityStory, 'changes' | 'checkedBy' | 'checkers' | 'publishedAt'>;
  /** The host's page on how its stories are checked. */
  policyHref?: string;
}) {
  const policy = safeHref(policyHref);
  const changes: TimelineEvent[] = [...story.changes]
    .sort((a, b) => Date.parse(b.date) - Date.parse(a.date))
    .map(c => ({ id: `${c.date}-${c.note}`, at: c.date, title: c.note }));
  const checked: TimelineEvent[] = (story.checkers ?? []).map((person, i) => ({
    id: `checked-${i}`,
    at: story.publishedAt,
    actor: { name: person.name, avatarUrl: person.avatarUrl, link: <StoryPersonLink person={person} /> },
    title: person.editor ? 'edited this story' : 'fact checked this story',
  }));
  const events = [...changes, ...checked];
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      {story.checkedBy && (
        <P size="h4" tone="secondary">
          {story.checkedBy}
          {policy && (
            <>
              {' '}
              <Link className={INLINE_LINK_CLASS} href={policy}>
                {HOW_WE_CHECK}
              </Link>
            </>
          )}
        </P>
      )}
      {events.length > 0 && <Timeline events={events} />}
    </div>
  );
}
