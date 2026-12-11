/**
 * What fixing it may disrupt: the downside of applying the fix, said for an owner before anyone runs it (patch tools'
 * "reboot required", Microsoft's "Known issues" and "Removal information", CSAF's `restart_required`, ITIL's change risk,
 * maintenance window and backout plan). Always answered: from the story's sources when they say it, else the writer's
 * judgment of how this kind of fix usually behaves (`refs` names the sources a value rests on).
 */
export const DISRUPTION_LEVELS = ['low', 'medium', 'high'] as const;
export type DisruptionLevel = (typeof DISRUPTION_LEVELS)[number];
/** What restarts when the fix goes in (CSAF's `restart_required`: none, service, machine). */
export const FIX_RESTARTS = ['none', 'app', 'computer'] as const;
export type FixRestart = (typeof FIX_RESTARTS)[number];
/** Whether the fix can be taken back out (a rollback or an uninstall). */
export const FIX_UNDOS = ['yes', 'no'] as const;
export type FixUndo = (typeof FIX_UNDOS)[number];

export interface FixDisruption {
  level: DisruptionLevel;
  restart: FixRestart;
  /** How long things are down while it is fixed, in plain words. */
  downtime: string;
  /** What may stop working or change after the fix (its known issues), in plain words. */
  mayStopWorking: string;
  undo: FixUndo;
  /** When to do it ("Out of working hours", "Now, even in working hours"). */
  bestTime: string;
  /** The evidence positions (1-based) the values rest on; empty when they are the writer's judgment alone. */
  refs: number[];
}
