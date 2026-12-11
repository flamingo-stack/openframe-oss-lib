/**
 * The words of what a fix may disrupt (`types/fix-disruption`): the level, the restart, whether it can be undone, the
 * labelled facts and the sentences read before a fix is run. Any product that applies a fix states it with these: a
 * security story, an OpenFrame patch or script. Server-safe.
 */

import type { DisruptionLevel, FixDisruption, FixRestart, FixUndo } from '../types/fix-disruption';

export const DISRUPTION_LABEL = 'Disruption';
export const DISRUPTION_LEVEL_LABELS: Record<DisruptionLevel, string> = {
  low: 'Low',
  medium: 'Medium',
  high: 'High',
};
export const DISRUPTION_LEVEL_MEANINGS: Record<DisruptionLevel, string> = {
  low: 'Little or no interruption; people keep working.',
  medium: 'A restart or a short break; plan when to do it.',
  high: 'Systems go down, something important may stop working, or it cannot be undone.',
};
/** A level as a `StatusBadge` colour scheme: neutral for low, orange for medium, red for high. */
export const DISRUPTION_BADGE: Record<DisruptionLevel, 'error' | 'orangeSoft' | 'default'> = {
  low: 'default',
  // Orange, never the warning yellow: yellow is the one call to action's (Sign up free).
  medium: 'orangeSoft',
  high: 'error',
};
export const FIX_RESTART_LABELS: Record<FixRestart, string> = {
  none: 'No restart',
  app: 'Restarts the app only',
  computer: 'Restarts the computer or server',
};
export const FIX_UNDO_LABELS: Record<FixUndo, string> = {
  yes: 'Can be undone',
  no: 'Cannot be undone',
};
/** The facts of a fix's disruption, labelled, in the order every surface lists them (page, PDF, chat, loading rows). */
export const FIX_DISRUPTION_FACT_LABELS = ['Restart', 'Downtime', 'May stop working', 'Undo', 'Best time'] as const;
/** The labelled facts of a fix's disruption (`FIX_DISRUPTION_FACT_LABELS`, in that order). */
export function fixDisruptionFacts(d: FixDisruption): { label: string; value: string }[] {
  const values = [FIX_RESTART_LABELS[d.restart], d.downtime, d.mayStopWorking, FIX_UNDO_LABELS[d.undo], d.bestTime];
  return FIX_DISRUPTION_FACT_LABELS.map((label, i) => ({ label, value: values[i] }));
}
/** A sentence's text inside another sentence: its first letter lower case, a name ("Windows") kept. */
function lowerFirst(text: string): string {
  const t = text.trim().replace(/[.]+$/, '');
  return /^[A-Z][a-z]/.test(t) && !/^[A-Z][a-z]+[A-Z]/.test(t) ? t[0].toLowerCase() + t.slice(1) : t;
}

/**
 * The one line an operator reads before a Mingo run (under the run, the Fix dialog, the story's MCP text): "Before you
 * run (disruption: medium): restarts the computer or server; downtime: about 10 minutes; may stop working: nothing
 * expected; can be undone; best time: out of working hours."
 */
/**
 * The line a person reads under a Mingo run or in the Fix dialog: the level, the restart and whether it can be undone,
 * the three facts that decide whether to run it now (the page's table holds the rest).
 */
export function beforeYouRunSummary(d: FixDisruption): string {
  return `Before you run: ${DISRUPTION_LEVEL_LABELS[d.level].toLowerCase()} ${DISRUPTION_LABEL.toLowerCase()}, ${FIX_RESTART_LABELS[d.restart].toLowerCase()}, ${FIX_UNDO_LABELS[d.undo].toLowerCase()}.`;
}

/** Every fact in one sentence, for a reader with no table beside it (the chat's record, the second check). */
export function beforeYouRunSentence(d: FixDisruption): string {
  const parts = [
    FIX_RESTART_LABELS[d.restart].toLowerCase(),
    `downtime: ${lowerFirst(d.downtime)}`,
    `may stop working: ${lowerFirst(d.mayStopWorking)}`,
    FIX_UNDO_LABELS[d.undo].toLowerCase(),
    `best time: ${lowerFirst(d.bestTime)}`,
  ];
  return `Before you run (${DISRUPTION_LABEL.toLowerCase()}: ${DISRUPTION_LEVEL_LABELS[d.level].toLowerCase()}): ${parts.join('; ')}.`;
}
