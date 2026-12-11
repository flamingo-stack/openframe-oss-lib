'use client';

import { useInView } from '../../../hooks/ui/use-in-view';
import { useScenarioPlayer } from '../../../hooks/use-scenario-player';
import type { SecurityStoryScript } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { SecurityStoryMingoFrame } from './security-story-mingo-frame';
import { SecurityStoryMingoRunBody } from './security-story-mingo-run-body';
import {
  MINGO_RUN_FILL_HOST_CLASS,
  MINGO_RUN_HOLD_MS,
  MINGO_RUN_STEP_MS,
  mingoRunLastStep,
  type SecurityStoryMingoMcp,
} from './security-story-mingo-script';

/**
 * The run playing itself while on screen (the story page). Its window follows the same frame rules as a host-driven
 * one (`SecurityStoryMingoFrame`): its fixed height, or the host's whole box with `fill`.
 */
export function SecurityStorySelfPlayingRun({
  slug,
  script,
  mcp,
  fill,
  className,
}: {
  slug: string;
  script: SecurityStoryScript;
  mcp?: SecurityStoryMingoMcp;
  fill?: boolean;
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
    <div ref={ref} {...live.holdProps} className={cn(fill && MINGO_RUN_FILL_HOST_CLASS, className)}>
      <SecurityStoryMingoFrame fill={fill}>
        <SecurityStoryMingoRunBody slug={slug} script={script} step={live.step} mcp={mcp} />
      </SecurityStoryMingoFrame>
    </div>
  );
}
