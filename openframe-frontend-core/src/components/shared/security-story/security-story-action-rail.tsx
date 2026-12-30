'use client';

import type { SecurityStory } from '../../../types/security-story';
import { SECURITY_STORY_FIX_LABEL } from '../../../utils/security-story-copy';
import { hasSecurityStoryFixPage } from '../../../utils/security-story-url';
import { Card } from '../../ui/card';
import { useLoadingScope } from '../../ui/loading-scope';
import { P, Span } from '../../ui/typography';
import { FixWithMingoButton } from './fix-with-mingo-button';
import { SecurityStoryEmailStepsButton } from './security-story-email-steps-button';
import { SecurityStoryFixLink } from './security-story-fix-link';
import { securityStoryReaderCopy, type SecurityStoryHostFacts } from './security-story-host-facts';
import { StoryParagraph } from './security-story-paragraph';

/** The lines the fix in one sentence usually takes in the card. */
const FIX_LINES = 4;

/**
 * The fix card, beside the article (after the steps in one column): the fix in one sentence, the story's one main action
 * (the assistant doing it), or handing the steps to a person, and the way to see the assistant do it.
 */
export function SecurityStoryActionRail({ story, host }: { story: SecurityStory; host: SecurityStoryHostFacts }) {
  // What a story may lack is drawn while it is read: most have it. Each part is its own loading form.
  const loading = useLoadingScope();
  return (
    <Card
      as="aside"
      variant="fact"
      accent
      aria-label="What to do now"
      className="flex flex-col gap-[var(--spacing-system-mf)] p-[var(--spacing-system-lf)]"
    >
      {(loading || story.fixLine) && (
        <Span size="h5" tone="secondary">
          {SECURITY_STORY_FIX_LABEL}
        </Span>
      )}
      <StoryParagraph size="h3" text={story.fixLine} lines={FIX_LINES} />
      <FixWithMingoButton story={story} {...host} fullWidth />
      {(loading || story.script) && (
        <P tone="secondary" className="text-center">
          or
        </P>
      )}
      <SecurityStoryEmailStepsButton
        story={story}
        label={securityStoryReaderCopy(host).emailSteps}
        className="w-full"
      />
      {/* The steps themselves are beside this card, so only the page that shows the assistant at work is offered. */}
      {host.fixPage && (loading || hasSecurityStoryFixPage(story)) && (
        <SecurityStoryFixLink story={story} fixPage className="self-center" />
      )}
    </Card>
  );
}
