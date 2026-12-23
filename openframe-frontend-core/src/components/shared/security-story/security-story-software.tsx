import type { SecurityStory } from '../../../types/security-story';
import { SECURITY_STORY_ROW_CLASS } from './security-story-figures';
import { StoryNamedLink } from './security-story-named-link';

/** "The software with the problem": each product the story is about, the one a reader checks they run. Nothing else. */
export function StorySoftware({ software }: { software: SecurityStory['software'] }) {
  return (
    <div className="flex flex-col">
      {software.map(s => (
        <div key={`${s.vendorId ?? s.name}`} className={SECURITY_STORY_ROW_CLASS}>
          <h3 className="text-ods-text-primary text-h3">
            <StoryNamedLink name={s.name} url={s.url} />
          </h3>
        </div>
      ))}
    </div>
  );
}
