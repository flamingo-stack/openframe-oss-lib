import type { SecurityStory } from '../../../types/security-story';
import { SECURITY_STORY_ROW_CLASS, SECURITY_STORY_SECONDARY_CLASS } from './security-story-figures';
import { StoryNamedLink } from './security-story-named-link';

/** In "Related software", the open-source tools that can help. */
export function StoryHelps({ helps }: { helps: SecurityStory['helps'] }) {
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      <p className="text-ods-text-secondary text-h4">
        Free tools from our software directory that make this easier to fix or to spot next time. Optional: the steps
        work without them.
      </p>
      <div className="flex flex-col">
        {helps.map(h => (
          <div key={h.name} className={SECURITY_STORY_ROW_CLASS}>
            <h3 className="text-ods-text-primary text-h3">
              <StoryNamedLink name={h.name} url={h.url} />
            </h3>
            <p className="text-ods-text-secondary text-h4">{h.why}</p>
            {h.what && <p className={SECURITY_STORY_SECONDARY_CLASS}>{h.what}</p>}
          </div>
        ))}
      </div>
    </div>
  );
}
