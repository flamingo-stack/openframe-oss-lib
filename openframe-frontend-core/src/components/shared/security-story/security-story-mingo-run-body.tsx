'use client';

import { useState } from 'react';

import { SECURITY_STORY_MINGO_COMMAND, type SecurityStoryScript } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { AgentAvatar } from '../../agent-mark';
import { CodeIcon } from '../../icons-v2-generated/coding/code-icon';
import { TextLineSkeleton, UnifiedSkeleton } from '../../loading/unified-skeleton';
import { Button } from '../../ui/button';
import { IncidentFeed } from '../../ui/incident-feed';
import { SecurityStoryMcpView } from './security-story-mcp-view';
import {
  MINGO,
  MINGO_RUN_STATUS_LABELS,
  mingoRunFeedItems,
  type SecurityStoryMingoMcp,
} from './security-story-mingo-script';

/** The header's first line: the small button's height (`Button size="small"`), so the avatar, the name and the toggle share one centre. */
const FIRST_LINE_CLASS = 'flex h-6 shrink-0 items-center md:h-8';

/**
 * The story's slug under the first line: one line of the mono family at the badge scale (smaller than the command
 * beside Mingo's name), cut with an ellipsis, whole in its tooltip. Its line box is the same loading and loaded.
 */
const SLUG_CLASS = 'block truncate font-mono text-badge text-ods-text-secondary';

const HEADER_CLASS =
  'flex shrink-0 items-start gap-[var(--spacing-system-sf)] border-b border-ods-border px-[var(--spacing-system-mf)] py-[var(--spacing-system-sf)]';

/**
 * What Mingo's window shows: its header (Mingo, the story's command and, given `mcp`, the MCP toggle) over the run's
 * feed, or the MCP call while the toggle is on. `loading`: the same header's boxes over the feed's lines.
 */
export function SecurityStoryMingoRunBody(
  props:
    | { loading: true }
    | { loading?: false; slug: string; script: SecurityStoryScript; step: number; mcp?: SecurityStoryMingoMcp },
) {
  if (props.loading) return <MingoRunBodySkeleton />;
  return <LoadedMingoRunBody {...props} />;
}

function MingoRunBodySkeleton() {
  return (
    <>
      <div className={HEADER_CLASS} aria-hidden="true">
        <span className={FIRST_LINE_CLASS}>
          <UnifiedSkeleton variant="circular" className="h-6 w-6" />
        </span>
        <div className="flex min-w-0 flex-1 flex-col">
          <span className={FIRST_LINE_CLASS}>
            <TextLineSkeleton type="h4" as="span" className="w-36" />
          </span>
          <TextLineSkeleton type="inherit" className="w-2/3 font-mono text-badge" />
        </div>
      </div>
      <div className="flex flex-col gap-[var(--spacing-system-sf)] p-[var(--spacing-system-mf)]">
        <TextLineSkeleton type="h6" lines={2} className="w-full" />
      </div>
    </>
  );
}

function LoadedMingoRunBody({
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
      {/*
        The header: Mingo and the command word on the first line, the story's slug on ONE small line under it (cut with
        an ellipsis, whole in its tooltip), so the header is one height on every story. The avatar and the MCP toggle
        sit on the first line.
      */}
      <div className={HEADER_CLASS}>
        <span className={FIRST_LINE_CLASS}>
          <AgentAvatar agent={MINGO} size={24} />
        </span>
        <div className="flex min-w-0 flex-1 flex-col">
          <span className={cn(FIRST_LINE_CLASS, 'gap-[var(--spacing-system-xsf)]')}>
            <span className="text-ods-text-primary text-h4">Mingo</span>
            <code className="text-ods-text-secondary text-code">{SECURITY_STORY_MINGO_COMMAND}</code>
          </span>
          <code className={SLUG_CLASS} title={slug}>
            {slug}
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
