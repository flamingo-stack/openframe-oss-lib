import type { SecurityStory } from '../../../types/security-story';
import { P } from '../../ui/typography';
import { SECURITY_STORY_ROW_CLASS } from './security-story-figures';
import { StoryNamedLink } from './security-story-named-link';

/** "Free tools that help": open-source tools from the directory that make the problem easier to fix or to spot. */
export function StoryHelps({ helps }: { helps: SecurityStory['helps'] }) {
  return (
    <div className="flex flex-col gap-[var(--spacing-system-sf)]">
      <P size="h4" tone="secondary">
        Free tools from our software directory that make this easier to fix or to spot next time. Optional: the steps
        work without them.
      </P>
      <div className="flex flex-col">
        {helps.map(h => (
          <div key={h.name} className={SECURITY_STORY_ROW_CLASS}>
            <h3 className="text-ods-text-primary text-h3">
              <StoryNamedLink name={h.name} url={h.url} />
            </h3>
            <P size="h4" tone="secondary">
              {h.why}
            </P>
            {h.what && <P tone="secondary">{h.what}</P>}
          </div>
        ))}
      </div>
    </div>
  );
}
