'use client';

import type { ReactNode } from 'react';

import { useAgentIdentityName } from '../agent-identity';
import { AgentAvatar } from '../agent-mark';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { AppWindowFrame } from '../ui/app-window-frame';
import { useLoadingScope } from '../ui/loading-scope';
import { Span } from '../ui/typography';

export interface DemoChatWindowProps {
  /** The slug of the agent whose chat it is. */
  agent: string;
  /** What stands at the header's end: who it talks to, a control. */
  aside?: ReactNode;
  /** The chat (`DemoConversation`), or what stands in its place. */
  children: ReactNode;
  /** The window's height: a chat scrolls inside it. */
  className?: string;
  loading?: boolean;
}

/** An agent's chat in the app's window, on a marketing page: its title bar, who the agent is, and the thread under it. */
export function DemoChatWindow({ agent, aside, children, className, loading: loadingProp }: DemoChatWindowProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const name = useAgentIdentityName(agent);
  return (
    <AppWindowFrame agent={agent} className={className}>
      <div className="flex min-h-14 shrink-0 items-center justify-between gap-[var(--spacing-system-sf)] border-b border-ods-border px-[var(--spacing-system-mf)] py-[var(--spacing-system-xsf)]">
        <span className="flex min-w-0 items-center gap-[var(--spacing-system-sf)]">
          <AgentAvatar agent={agent} size={24} loading={loading} />
          {name && !loading ? <Span size="h4">{name}</Span> : <TextLineSkeleton type="h4" as="span" className="w-20" />}
        </span>
        {!loading && aside}
      </div>
      {children}
    </AppWindowFrame>
  );
}
