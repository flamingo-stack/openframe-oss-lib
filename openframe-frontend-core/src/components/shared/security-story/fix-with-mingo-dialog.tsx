'use client';

/**
 * `<FixWithMingoDialog>`: `fixWithAgentLabel` for one story. What OpenFrame and its assistant are and cost (the price line
 * is the HOST's: the lib types no number), what the assistant will do (the story's AI playbook, marking the steps that
 * wait for the reader's OK) and what the fix disrupts; then the reader's two ways on, side by side: get OpenFrame, or
 * open it with the story's command written in the assistant's message box (an open link: the phone app, the desktop app
 * or the web, whichever the reader has; the reader sends it, so nothing starts by itself).
 *
 * A long playbook scrolls inside the window; the two ways on stay in reach. The emails under them are for a reader who
 * is not the one to do it: to their IT provider, to their IT person, or to their own work computer.
 */

import type { ReactNode } from 'react';

import { appLink } from '../../../app-links/app-link';
import Link from '../../../embed-shims/next-link';
import type { SecurityStory } from '../../../types/security-story';
import { beforeYouRunSummary } from '../../../utils/fix-disruption-copy';
import {
  EMAIL_STEPS_LABEL,
  agentActsLine,
  SECURITY_STORY_AGENT,
  fixWithAgentIntro,
  fixWithAgentLabel,
  LAUNCH_OPENFRAME_LABEL,
  QUIET_LINK_CLASS,
  TRY_OPENFRAME_FREE_LABEL,
} from '../../../utils/security-story-copy';
import { useAgentIdentityName } from '../../agent-identity';
import { OpenInAppLink } from '../../open-in-app-link/open-in-app-link';
import { Button } from '../../ui/button';
import { Card } from '../../ui/card';
import { ModalV2, ModalV2Content, ModalV2Header, ModalV2Title } from '../../ui/modal-v2';
import { P } from '../../ui/typography';
import { providerMailto, selfCheckMailto, stepsMailto, storyTryFreeUrl } from './security-story-links';
import { SecurityStoryScriptSteps } from './security-story-script';

/** "these 5 steps", "this step". */
const stepsPhrase = (count: number): string => (count === 1 ? 'this step' : `these ${count} steps`);

/** A way on that is offered, not pushed. */
function QuietLink({ href, children }: { href: string; children: ReactNode }) {
  return (
    <Link href={href} className={QUIET_LINK_CLASS}>
      {children}
    </Link>
  );
}

export interface FixWithMingoDialogProps {
  open: boolean;
  onClose: () => void;
  story: Pick<SecurityStory, 'slug' | 'title' | 'url' | 'script' | 'steps' | 'providerMessage'> &
    Partial<Pick<SecurityStory, 'fixDisruption'>>;
  /** The host's price line ("Free for 30 days, then …"); left out when the host states none. */
  priceLine?: string | null;
  /** How many days OpenFrame is free for; left out when the host does not know. */
  trialDays?: number | null;
  /** Where "try OpenFrame free" goes; the story's campaign tags are added. */
  downloadUrl: string;
  /** The host's source tag (the site the reader came from), carried by the app link and the try-free link. */
  sourceTag: string;
}

export function FixWithMingoDialog({
  open,
  onClose,
  story,
  priceLine,
  trialDays,
  downloadUrl,
  sourceTag,
}: FixWithMingoDialogProps) {
  const script = story.script;
  // Read from the server like the assistant's avatar; the root provider has it before the dialog can open.
  const agentName = useAgentIdentityName(SECURITY_STORY_AGENT) ?? '';
  const tryFree = storyTryFreeUrl(downloadUrl, story.slug, sourceTag);
  const trial = trialDays ? ` Free for ${trialDays} days.` : '';

  return (
    <ModalV2 isOpen={open} onClose={onClose} size="medium">
      <ModalV2Header closeOnPhone>
        <ModalV2Title>{fixWithAgentLabel(agentName)}</ModalV2Title>
      </ModalV2Header>
      <ModalV2Content className="flex flex-col gap-[var(--spacing-system-lf)]">
        <P size="h4" tone="secondary">
          {[fixWithAgentIntro(agentName), agentActsLine('It'), priceLine].filter(Boolean).join(' ')}
        </P>
        {script && (
          <div className="flex flex-col gap-[var(--spacing-system-sf)]">
            <P>What {agentName} will do</P>
            <Card variant="fact" accent className="bg-transparent p-[var(--spacing-system-mf)]">
              <SecurityStoryScriptSteps script={script} />
            </Card>
            {story.fixDisruption && <P tone="secondary">{beforeYouRunSummary(story.fixDisruption)}</P>}
          </div>
        )}
      </ModalV2Content>
      {/* Outside the part that scrolls: however long the playbook, both ways on are in reach. */}
      <div className="flex shrink-0 flex-col gap-[var(--spacing-system-mf)]">
        <div className="grid gap-[var(--spacing-system-mf)] md:grid-cols-2">
          <div className="flex min-w-0 flex-col gap-[var(--spacing-system-xsf)]">
            <Button href={tryFree} openInNewTab fullWidth>
              {TRY_OPENFRAME_FREE_LABEL}
            </Button>
            <P tone="secondary">New to OpenFrame? Download it and set it up first.{trial}</P>
          </div>
          {script && (
            <div className="flex min-w-0 flex-col gap-[var(--spacing-system-xsf)]">
              {/* The quiet link, as tall as the button beside it, so the two help lines start together. */}
              <span className="flex h-11 items-center justify-center md:h-12">
                <OpenInAppLink href={appLink('ai/playbook', { name: script.command }, { source: sourceTag })}>
                  {LAUNCH_OPENFRAME_LABEL}
                </OpenInAppLink>
              </span>
              <P tone="secondary">
                Already use OpenFrame? {agentName} opens with {stepsPhrase(script.steps.length)}.
              </P>
            </div>
          )}
        </div>
        <div className="flex flex-wrap gap-x-[var(--spacing-system-mf)] gap-y-[var(--spacing-system-xsf)]">
          <QuietLink href={providerMailto(story)}>My IT provider runs our computers</QuietLink>
          {script && <QuietLink href={stepsMailto(story)}>{EMAIL_STEPS_LABEL}</QuietLink>}
          <QuietLink href={selfCheckMailto(story, agentName)}>Send this check to my computer</QuietLink>
        </div>
      </div>
    </ModalV2>
  );
}
