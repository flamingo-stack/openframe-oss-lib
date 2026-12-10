import type { SecurityStory } from '../../../types/security-story';
import { SECURITY_STORY_BODY_CLASS, SECURITY_STORY_SECONDARY_CLASS, storyDate } from './security-story-figures';

/** How the story was made and what changed since it was published. */
export function StoryHistory({ story }: { story: Pick<SecurityStory, 'changes' | 'checkedBy'> }) {
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      {story.checkedBy && <p className="text-ods-text-secondary text-h4">{story.checkedBy}</p>}
      {story.changes.length > 0 && (
        <ul className="flex flex-col">
          {story.changes.map(c => (
            <li
              key={`${c.date}-${c.note}`}
              className="flex flex-col gap-[var(--spacing-system-xxs)] border-b border-ods-border py-[var(--spacing-system-sf)] last:border-b-0"
            >
              <span className={SECURITY_STORY_SECONDARY_CLASS}>{storyDate(c.date)}</span>
              <span className={SECURITY_STORY_BODY_CLASS}>{c.note}</span>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
