'use client';

/**
 * `<FixWithMingoDialog>`: "Fix with OpenFrame Mingo" for one story. Says what Mingo will do (the story's prompt and its
 * steps, marking the ones that wait for the reader's OK), the price line the HOST states (the lib types no number),
 * and opens the OpenFrame desktop app at the story's prompt (`securityStoryFixLink`). When the app does not open
 * within a moment, it offers the free trial and an email of the steps to the IT person. A reader whose IT provider
 * runs their computers sends the provider the story's message; a reader on a phone sends the check to their computer.
 */

import { useEffect, useRef, useState } from 'react';

import { useMdUp } from '../../../hooks/ui/use-media-query';
import { securityStoryFixLink, type SecurityStory } from '../../../types/security-story';
import { Button } from '../../ui/button';
import { ModalV2, ModalV2Content, ModalV2Header, ModalV2Title } from '../../ui/modal-v2';
import { providerMailto, selfCheckMailto, stepsMailto, storyTryFreeUrl } from './security-story-links';
import { SecurityStoryScriptSteps } from './security-story-script';

/** How long the dialog waits for the app before it offers another way. */
export const FIX_APP_OPEN_WAIT_MS = 2500;

export interface FixWithMingoDialogProps {
  open: boolean;
  onClose: () => void;
  story: Pick<SecurityStory, 'slug' | 'title' | 'url' | 'script' | 'steps' | 'messages'>;
  /** The host's price line ("Free for 30 days, then …"); left out when the host states none. */
  priceLine?: string | null;
  /** Where "try OpenFrame free" goes; the story's campaign tags are added. */
  downloadUrl: string;
}

export function FixWithMingoDialog({ open, onClose, story, priceLine, downloadUrl }: FixWithMingoDialogProps) {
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
  const tryFree = storyTryFreeUrl(downloadUrl, story.slug);
  const onOpenApp = () => {
    setOpening(true);
    if (timer.current) clearTimeout(timer.current);
    timer.current = setTimeout(() => setAskFallback(true), FIX_APP_OPEN_WAIT_MS);
  };

  return (
    <ModalV2 isOpen={open} onClose={close} size="medium">
      <ModalV2Header>
        <ModalV2Title>Fix with OpenFrame Mingo</ModalV2Title>
      </ModalV2Header>
      <ModalV2Content className="flex flex-col gap-[var(--spacing-system-mf)] pt-[var(--spacing-system-mf)]">
        <p className="text-ods-text-secondary text-h4">
          OpenFrame is Flamingo&apos;s IT app; Mingo is its assistant. {priceLine ? `${priceLine} ` : ''}Nothing changes
          without your OK.
        </p>
        {script && (
          <div className="flex flex-col gap-[var(--spacing-system-xsf)]">
            <p className="text-ods-text-primary text-h6">What Mingo will do</p>
            <div className="rounded-md border border-ods-border bg-ods-bg p-[var(--spacing-system-sf)]">
              <SecurityStoryScriptSteps script={script} />
            </div>
          </div>
        )}
        <div className="flex flex-wrap gap-[var(--spacing-system-xsf)]">
          {desktop && script ? (
            <Button href={securityStoryFixLink(script.name)} onClick={onOpenApp}>
              Open OpenFrame
            </Button>
          ) : (
            <Button href={selfCheckMailto(story)}>Send this check to my computer</Button>
          )}
          <Button variant="outline" href={tryFree} openInNewTab>
            I don&apos;t have OpenFrame: try it free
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
        <p role="status" className="text-ods-text-muted text-h6">
          {askFallback ? 'Did OpenFrame open? If not:' : opening ? 'Opening OpenFrame' : ''}
        </p>
        {askFallback && (
          <div className="flex flex-col gap-[var(--spacing-system-xsf)] border-t border-ods-border pt-[var(--spacing-system-sf)]">
            <p className="text-ods-text-primary text-h4">
              Get OpenFrame free and come back to this story, or send the steps to the person who looks after your IT.
            </p>
            <div className="flex flex-wrap gap-[var(--spacing-system-xsf)]">
              <Button variant="outline" size="small" href={tryFree} openInNewTab>
                Try OpenFrame free
              </Button>
              <Button variant="outline" size="small" href={stepsMailto(story)}>
                Email the steps to my IT person
              </Button>
            </div>
          </div>
        )}
      </ModalV2Content>
    </ModalV2>
  );
}
