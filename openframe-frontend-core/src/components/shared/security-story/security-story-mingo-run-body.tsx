'use client';

import type { SecurityStoryScript } from '../../../types/security-story';
import { AgentAvatar } from '../../agent-mark';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { FIRST_LINE_CLASS, HEADER_CLASS } from './security-story-mingo-run-classes';
import { LoadedMingoRunBody } from './security-story-mingo-run-loaded';
import { MINGO } from './security-story-mingo-script';
import type { SecurityStoryMingoMcp } from './security-story-mingo-script';

/**
 * What Mingo's window shows: its header (Mingo, the story's command and, given `mcp`, the MCP toggle) over the run's
 * feed, or the MCP call while the toggle is on. `loading`: the same header's boxes over the feed's lines.
 */
export function SecurityStoryMingoRunBody(
  props:
    | { loading: true }
    | { loading?: false; slug: string; script: SecurityStoryScript; step: number; mcp?: SecurityStoryMingoMcp },
) {
  if (useLoadingScope() || props.loading) return <MingoRunBodySkeleton />;
  return <LoadedMingoRunBody {...props} />;
}

function MingoRunBodySkeleton() {
  return (
    <>
      <div className={HEADER_CLASS} aria-hidden="true">
        <span className={FIRST_LINE_CLASS}>
          <AgentAvatar agent={MINGO} size={24} loading />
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
