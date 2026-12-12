'use client';

/**
 * `<FixWithMingoButton>`: THE Fix button of a story, wherever one is offered (a story page's rail, a home's lead story).
 * It owns its dialog (`FixWithMingoDialog`) and its open state, so a host passes the story and its own facts (the
 * price line, the download page, the source tag) and nothing else. A story with no Mingo prompt offers no button. The
 * line under it is `<FixWithMingoNote>`.
 */

import { useState } from 'react';
import type { SecurityStory } from '../../../types/security-story';
import { fixWithAgentLabel } from '../../../utils/security-story-copy';
import { useAgentIdentityName } from '../../agent-identity';
import { AgentAvatar } from '../../agent-mark';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { Button } from '../../ui/button';
import { FixWithMingoDialog } from './fix-with-mingo-dialog';
import { MINGO } from './security-story-mingo-script';

export interface FixWithMingoButtonProps {
  story: Pick<SecurityStory, 'slug' | 'title' | 'url' | 'script' | 'steps' | 'messages'> &
    Partial<Pick<SecurityStory, 'fixDisruption'>>;
  /** The host's price line ("Free for 30 days, then …"); the lib types no number. */
  priceLine?: string | null;
  /** Where "try OpenFrame free" goes; the story's campaign tags are added. */
  downloadUrl: string;
  /** The host's source tag (the site the reader came from). */
  sourceTag: string;
  size?: 'default' | 'small';
  /** The button spans its container (a rail). */
  fullWidth?: boolean;
  className?: string;
}

export function FixWithMingoButton({
  story,
  priceLine,
  downloadUrl,
  sourceTag,
  size = 'default',
  fullWidth,
  className,
}: FixWithMingoButtonProps) {
  const [open, setOpen] = useState(false);
  // The assistant's name is its identity's (`useAgentIdentityName`); until it is read, the label's skeleton.
  const agentName = useAgentIdentityName(MINGO);
  if (!story.script) return null;
  return (
    <>
      <Button
        // Secondary, as every story action is: the brand's yellow is the site's one call to action (sign up).
        variant="outline"
        size={size}
        fullWidth={fullWidth}
        className={className}
        // Mingo's own avatar (its identity icon in avatar management), as everywhere Mingo is named.
        leftIcon={<AgentAvatar agent={MINGO} size={20} />}
        onClick={() => setOpen(true)}
      >
        {agentName ? (
          fixWithAgentLabel(agentName)
        ) : (
          <TextLineSkeleton type="h6" as="span" className="inline-block w-40" />
        )}
      </Button>
      <FixWithMingoDialog
        open={open}
        onClose={() => setOpen(false)}
        story={story}
        priceLine={priceLine}
        downloadUrl={downloadUrl}
        sourceTag={sourceTag}
      />
    </>
  );
}
