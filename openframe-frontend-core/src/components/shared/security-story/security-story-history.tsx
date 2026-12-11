import Link from '../../../embed-shims/next-link';
import type { SecurityStory, SecurityStoryEditor } from '../../../types/security-story';
import { SquareAvatar } from '../../ui/square-avatar';
import { P, Span } from '../../ui/typography';
import { storyDate } from './security-story-figures';

/** The person pill (avatar and name) the hosts draw people with, here for the editor who checked the story. */
const EDITOR_CHIP_CLASS =
  'inline-flex items-center gap-[var(--spacing-system-xsf)] rounded-full border border-ods-border bg-ods-card py-[var(--spacing-system-xxs)] pl-[var(--spacing-system-xxs)] pr-[var(--spacing-system-sf)] text-ods-text-primary';

function EditorChip({ editor }: { editor: SecurityStoryEditor }) {
  const chip = (
    <>
      <SquareAvatar src={editor.avatarUrl ?? ''} alt={editor.name} fallback={editor.name} size="sm" variant="round" />
      <Span tone="inherit">{editor.name}</Span>
    </>
  );
  // Linked to their author page when they have one; their name alone otherwise.
  return editor.href ? (
    <Link href={editor.href} className={`${EDITOR_CHIP_CLASS} transition-colors hover:border-ods-border-hover`}>
      {chip}
    </Link>
  ) : (
    <span className={EDITOR_CHIP_CLASS}>{chip}</span>
  );
}

/** How the story was made, who checked it, and what changed since it was published. */
export function StoryHistory({ story }: { story: Pick<SecurityStory, 'changes' | 'checkedBy' | 'checkedByEditor'> }) {
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      {story.checkedBy && (
        <P size="h4" tone="secondary">
          {story.checkedBy}
        </P>
      )}
      {story.checkedByEditor && (
        <div className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)]">
          <Span tone="secondary">Checked by</Span>
          <EditorChip editor={story.checkedByEditor} />
        </div>
      )}
      {story.changes.length > 0 && (
        <ul className="flex flex-col">
          {story.changes.map(c => (
            <li
              key={`${c.date}-${c.note}`}
              className="flex flex-col gap-[var(--spacing-system-xxs)] border-b border-ods-border py-[var(--spacing-system-sf)] last:border-b-0"
            >
              <Span tone="secondary">{storyDate(c.date)}</Span>
              <Span size="h4">{c.note}</Span>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
