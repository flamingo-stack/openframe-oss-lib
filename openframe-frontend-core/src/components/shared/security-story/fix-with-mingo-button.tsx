'use client';

/**
 * `<FixWithMingoButton>`: THE Fix button of a story, wherever one is offered (a story page's rail, a home's lead story).
 * It owns its dialog (`FixWithMingoDialog`) and its open state, so a host passes the story and its own facts
 * (`SecurityStoryFixHost`) and nothing else. On a host with its own Mingo (`runInMingo`) it hands over the story's
 * command and opens no dialog. A story with no Mingo prompt offers no button. In a loading scope it is its own box.
 */

import { useState } from 'react';
import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { SECURITY_STORY_AGENT } from '../../../utils/security-story-copy';
import { useAgentIdentityName } from '../../agent-identity';
import { AgentMark } from '../../agent-mark';
import { InteractiveSkeleton, TextLineSkeleton } from '../../loading/unified-skeleton';
import { Button } from '../../ui/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { FixWithMingoDialog } from './fix-with-mingo-dialog';
import { securityStoryReaderCopy, type SecurityStoryFixHost } from './security-story-host-facts';

export type FixWithMingoButtonProps = SecurityStoryFixHost & {
  story: Pick<SecurityStory, 'slug' | 'title' | 'url' | 'script' | 'steps' | 'providerMessage'> &
    Partial<Pick<SecurityStory, 'fixDisruption'>>;
  size?: 'default' | 'small';
  /** The button spans its container (a rail). */
  fullWidth?: boolean;
  className?: string;
  /** Default `accent`: the story's one main action. */
  variant?: 'accent' | 'outline';
  /** Its words, by the assistant's name. Default: the host's own (`securityStoryReaderCopy`). */
  label?: (agentName: string) => string;
};

export function FixWithMingoButton({
  story,
  size = 'default',
  fullWidth,
  className,
  variant = 'accent',
  label,
  ...host
}: FixWithMingoButtonProps) {
  const [open, setOpen] = useState(false);
  // The assistant's name is its identity's (`useAgentIdentityName`); until it is read, the label's skeleton.
  const agentName = useAgentIdentityName(SECURITY_STORY_AGENT);
  const { script } = story;
  if (useLoadingScope())
    return <InteractiveSkeleton.Button size={size} className={cn(fullWidth && 'w-full', className)} />;
  if (!script) return null;
  return (
    <>
      <Button
        variant={variant}
        size={size}
        fullWidth={fullWidth}
        className={className}
        // Mingo's own mark (its identity's icon), in the button's text colour: it has to be seen on the accent too.
        leftIcon={<AgentMark agent={SECURITY_STORY_AGENT} className="h-5 w-5" color="currentColor" />}
        onClick={() => (host.runInMingo ? host.runInMingo(script.command) : setOpen(true))}
      >
        {agentName ? (
          (label ?? securityStoryReaderCopy(host).fixWith)(agentName)
        ) : (
          <TextLineSkeleton type="h6" as="span" className="inline-block w-40" />
        )}
      </Button>
      {!host.runInMingo && (
        <FixWithMingoDialog
          open={open}
          onClose={() => setOpen(false)}
          story={story}
          priceLine={host.priceLine}
          trialDays={host.trialDays}
          downloadUrl={host.downloadUrl}
          sourceTag={host.sourceTag}
        />
      )}
    </>
  );
}
