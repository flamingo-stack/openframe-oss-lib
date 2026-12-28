'use client';

import { howAgentFixesSteps, SECURITY_STORY_AGENT } from '../../../utils/security-story-copy';
import { Card } from '../../ui/card';
import { useLoadingScope } from '../../ui/loading-scope';
import { P } from '../../ui/typography';

/** The lines a step's text usually takes in its card, at every width. */
const STEP_TEXT_LINES = 2;

/** What happens when someone asks, in three cards. Its loading form until the assistant's name is known. */
export function SecurityStoryFixSteps({ agentName, subject }: { agentName: string; subject: string }) {
  const loading = useLoadingScope() || !agentName;
  return (
    <ol className="grid gap-[var(--spacing-system-mf)] content-md:grid-cols-3">
      {howAgentFixesSteps(agentName, subject).map(({ title, text }, i) => (
        <Card
          key={i}
          as="li"
          variant="fact"
          className="flex flex-col gap-[var(--spacing-system-xsf)] p-[var(--spacing-system-lf)]"
        >
          {/* The number in the assistant's own colour, as its link has it. */}
          <P size="h2" tone="accent" data-accent={SECURITY_STORY_AGENT} aria-hidden="true">
            {i + 1}
          </P>
          <P size="h3" loading={loading}>
            {title}
          </P>
          <P tone="secondary" loading={loading} lines={STEP_TEXT_LINES}>
            {text}
          </P>
        </Card>
      ))}
    </ol>
  );
}
