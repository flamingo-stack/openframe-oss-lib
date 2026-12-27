'use client';

import type { SecurityStory } from '../../../types/security-story';
import { SECURITY_STORY_FIX_LABEL, seeHowAgentFixesLabel } from '../../../utils/security-story-copy';
import { InteractiveSkeleton, TextLineSkeleton } from '../../loading/unified-skeleton';
import { MingoLink } from '../../mingo-link';
import { useLoadingScope } from '../../ui/loading-scope';
import { P, Span } from '../../ui/typography';
import { FixWithMingoButton } from './fix-with-mingo-button';
import { SecurityStoryEmailStepsButton } from './security-story-email-steps-button';
import { securityStoryReaderCopy, type SecurityStoryFixHost } from './security-story-host-facts';

/**
 * The fix card, beside the article (after the steps in one column): the fix in one sentence, the story's one main action
 * (the assistant doing it), or handing the steps to a person, and the way to see the assistant do it.
 */
export function SecurityStoryActionRail({
  story,
  host,
  fixHref,
}: {
  story: SecurityStory;
  host: SecurityStoryFixHost;
  /** The story's "How Mingo fixes it" page; null on a host without one, or a story with nothing to fix. */
  fixHref: string | null;
}) {
  const loading = useLoadingScope();
  const copy = securityStoryReaderCopy(host);
  return (
    <div
      aria-label="What to do now"
      role="complementary"
      className="flex flex-col gap-[var(--spacing-system-mf)] rounded-lg border border-ods-accent bg-ods-card p-[var(--spacing-system-lf)]"
    >
      {(loading || story.fixLine) && (
        <>
          <Span size="h5" tone="secondary">
            {SECURITY_STORY_FIX_LABEL}
          </Span>
          {loading ? <TextLineSkeleton type="h3" lines={4} className="w-full" /> : <P size="h3">{story.fixLine}</P>}
        </>
      )}
      {loading ? (
        <InteractiveSkeleton.Button className="w-full" />
      ) : (
        <FixWithMingoButton
          story={story}
          {...(host.runInMingo
            ? { runInMingo: host.runInMingo }
            : {
                priceLine: host.priceLine,
                trialDays: host.trialDays,
                downloadUrl: host.downloadUrl,
                sourceTag: host.sourceTag,
              })}
          fullWidth
        />
      )}
      {(loading || story.script) && (
        <P tone="secondary" className="text-center">
          or
        </P>
      )}
      {loading ? (
        <InteractiveSkeleton.Button className="w-full" />
      ) : (
        <SecurityStoryEmailStepsButton story={story} label={copy.emailSteps} className="w-full" />
      )}
      {fixHref && (
        <MingoLink href={fixHref} className="self-center">
          {seeHowAgentFixesLabel}
        </MingoLink>
      )}
    </div>
  );
}
