'use client';

/**
 * `<FixWithMingoButton>`: THE Fix button of a story, wherever one is offered (a story page's rail, a home's lead story).
 * It owns its dialog (`FixWithMingoDialog`) and its open state, so a host passes the story and its own facts (the
 * price line, the download page, the source tag) and nothing else. A story with no Mingo prompt offers no button.
 *
 * `<FixWithMingoNote>`: THE line under every Fix button: what Mingo is (`MINGO_LINE`) and the host's price line, the
 * same words wherever the button is.
 */

import { useState } from 'react';
import { FIX_WITH_MINGO_LABEL, MINGO_LINE, type SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { AgentAvatar } from '../../agent-mark';
import { Button } from '../../ui/button';
import { FixWithMingoDialog } from './fix-with-mingo-dialog';
import { SECURITY_STORY_SECONDARY_CLASS } from './security-story-display';

export interface FixWithMingoButtonProps {
  story: Pick<SecurityStory, 'slug' | 'title' | 'url' | 'script' | 'steps' | 'messages'>;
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
        leftIcon={<AgentAvatar agent="mingo" size={20} />}
        onClick={() => setOpen(true)}
      >
        {FIX_WITH_MINGO_LABEL}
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

/**
 * What Mingo is and what it costs, under a Fix button: static copy, the host's price line, and the host's disclosure
 * (that every step works without it), so the reassurance sits beside the button it qualifies.
 */
export function FixWithMingoNote({
  priceLine,
  disclosure,
  className,
}: {
  priceLine?: string | null;
  disclosure?: string | null;
  className?: string;
}) {
  return (
    <p className={cn(SECURITY_STORY_SECONDARY_CLASS, className)}>
      {[MINGO_LINE, priceLine, disclosure].filter(Boolean).join(' ')}
    </p>
  );
}
