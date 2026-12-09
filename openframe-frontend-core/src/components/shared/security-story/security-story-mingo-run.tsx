'use client';

/**
 * THE scripted Mingo run of a story: Mingo's window (the shared app window, in Mingo's tint) with Mingo's own avatar
 * (`AgentAvatar`, the identity icon from avatar management), the story's command (`/opensec <slug>`), and its steps playing
 * one by one on the shared incident feed: each step working, then done; a step that waits for your OK stops on its
 * approval. The home's story stage drives it (`step`); the story page lets it play itself while it is on screen.
 */
import { useInView } from '../../../hooks/ui/use-in-view';
import { useScenarioPlayer } from '../../../hooks/use-scenario-player';
import { securityStoryMingoCommand, type SecurityStoryScript } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { AgentAvatar } from '../../agent-mark';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { AppWindowFrame } from '../../ui/app-window-frame';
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
  loading?: boolean;
  className?: string;
}

/** The stage's window height, whatever step it is on (the story page's window grows with its steps instead). */
const RUN_FRAME_CLASS = 'h-[360px]';

function MingoRunBody({
  slug,
  script,
  step,
  anchor,
}: {
  slug: string;
  script: SecurityStoryScript;
  step: number;
  anchor: 'top' | 'bottom';
}) {
  return (
    <>
      <div className="flex shrink-0 items-center gap-[var(--spacing-system-sf)] border-b border-ods-border px-4 py-3">
        <AgentAvatar agent={MINGO} size={24} />
        <span className="text-ods-text-primary text-h4">Mingo</span>
        <span className="truncate text-ods-text-secondary text-code">{securityStoryMingoCommand(slug)}</span>
      </div>
      {/* In the stage's fixed window the newest step sits at the bottom and earlier ones fade out at the top, as Mingo's
          own feed does in a short window; on the story page the window grows with the steps, newest last. */}
      <IncidentFeed
        items={feedItems(script, step)}
        statusLabels={STATUS_LABELS}
        emptyLabel="Reading the story"
        anchor={anchor}
      />
    </>
  );
}

/** The run playing itself while on screen (the story page). */
function SelfPlayingRun({
  slug,
  script,
  className,
}: {
  slug: string;
  script: SecurityStoryScript;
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
      <AppWindowFrame agent={MINGO} title="Mingo">
        <MingoRunBody slug={slug} script={script} step={live.step} anchor="top" />
      </AppWindowFrame>
    </div>
  );
}

export function SecurityStoryMingoRun({
  slug,
  script,
  step,
  loading: loadingProp,
  className,
}: SecurityStoryMingoRunProps) {
  const loading = useLoadingScope() || !!loadingProp;
  if (loading) {
    return (
      <AppWindowFrame agent={MINGO} title="Mingo" className={cn(RUN_FRAME_CLASS, className)}>
        <div className="flex flex-col gap-[var(--spacing-system-sf)] p-4">
          <TextLineSkeleton type="h4" className="w-1/3" />
          <TextLineSkeleton type="h6" lines={2} className="w-full" />
        </div>
      </AppWindowFrame>
    );
  }
  if (!script) return null;
  if (step === undefined) return <SelfPlayingRun slug={slug} script={script} className={className} />;
  return (
    <AppWindowFrame agent={MINGO} title="Mingo" className={cn(RUN_FRAME_CLASS, className)}>
      <MingoRunBody slug={slug} script={script} step={step} anchor="bottom" />
    </AppWindowFrame>
  );
}
