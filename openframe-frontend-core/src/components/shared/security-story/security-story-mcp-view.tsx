'use client';

import Link from '../../../embed-shims/next-link';
import { useCopyToClipboard } from '../../../hooks/use-copy-to-clipboard';
import type { SecurityStoryScript } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { INLINE_LINK_CLASS } from '../../../utils/security-story-copy';
import { securityStoryMcpCall } from '../../../utils/security-story-url';
import { CommandBox } from '../../features/command-box';
import type { SecurityStoryMingoMcp } from './security-story-mingo-script';

/** The call an agent makes to read the playbook over MCP, and what comes back, as one copyable block. */
export function SecurityStoryMcpView({
  slug,
  script,
  mcp,
}: {
  slug: string;
  script: SecurityStoryScript;
  mcp: SecurityStoryMingoMcp;
}) {
  const { copy } = useCopyToClipboard({ successDescription: 'The MCP call is on your clipboard' });
  const call = securityStoryMcpCall({ storyId: mcp.storyId, slug, script, mcpUrl: mcp.url });
  const text = `${call.request}\n\n${call.playbook}`;
  // The whole call scrolls inside the window (its one height), with the way to add the server under it.
  return (
    <div className="flex min-h-0 flex-1 flex-col gap-[var(--spacing-system-sf)] p-[var(--spacing-system-mf)]">
      <div className="min-h-0 flex-1 overflow-y-auto overscroll-contain">
        <CommandBox
          command={text}
          commandClassName="whitespace-pre-wrap"
          onCopy={() => void copy(text)}
          copyAriaLabel="Copy the MCP call"
        />
      </div>
      {mcp.setupHref && (
        <Link href={mcp.setupHref} className={cn('shrink-0 text-h6', INLINE_LINK_CLASS)}>
          How to add the MCP server to your AI tool
        </Link>
      )}
    </div>
  );
}
