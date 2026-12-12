/**
 * The facts of a story's scripted Mingo run, shared by its window's parts (`SecurityStoryMingoRun` and the pieces it is
 * built from): the agent, the pace, the step labels, which steps a moment shows, and the window's frame rules.
 */

import type { SecurityStoryScript } from '../../../types/security-story';
import { SECURITY_STORY_AGENT } from '../../../utils/security-story-copy';
import type { IncidentFeedItem, IncidentStatus } from '../../ui/incident-feed';

/** The agent the run is Mingo's: its slug in avatar management. */
export const MINGO = SECURITY_STORY_AGENT;
/** How long a step works before the next one starts, when the run plays itself. */
export const MINGO_RUN_STEP_MS = 1600;
/** How long the finished run holds before it starts over, when it plays itself. */
export const MINGO_RUN_HOLD_MS = 4000;

export const MINGO_RUN_STATUS_LABELS: Record<IncidentStatus, string> = {
  working: 'Working',
  waiting: 'Waits for your OK',
  fixed: 'Done',
  approved: 'Approved',
};

/** The story's id and the host's MCP server address: the window offers its MCP view. */
export interface SecurityStoryMingoMcp {
  storyId: string;
  url: string;
  /** How to add the MCP server to an AI tool (the host's page). */
  setupHref?: string;
}

/** The last step of a script's run: one per step, then the finished run. */
export function mingoRunLastStep(script: SecurityStoryScript | null | undefined): number {
  return script ? script.steps.length : 0;
}

/** The steps shown at `step`: every step before it done, the step itself working (or waiting for an OK). */
export function mingoRunFeedItems(script: SecurityStoryScript, step: number): IncidentFeedItem[] {
  return script.steps.slice(0, Math.min(step + 1, script.steps.length)).map((s, i) => {
    const done = i < step;
    const status: IncidentStatus = s.waitsForOk ? (done ? 'approved' : 'waiting') : done ? 'fixed' : 'working';
    return { id: `${i}`, title: s.text, status };
  });
}

/** The window's one height, whatever step it is on and on every page (its skeleton too): the layout never moves. */
const RUN_FRAME_CLASS = 'h-[360px]';
/**
 * Filling its host: the window sits on the host's box (`MINGO_RUN_FILL_HOST_CLASS`, never under the window's own
 * height), so its content (the MCP call, a long run) scrolls inside it and never grows the row it shares with the story
 * card.
 */
export const MINGO_RUN_FILL_HOST_CLASS = 'relative h-full min-h-[360px]';
const FILL_FRAME_CLASS = 'absolute inset-0';
/** The window's own class: its fixed height, or the host's whole box when it fills it. */
export function mingoRunFrameClass(fill?: boolean): string {
  return fill ? FILL_FRAME_CLASS : RUN_FRAME_CLASS;
}
