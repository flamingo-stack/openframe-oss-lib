import Link from '../../../embed-shims/next-link';
import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { INLINE_LINK_CLASS } from '../../../utils/security-story-copy';
import { P } from '../../ui/typography';
import { SECURITY_STORY_ROW_CLASS } from './security-story-figures';
import { StoryNamedLink } from './security-story-named-link';

/**
 * "The software with the problem": each product the story is about (the one a reader checks they run), its
 * open-source alternatives, and the margin report when the host names one (`marginReportHref`).
 */
export function StorySoftware({
  software,
  marginReportHref,
}: {
  software: SecurityStory['software'];
  marginReportHref?: string;
}) {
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
              {marginReportHref &&
                ' Most companies do not switch over one incident; if you are reviewing this software anyway, the margin report shows what switching would save.'}
            </P>
          ) : (
            <P size="h4" tone="secondary">
              No open-source alternative is listed yet.
            </P>
          )}
          {marginReportHref && (
            <Link className={cn(INLINE_LINK_CLASS, 'text-h6')} href={marginReportHref}>
              Open the margin report
            </Link>
          )}
        </div>
      ))}
    </div>
  );
}
