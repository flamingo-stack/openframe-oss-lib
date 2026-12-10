'use client';

import { useState } from 'react';

import { securityStoryMingoCommand, type SecurityStoryScript } from '../../../types/security-story';
import { AgentAvatar } from '../../agent-mark';
import { CodeIcon } from '../../icons-v2-generated/coding/code-icon';
import { Button } from '../../ui/button';
import { IncidentFeed } from '../../ui/incident-feed';
import { SecurityStoryMcpView } from './security-story-mcp-view';
import {
  MINGO,
  MINGO_RUN_STATUS_LABELS,
  mingoRunFeedItems,
  type SecurityStoryMingoMcp,
} from './security-story-mingo-script';

/**
 * What Mingo's window shows: its header (Mingo, the story's command and, given `mcp`, the MCP toggle) over the run's
 * feed, or the MCP call while the toggle is on.
 */
export function SecurityStoryMingoRunBody({
  slug,
  script,
  step,
  mcp,
}: {
  slug: string;
  script: SecurityStoryScript;
  step: number;
  mcp?: SecurityStoryMingoMcp;
}) {
  const [showMcp, setShowMcp] = useState(false);
  return (
    <>
      <div className="flex shrink-0 items-center gap-[var(--spacing-system-sf)] border-b border-ods-border px-[var(--spacing-system-mf)] py-[var(--spacing-system-sf)]">
        <AgentAvatar agent={MINGO} size={24} />
        <span className="text-ods-text-primary text-h4">Mingo</span>
        <span className="min-w-0 flex-1 truncate text-ods-text-secondary text-code">
          {securityStoryMingoCommand(slug)}
        </span>
        {mcp && (
          // A toggle keeps one name (what it shows) and lets `aria-pressed` say whether that view is on.
          <Button
            variant="transparent"
            size="small"
            leftIcon={<CodeIcon size={16} />}
            aria-pressed={showMcp}
            onClick={() => setShowMcp(on => !on)}
          >
            MCP
          </Button>
        )}
      </div>
      {mcp && showMcp ? (
        <SecurityStoryMcpView slug={slug} script={script} mcp={mcp} />
      ) : (
        // One fixed window everywhere: the newest step at the bottom, earlier ones fade out at the top (Mingo's own feed).
        <IncidentFeed
          items={mingoRunFeedItems(script, step)}
          statusLabels={MINGO_RUN_STATUS_LABELS}
          emptyLabel="Reading the story"
          anchor="bottom"
        />
      )}
    </>
  );
}
