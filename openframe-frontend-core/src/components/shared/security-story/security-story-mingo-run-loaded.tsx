'use client';

import { useState } from 'react';

import { playbookCommand, readPlaybookCommand } from '../../../chat-protocol/playbook';
import type { SecurityStoryScript } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { useAgentIdentityName } from '../../agent-identity';
import { AgentAvatar } from '../../agent-mark';
import { CodeIcon } from '../../icons-v2-generated/coding/code-icon';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { Button } from '../../ui/button';
import { IncidentFeed } from '../../ui/incident-feed';
import { Span } from '../../ui/typography';
import { SecurityStoryMcpView } from './security-story-mcp-view';
import { FIRST_LINE_CLASS, HEADER_CLASS, SLUG_CLASS } from './security-story-mingo-run-classes';
import {
  MINGO,
  MINGO_RUN_STATUS_LABELS,
  mingoRunFeedItems,
  type SecurityStoryMingoMcp,
} from './security-story-mingo-script';

/** Mingo's window once the story is read (`SecurityStoryMingoRunBody`): the header, then the run's feed or the MCP call. */
export function LoadedMingoRunBody({
  script,
  step,
  mcp,
}: {
  script: SecurityStoryScript;
  step: number;
  mcp?: SecurityStoryMingoMcp;
}) {
  const [showMcp, setShowMcp] = useState(false);
  const command = readPlaybookCommand(script.command.trim());
  const record = command?.typed?.trim() ?? '';
  // Mingo's name is its identity's, read from the server like its avatar; until it is read, its line's skeleton.
  const mingoName = useAgentIdentityName(MINGO);
  return (
    <>
      {/*
        The header: Mingo and the command word on the first line, the record after it (the story's slug) on ONE small
        line under it (cut with an ellipsis, whole in its tooltip), so the header is one height on every story. The
        avatar and the MCP toggle sit on the first line.
      */}
      <div className={HEADER_CLASS}>
        <span className={FIRST_LINE_CLASS}>
          <AgentAvatar agent={MINGO} size={24} />
        </span>
        <div className="flex min-w-0 flex-1 flex-col">
          <span className={cn(FIRST_LINE_CLASS, 'gap-[var(--spacing-system-xsf)]')}>
            {mingoName ? <Span size="h4">{mingoName}</Span> : <TextLineSkeleton type="h4" as="span" className="w-20" />}
            <code className="text-ods-text-secondary text-code">
              {command ? playbookCommand(command) : script.command}
            </code>
          </span>
          <code className={SLUG_CLASS} title={record}>
            {record}
          </code>
        </div>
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
        <SecurityStoryMcpView script={script} mcp={mcp} />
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
