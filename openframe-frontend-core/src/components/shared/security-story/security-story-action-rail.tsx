'use client';

import { PHONE_FULL_WIDTH_CLASS } from '../../../styles/component-sizes';
import type { SecurityStory } from '../../../types/security-story';
import { SECURITY_STORY_FIX_LABEL } from '../../../utils/security-story-copy';
import { ContentCardFrame } from '../../chat/entity-cards/content-card-frame';
import { InteractiveSkeleton, TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { P, Span } from '../../ui/typography';
import { FixWithMingoButton } from './fix-with-mingo-button';
import { FixWithMingoNote } from './fix-with-mingo-note';
import { SecurityStoryEmailStepsButton } from './security-story-email-steps-button';
import {
  securityStoryReaderCopy,
  type SecurityStoryFixHost,
  type SecurityStoryHostFacts,
} from './security-story-host-facts';

/**
 * The fix card after "What to do": the fix in one sentence and its two actions, a pair of equal secondaries (the
 * brand's yellow is the site's one call to action, sign up), then what Mingo is and costs (`FixWithMingoNote`).
 */
export function SecurityStoryActionRail({
  story,
  host,
}: {
  story: SecurityStory;
  host: SecurityStoryFixHost & Pick<SecurityStoryHostFacts, 'disclosure'>;
}) {
  const loading = useLoadingScope();
  const copy = securityStoryReaderCopy(host);
  return (
    <ContentCardFrame
      as="div"
      aria-label="What to do now"
      role="complementary"
      className="flex flex-col gap-[var(--spacing-system-mf)] p-[var(--spacing-system-lf)]"
    >
      {loading ? (
        <TextLineSkeleton type="h3" lines={2} className="w-full" />
      ) : (
        story.fixLine && (
          <div className="flex flex-col gap-[var(--spacing-system-xxs)]">
            <Span size="h5" tone="secondary">
              {SECURITY_STORY_FIX_LABEL}
            </Span>
            <P size="h3">{story.fixLine}</P>
          </div>
        )
      )}
      <div className="flex flex-col gap-[var(--spacing-system-xsf)] content-md:flex-row">
        {loading ? (
          <>
            <InteractiveSkeleton.Button className="w-full content-md:w-36" />
            <InteractiveSkeleton.Button className="w-full content-md:w-36" />
          </>
        ) : (
          <>
            <SecurityStoryEmailStepsButton story={story} label={copy.emailSteps} />
            <FixWithMingoButton
              story={story}
              {...(host.runInMingo
                ? { runInMingo: host.runInMingo }
                : { priceLine: host.priceLine, downloadUrl: host.downloadUrl, sourceTag: host.sourceTag })}
              className={PHONE_FULL_WIDTH_CLASS}
            />
          </>
        )}
      </div>
      {/* What Mingo is: said to a site's reader. In OpenFrame Mingo is beside the story, and the section above says it. */}
      {!host.runInMingo && <FixWithMingoNote priceLine={host.priceLine} disclosure={host.disclosure} />}
    </ContentCardFrame>
  );
}
