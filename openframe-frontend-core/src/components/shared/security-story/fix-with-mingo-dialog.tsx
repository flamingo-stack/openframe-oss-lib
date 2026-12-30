'use client';

/**
 * `<FixWithMingoDialog>`: `fixWithAgentLabel` for one story. What OpenFrame and its assistant are and cost (the price line
 * is the HOST's: the lib types no number), what the assistant will do (the story's AI playbook, marking the steps that
 * wait for the reader's OK) and what the fix disrupts; then the reader's two ways on, side by side: get OpenFrame, or
 * open it with the story's command written in the assistant's message box (`aiPlaybookLink`; the reader sends it, so
 * nothing starts by itself). When the app does not open within a moment the window offers another way. Everything it may
 * come to say has its room from the start (`CrossfadePanels`), so nothing in the window moves after a click.
 *
 * A long playbook scrolls inside the window; the two ways on stay in reach. A reader whose IT provider runs their
 * computers sends the provider the story's message; on a phone, the check can be sent to a computer.
 */

import { type ReactNode, useEffect, useRef, useState } from 'react';

import Link from '../../../embed-shims/next-link';
import { useMdUp } from '../../../hooks/ui/use-media-query';
import type { SecurityStory } from '../../../types/security-story';
import { beforeYouRunSummary } from '../../../utils/fix-disruption-copy';
import { aiPlaybookLink } from '../../../utils/openframe-app-link';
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
import { MingoLink } from '../../mingo-link';
import { Button } from '../../ui/button';
import { Card } from '../../ui/card';
import { CrossfadePanels } from '../../ui/crossfade-panels';
import { ModalV2, ModalV2Content, ModalV2Header, ModalV2Title } from '../../ui/modal-v2';
import { P } from '../../ui/typography';
import { providerMailto, selfCheckMailto, stepsMailto, storyTryFreeUrl } from './security-story-links';
import { SecurityStoryScriptSteps } from './security-story-script';

/** "these 5 steps", "this step". */
const stepsPhrase = (count: number): string => (count === 1 ? 'this step' : `these ${count} steps`);
/** What the window says when the app is not going to open. */
const fallbackLine = (desktop: boolean): string =>
  desktop
    ? 'Did OpenFrame open? If not, try it free, or email the steps to your IT person.'
    : 'OpenFrame opens on your work computer. Send this check there, or email the steps to your IT person.';

/** A way on that is offered, not pushed. */
function QuietLink({ href, children }: { href: string; children: ReactNode }) {
  return (
    <Link href={href} className={QUIET_LINK_CLASS}>
      {children}
    </Link>
  );
}

/** How long the dialog waits for the app before it offers another way. */
export const FIX_APP_OPEN_WAIT_MS = 2500;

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
  const desktop = useMdUp() !== false;
  const [opening, setOpening] = useState(false);
  const [askFallback, setAskFallback] = useState(false);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);

  // Only the pending timer outlives a render: cleared when the dialog goes away.
  useEffect(
    () => () => {
      if (timer.current) clearTimeout(timer.current);
    },
    [],
  );
  const close = () => {
    if (timer.current) clearTimeout(timer.current);
    setOpening(false);
    setAskFallback(false);
    onClose();
  };

  const script = story.script;
  // Read from the server like the assistant's avatar; the root provider has it before the dialog can open.
  const agentName = useAgentIdentityName(SECURITY_STORY_AGENT) ?? '';
  const tryFree = storyTryFreeUrl(downloadUrl, story.slug, sourceTag);
  const onOpenApp = () => {
    setOpening(true);
    if (timer.current) clearTimeout(timer.current);
    timer.current = setTimeout(() => setAskFallback(true), FIX_APP_OPEN_WAIT_MS);
  };

  // What the line under the launch link says: what it does, then what became of the click.
  const launch = askFallback ? 'fallback' : opening ? 'opening' : 'offer';
  const launchLines = {
    offer: `Already use OpenFrame? ${agentName} opens in the app with ${stepsPhrase(script?.steps.length ?? 0)}.`,
    opening: 'Opening OpenFrame',
    fallback: fallbackLine(desktop),
  };
  const trial = trialDays ? ` Free for ${trialDays} days.` : '';

  return (
    <ModalV2 isOpen={open} onClose={close} size="medium">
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
                <MingoLink
                  // The app this opens is a computer's. A phone is told so at once, with the ways that work there.
                  href={desktop ? aiPlaybookLink(script.command, sourceTag) : undefined}
                  onClick={desktop ? onOpenApp : () => setAskFallback(true)}
                >
                  {LAUNCH_OPENFRAME_LABEL}
                </MingoLink>
              </span>
              <CrossfadePanels
                activeId={launch}
                panels={Object.entries(launchLines).map(([id, line]) => ({
                  id,
                  content: <P tone="secondary">{line}</P>,
                }))}
              />
              {/* Always in the page, so what became of the click is read out. */}
              <span role="status" className="sr-only">
                {launch === 'offer' ? '' : launchLines[launch]}
              </span>
            </div>
          )}
        </div>
        <div className="flex flex-wrap gap-x-[var(--spacing-system-mf)] gap-y-[var(--spacing-system-xsf)]">
          {!desktop && <QuietLink href={selfCheckMailto(story, agentName)}>Send this check to my computer</QuietLink>}
          <QuietLink href={providerMailto(story)}>My IT provider runs our computers</QuietLink>
          {script && (
            // Last, so the links before it stay where they are when it is offered.
            <CrossfadePanels
              className="w-auto"
              panelClassName="flex"
              activeId={askFallback ? 'email' : undefined}
              panels={[{ id: 'email', content: <QuietLink href={stepsMailto(story)}>{EMAIL_STEPS_LABEL}</QuietLink> }]}
            />
          )}
        </div>
      </div>
    </ModalV2>
  );
}
