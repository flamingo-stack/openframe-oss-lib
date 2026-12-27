'use client';

/**
 * THE AI playbook of a story, running in Mingo's chat (`DemoConversation`, the product's own thread): the story's command
 * (`/opensec <slug>`, its row's own) is sent, and its steps run one by one, stopping once for an approval.
 *
 * Given the story's id and the host's MCP address (`mcp`), the window's header carries an MCP toggle: on, it shows the
 * call an agent makes to read this playbook (`securityStoryMcpCall`), and the playbook it returns, with a copy button,
 * the way an API product shows the request behind each action. Same window, same height, in both views.
 */
import { useMemo, useState } from 'react';

import type { SecurityStoryScript } from '../../../types/security-story';
import { DemoChatWindow } from '../../chat/demo-chat-window';
import { DemoConversation } from '../../chat/demo-conversation';
import { CodeIcon } from '../../icons-v2-generated/coding/code-icon';
import { Button } from '../../ui/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryMcpView } from './security-story-mcp-view';
import { MINGO, mingoRunConversation, type SecurityStoryMingoMcp } from './security-story-mingo-script';

/** Whoever watches is the one who asks, unless the story has a conversation of its own. */
const READER = { name: 'You' };

/** The window's one height, in both views and while the story is read: the chat scrolls inside it. */
const WINDOW_CLASS = 'h-[480px]';

export interface SecurityStoryMingoRunProps {
  /** The story's AI playbook: the window sends its command and runs its steps. */
  script: SecurityStoryScript | null;
  /** What the run is about, over its steps: the story's title. */
  title: string;
  /** The story's id and the host's MCP server address: the window offers its MCP view. Omitted, it shows the run only. */
  mcp?: SecurityStoryMingoMcp;
  loading?: boolean;
}

export function SecurityStoryMingoRun({ script, title, mcp, loading: loadingProp }: SecurityStoryMingoRunProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const [showMcp, setShowMcp] = useState(false);
  const conversation = useMemo(() => script && mingoRunConversation(script, title), [script, title]);
  if (!loading && !script) return null;
  return (
    <DemoChatWindow
      agent={MINGO}
      loading={loading}
      className={WINDOW_CLASS}
      aside={
        mcp && (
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
        )
      }
    >
      {mcp && script && showMcp ? (
        <SecurityStoryMcpView script={script} mcp={mcp} />
      ) : (
        <DemoConversation
          agent={MINGO}
          conversation={conversation ?? undefined}
          asker={script?.demo?.askedBy ?? READER}
          loading={loading}
        />
      )}
    </DemoChatWindow>
  );
}
