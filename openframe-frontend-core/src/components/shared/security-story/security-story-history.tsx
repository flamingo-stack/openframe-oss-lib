import type { SecurityStory } from '../../../types/security-story';
import { Timeline, type TimelineEvent } from '../../ui/timeline';
import { P } from '../../ui/typography';

/**
 * How the story was made, who checked it, and what changed since it was published, on THE timeline every history draws
 * (a person's activity on their profile, the desk's history of the same story): each correction as an event, newest
 * first, then the editor who checked it, with their photo and a link to their page.
 */
export function StoryHistory({
  story,
}: {
  story: Pick<SecurityStory, 'changes' | 'checkedBy' | 'checkedByEditor' | 'publishedAt'>;
}) {
  const changes: TimelineEvent[] = [...story.changes]
    .sort((a, b) => Date.parse(b.date) - Date.parse(a.date))
    .map(c => ({ id: `${c.date}-${c.note}`, at: c.date, title: c.note }));
  const checked: TimelineEvent[] = story.checkedByEditor
    ? [
        {
          id: 'checked',
          at: story.publishedAt,
          actor: {
            name: story.checkedByEditor.name,
            avatarUrl: story.checkedByEditor.avatarUrl,
            href: story.checkedByEditor.href,
          },
          title: 'checked this story',
        },
      ]
    : [];
  const events = [...changes, ...checked];
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      {story.checkedBy && (
        <P size="h4" tone="secondary">
          {story.checkedBy}
        </P>
      )}
      {events.length > 0 && <Timeline events={events} />}
    </div>
  );
}
