import type { SecurityStory } from '../../../types/security-story';
import { P } from '../../ui/typography';
import { SECURITY_STORY_ROW_CLASS } from './security-story-figures';
import { StoryNamedLink } from './security-story-named-link';

/**
 * "The software with the problem": each product the story is about (the one a reader checks they run) and its
 * open-source alternatives.
 */
export function StorySoftware({ software }: { software: SecurityStory['software'] }) {
  return (
    <div className="flex flex-col">
      {software.map(s => (
        <div key={`${s.vendorId ?? s.name}`} className={SECURITY_STORY_ROW_CLASS}>
          <h3 className="text-ods-text-primary text-h3">
            <StoryNamedLink name={s.name} url={s.url} />
          </h3>
          {s.alternatives.length > 0 ? (
            <P size="h4" tone="secondary">
              Open-source {s.alternatives.length > 1 ? 'alternatives' : 'alternative'}:{' '}
              {s.alternatives.map((a, i) => (
                <span key={a.name}>
                  {i > 0 && ', '}
                  <StoryNamedLink name={a.name} url={a.url} />
                </span>
              ))}
              .
            </P>
          ) : (
            <P size="h4" tone="secondary">
              No open-source alternative is listed yet.
            </P>
          )}
        </div>
      ))}
    </div>
  );
}
