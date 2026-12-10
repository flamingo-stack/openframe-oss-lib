'use client';

/**
 * THE scripted Mingo run of a story: Mingo's window (the shared app window, in Mingo's tint) with Mingo's own avatar
 * (`AgentAvatar`, the identity icon from avatar management), the story's command (`/opensec <slug>`), and its steps playing
 * one by one on the shared incident feed: each step working, then done; a step that waits for your OK stops on its
 * approval. The home's story stage drives it (`step`); the story page lets it play itself while it is on screen.
 *
 * Given the story's id and the host's MCP address (`mcp`), the window's header carries a Run / MCP switch: MCP shows the
 * call an agent makes to read this playbook (`securityStoryMcpCall`), and the playbook it returns, with a copy button,
 * the way an API product shows the request behind each action. Same window, same height, in both views.
 */
import { type ReactNode, useState } from 'react';
import Link from '../../../embed-shims/next-link';
import { useInView } from '../../../hooks/ui/use-in-view';
import { useCopyToClipboard } from '../../../hooks/use-copy-to-clipboard';
import { useScenarioPlayer } from '../../../hooks/use-scenario-player';
import {
  INLINE_LINK_CLASS,
  securityStoryMcpCall,
  securityStoryMingoCommand,
  type SecurityStoryScript,
} from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { AgentAvatar } from '../../agent-mark';
import { CommandBox } from '../../features/command-box';
import { CodeIcon } from '../../icons-v2-generated/coding/code-icon';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { AppWindowFrame } from '../../ui/app-window-frame';
import { Button } from '../../ui/button';
import { IncidentFeed, type IncidentFeedItem, type IncidentStatus } from '../../ui/incident-feed';
import { useLoadingScope } from '../../ui/loading-scope';

/** The agent the run is Mingo's: its slug in avatar management. */
const MINGO = 'mingo';
/** How long a step works before the next one starts, when the run plays itself. */
export const MINGO_RUN_STEP_MS = 1600;
/** How long the finished run holds before it starts over, when it plays itself. */
const MINGO_RUN_HOLD_MS = 4000;

const STATUS_LABELS: Record<IncidentStatus, string> = {
  working: 'Working',
  waiting: 'Waits for your OK',
  fixed: 'Done',
  approved: 'Approved',
};

/** The last step of a script's run: one per step, then the finished run. */
export function mingoRunLastStep(script: SecurityStoryScript | null | undefined): number {
  return script ? script.steps.length : 0;
}

/** The steps shown at `step`: every step before it done, the step itself working (or waiting for an OK). */
function feedItems(script: SecurityStoryScript, step: number): IncidentFeedItem[] {
  return script.steps.slice(0, Math.min(step + 1, script.steps.length)).map((s, i) => {
    const done = i < step;
    const status: IncidentStatus = s.waitsForOk ? (done ? 'approved' : 'waiting') : done ? 'fixed' : 'working';
    return { id: `${i}`, title: s.text, status };
  });
}

export interface SecurityStoryMingoRunProps {
  /** The story's slug: the window names its command (`securityStoryMingoCommand`). */
  slug: string;
  script: SecurityStoryScript | null;
  /** The host drives the run (the home's stage). Omitted, it plays itself while on screen. */
  step?: number;
  /** The story's id and the host's MCP server address: the window offers its MCP view. Omitted, it shows the run only. */
  mcp?: {
    storyId: string;
    url: string;
    /** How to add the MCP server to an AI tool (the host's page). */
    setupHref?: string;
  };
  loading?: boolean;
  /** Fill the height the host gives it (the home's stage, beside a story card), never under the window's own height. */
  fill?: boolean;
  className?: string;
}

/** The window's one height, whatever step it is on and on every page (its skeleton too): the layout never moves. */
const RUN_FRAME_CLASS = 'h-[360px]';
/**
 * Filling its host: the window sits on the host's box (`FILL_HOST_CLASS`, never under the window's own height), so its
 * content (the MCP call, a long run) scrolls inside it and never grows the row it shares with the story card.
 */
