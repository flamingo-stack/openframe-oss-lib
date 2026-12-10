'use client';

/**
 * THE scripted Mingo run of a story: Mingo's window (the shared app window, in Mingo's tint) with Mingo's own avatar
 * (`AgentAvatar`, the identity icon from avatar management), the story's command (`/opensec <slug>`), and its steps playing
 * one by one on the shared incident feed: each step working, then done; a step that waits for your OK stops on its
 * approval. The home's story stage drives it (`step`); the story page lets it play itself while it is on screen.
 *
 * Given the story's id and the host's MCP address (`mcp`), the window's header carries an MCP toggle: on, it shows the
 * call an agent makes to read this playbook (`securityStoryMcpCall`), and the playbook it returns, with a copy button,
 * the way an API product shows the request behind each action. Same window, same height, in both views.
 */
import type { SecurityStoryScript } from '../../../types/security-story';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryMingoFrame } from './security-story-mingo-frame';
import { SecurityStoryMingoRunBody } from './security-story-mingo-run-body';
import type { SecurityStoryMingoMcp } from './security-story-mingo-script';
import { SecurityStorySelfPlayingRun } from './security-story-self-playing-run';

export interface SecurityStoryMingoRunProps {
  /** The story's slug: the window names its command (`securityStoryMingoCommand`). */
  slug: string;
  script: SecurityStoryScript | null;
  /** The host drives the run (the home's stage). Omitted, it plays itself while on screen. */
  step?: number;
  /** The story's id and the host's MCP server address: the window offers its MCP view. Omitted, it shows the run only. */
  mcp?: SecurityStoryMingoMcp;
  loading?: boolean;
  /** Fill the height the host gives it (the home's stage, beside a story card), never under the window's own height. */
  fill?: boolean;
  className?: string;
}

export function SecurityStoryMingoRun({
  slug,
  script,
  step,
  mcp,
  loading: loadingProp,
  fill,
  className,
}: SecurityStoryMingoRunProps) {
  const loading = useLoadingScope() || !!loadingProp;
  if (loading) {
    return (
      <SecurityStoryMingoFrame fill={fill} className={className}>
        <div className="flex flex-col gap-[var(--spacing-system-sf)] p-[var(--spacing-system-mf)]">
          <TextLineSkeleton type="h4" className="w-1/3" />
          <TextLineSkeleton type="h6" lines={2} className="w-full" />
        </div>
      </SecurityStoryMingoFrame>
    );
  }
  if (!script) return null;
  if (step === undefined) {
    return <SecurityStorySelfPlayingRun slug={slug} script={script} mcp={mcp} fill={fill} className={className} />;
  }
  return (
    <SecurityStoryMingoFrame fill={fill} className={className}>
      <SecurityStoryMingoRunBody slug={slug} script={script} step={step} mcp={mcp} />
    </SecurityStoryMingoFrame>
  );
}
