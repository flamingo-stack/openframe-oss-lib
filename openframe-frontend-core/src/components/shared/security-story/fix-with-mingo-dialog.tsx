'use client';

/**
 * `<FixWithMingoDialog>`: `fixWithAgentLabel` for one story. Says what the assistant (named by its identity) will do (the story's Mingo playbook: its message and its
 * steps, marking the ones that wait for the reader's OK), the price line the HOST states (the lib types no number),
 * and opens the OpenFrame desktop app with the story's command written in Mingo's message box (`securityStoryFixLink`). When the app does not open
 * within a moment, it offers the free trial and an email of the steps to the IT person. A reader whose IT provider
 * runs their computers sends the provider the story's message; a reader on a phone sends the check to their computer.
 */

import { useEffect, useRef, useState } from 'react';

import { useMdUp } from '../../../hooks/ui/use-media-query';
import type { SecurityStory } from '../../../types/security-story';
import { beforeYouRunSummary } from '../../../utils/fix-disruption-copy';
import {
  EMAIL_STEPS_LABEL,
  fixWithAgentIntro,
  fixWithAgentLabel,
  NOTHING_CHANGES_WITHOUT_OK,
  TRY_OPENFRAME_FREE_LABEL,
} from '../../../utils/security-story-copy';
import { securityStoryFixLink } from '../../../utils/security-story-url';
import { useAgentIdentityName } from '../../agent-identity';
import { ContentCardFrame } from '../../chat/entity-cards/content-card-frame';
import { Button } from '../../ui/button';
import { ModalV2, ModalV2Content, ModalV2Header, ModalV2Title } from '../../ui/modal-v2';
import { P } from '../../ui/typography';
import { providerMailto, selfCheckMailto, stepsMailto, storyTryFreeUrl } from './security-story-links';
import { MINGO } from './security-story-mingo-script';
import { SecurityStoryScriptSteps } from './security-story-script';

/** How long the dialog waits for the app before it offers another way. */
export const FIX_APP_OPEN_WAIT_MS = 2500;

export interface FixWithMingoDialogProps {
  open: boolean;
  onClose: () => void;
  story: Pick<SecurityStory, 'slug' | 'title' | 'url' | 'script' | 'steps' | 'messages'> &
    Partial<Pick<SecurityStory, 'fixDisruption'>>;
  /** The host's price line ("Free for 30 days, then …"); left out when the host states none. */
  priceLine?: string | null;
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
  const agentName = useAgentIdentityName(MINGO) ?? '';
  const tryFree = storyTryFreeUrl(downloadUrl, story.slug, sourceTag);
  const onOpenApp = () => {
    setOpening(true);
    if (timer.current) clearTimeout(timer.current);
    timer.current = setTimeout(() => setAskFallback(true), FIX_APP_OPEN_WAIT_MS);
  };

  return (
    <ModalV2 isOpen={open} onClose={close} size="medium">
      <ModalV2Header>
        <ModalV2Title>{fixWithAgentLabel(agentName)}</ModalV2Title>
      </ModalV2Header>
      <ModalV2Content className="flex flex-col gap-[var(--spacing-system-mf)] pt-[var(--spacing-system-mf)]">
        <P size="h4" tone="secondary">
          {[fixWithAgentIntro(agentName), priceLine, NOTHING_CHANGES_WITHOUT_OK].filter(Boolean).join(' ')}
        </P>
        {script && (
          <div className="flex flex-col gap-[var(--spacing-system-xsf)]">
            <P>What {agentName} will do</P>
            <ContentCardFrame as="div" className="p-[var(--spacing-system-sf)]">
              <SecurityStoryScriptSteps script={script} />
            </ContentCardFrame>
            {story.fixDisruption && <P tone="secondary">{beforeYouRunSummary(story.fixDisruption)}</P>}
          </div>
        )}
        <div className="flex flex-wrap gap-[var(--spacing-system-xsf)]">
          {desktop && script ? (
            <Button href={securityStoryFixLink(script.command, sourceTag)} onClick={onOpenApp}>
              Open OpenFrame
            </Button>
          ) : (
            <Button href={selfCheckMailto(story, agentName)}>Send this check to my computer</Button>
          )}
          <Button variant="outline" href={tryFree} openInNewTab>
            {TRY_OPENFRAME_FREE_LABEL}
          </Button>
        </div>
        <div className="flex flex-wrap gap-[var(--spacing-system-xsf)]">
          <Button variant="outline" size="small" href={providerMailto(story)}>
            My IT provider runs our computers
          </Button>
          <Button variant="transparent" size="small" onClick={close}>
            Cancel
          </Button>
        </div>
        <P role="status" tone="muted">
          {askFallback ? 'Did OpenFrame open? If not:' : opening ? 'Opening OpenFrame' : ''}
        </P>
        {askFallback && (
          <div className="flex flex-col gap-[var(--spacing-system-xsf)] border-t border-ods-border pt-[var(--spacing-system-sf)]">
            <P size="h4">
              Get OpenFrame free with the button above and come back to this story, or send the steps to the person who
              looks after your IT.
            </P>
            <div className="flex flex-wrap gap-[var(--spacing-system-xsf)]">
              <Button variant="outline" size="small" href={stepsMailto(story)}>
                {EMAIL_STEPS_LABEL}
              </Button>
            </div>
          </div>
        )}
      </ModalV2Content>
    </ModalV2>
  );
}