const FILL_HOST_CLASS = 'relative h-full min-h-[360px]';
const FILL_FRAME_CLASS = 'absolute inset-0';
const frameClass = (fill?: boolean) => (fill ? FILL_FRAME_CLASS : RUN_FRAME_CLASS);
/** The window in its host: on its own, or on the host's box when it fills it. */
function Framed({ fill, className, children }: { fill?: boolean; className?: string; children: ReactNode }) {
  const frame = (
    <AppWindowFrame agent={MINGO} title="Mingo" className={cn(frameClass(fill), !fill && className)}>
      {children}
    </AppWindowFrame>
  );
  return fill ? <div className={cn(FILL_HOST_CLASS, className)}>{frame}</div> : frame;
}

function MingoRunBody({
  slug,
  script,
  step,
  mcp,
}: {
  slug: string;
  script: SecurityStoryScript;
  step: number;
  mcp?: SecurityStoryMingoRunProps['mcp'];
}) {
  const [view, setView] = useState<'run' | 'mcp'>('run');
  return (
    <>
      <div className="flex shrink-0 items-center gap-[var(--spacing-system-sf)] border-b border-ods-border px-4 py-3">
        <AgentAvatar agent={MINGO} size={24} />
        <span className="text-ods-text-primary text-h4">Mingo</span>
        <span className="min-w-0 flex-1 truncate text-ods-text-secondary text-code">
          {securityStoryMingoCommand(slug)}
        </span>
        {mcp && (
          <Button
            variant="transparent"
            size="small"
            leftIcon={<CodeIcon size={16} />}
            aria-pressed={view === 'mcp'}
            onClick={() => setView(view === 'mcp' ? 'run' : 'mcp')}
          >
            {view === 'mcp' ? 'Run' : 'MCP'}
          </Button>
        )}
      </div>
      {mcp && view === 'mcp' ? (
        <McpView slug={slug} script={script} mcp={mcp} />
      ) : (
        // One fixed window everywhere: the newest step at the bottom, earlier ones fade out at the top (Mingo's own feed).
        <IncidentFeed
          items={feedItems(script, step)}
          statusLabels={STATUS_LABELS}
          emptyLabel="Reading the story"
          anchor="bottom"
        />
      )}
    </>
  );
}

/** The call an agent makes to read the playbook over MCP, and what comes back, as one copyable block. */
function McpView({
  slug,
  script,
  mcp,
}: {
  slug: string;
  script: SecurityStoryScript;
  mcp: NonNullable<SecurityStoryMingoRunProps['mcp']>;
}) {
  const { copy } = useCopyToClipboard({ successDescription: 'The MCP call is on your clipboard' });
  const call = securityStoryMcpCall({ storyId: mcp.storyId, slug, script, mcpUrl: mcp.url });
  const text = `${call.request}\n\n${call.playbook}`;
  // The whole call scrolls inside the window (its one height), with the way to add the server under it.
  return (
    <div className="flex min-h-0 flex-1 flex-col gap-[var(--spacing-system-sf)] p-4">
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

/** The run playing itself while on screen (the story page). */
function SelfPlayingRun({
  slug,
  script,
  mcp,
  className,
}: {
  slug: string;
  script: SecurityStoryScript;
  mcp?: SecurityStoryMingoRunProps['mcp'];
  className?: string;
}) {
  const { ref, inView } = useInView<HTMLDivElement>({ threshold: 0.3 });
  const live = useScenarioPlayer({
    enabled: inView,
    scenarioCount: 1,
    lastStep: mingoRunLastStep(script),
    stepMs: MINGO_RUN_STEP_MS,
    holdMs: MINGO_RUN_HOLD_MS,
    emptyFirstStep: false,
  });
  return (
    <div ref={ref} {...live.holdProps} className={className}>
      <AppWindowFrame agent={MINGO} title="Mingo" className={RUN_FRAME_CLASS}>
        <MingoRunBody slug={slug} script={script} step={live.step} mcp={mcp} />
      </AppWindowFrame>
    </div>
  );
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
      <Framed fill={fill} className={className}>
        <div className="flex flex-col gap-[var(--spacing-system-sf)] p-4">
          <TextLineSkeleton type="h4" className="w-1/3" />
          <TextLineSkeleton type="h6" lines={2} className="w-full" />
        </div>
      </Framed>
    );
  }
  if (!script) return null;
  if (step === undefined) return <SelfPlayingRun slug={slug} script={script} mcp={mcp} className={className} />;
  return (
    <Framed fill={fill} className={className}>
      <MingoRunBody slug={slug} script={script} step={step} mcp={mcp} />
    </Framed>
  );
}
