/**
 * How a script execution's status and source are presented: one table, read
 * by the product's Execution History, its execution page and the pictures of
 * them. No JSX and no imports, so a server module or a skeleton can read it.
 */

/**
 * The statuses a script execution has (the product's `ScriptExecutionStatus`). SCRIPT_ERROR: the script ran and
 * exited non-zero, its own outcome. FAILED: OpenFrame could not run it to the end, and its failure reason says why.
 */
export type ScriptExecutionStatus = 'QUEUED' | 'RUNNING' | 'SUCCESS' | 'SCRIPT_ERROR' | 'FAILED' | 'CANCELLED';

/** Why OpenFrame could not run a script to the end (the product's `ExecutionFailureReason`), set only with FAILED. */
export type ScriptExecutionFailureReason =
  | 'NO_ACK'
  | 'NO_AGENT_RESULT'
  | 'AGENT_TIMED_OUT'
  | 'NO_USER_SESSION'
  | 'COULD_NOT_LAUNCH'
  | 'INTERRUPTED'
  | 'SYSTEM_SCRIPT_ERROR'
  | 'UNKNOWN';

/** How an execution was dispatched (the product's `ExecutionSource`). */
export type ScriptExecutionSource = 'MANUAL' | 'SCHEDULED' | 'AI_ASSISTANT';

/** The `Tag` colour a status is drawn in. */
export type ScriptExecutionStatusVariant = 'success' | 'error' | 'warning' | 'grey';

export interface ScriptExecutionStatusPresentation {
  /** Human label (SUCCESS reads as "Completed"). */
  label: string;
  variant: ScriptExecutionStatusVariant;
  /** Not a final state: a page showing it polls until it is. */
  inFlight: boolean;
}

/**
 * Every status, exhaustively. A host whose API grows a status checks its own
 * enum against these keys, so a new status fails to compile there instead of
 * landing in a grey tag with its raw value.
 */
export const SCRIPT_EXECUTION_STATUS_PRESENTATION = {
  QUEUED: { label: 'Queued', variant: 'grey', inFlight: true },
  RUNNING: { label: 'Running', variant: 'warning', inFlight: true },
  SUCCESS: { label: 'Completed', variant: 'success', inFlight: false },
  // An error, as Failed is; the label is what tells the script's own outcome from OpenFrame's.
  SCRIPT_ERROR: { label: 'Script error', variant: 'error', inFlight: false },
  FAILED: { label: 'Failed', variant: 'error', inFlight: false },
  CANCELLED: { label: 'Cancelled', variant: 'grey', inFlight: false },
} as const satisfies Record<ScriptExecutionStatus, ScriptExecutionStatusPresentation>;

/** The presentation of a status, or undefined for a value the table does not know. */
export function scriptExecutionStatus(
  status: string | null | undefined,
): ScriptExecutionStatusPresentation | undefined {
  if (!status || !Object.prototype.hasOwnProperty.call(SCRIPT_EXECUTION_STATUS_PRESENTATION, status)) return undefined;
  return SCRIPT_EXECUTION_STATUS_PRESENTATION[status as ScriptExecutionStatus];
}

/**
 * Every failure reason, exhaustively, the same way as the statuses: a host whose API grows a reason checks its own
 * enum against these keys.
 */
export const SCRIPT_EXECUTION_FAILURE_REASON_LABELS = {
  NO_ACK: 'Not delivered',
  NO_AGENT_RESULT: 'No result from agent',
  AGENT_TIMED_OUT: 'Timed out',
  NO_USER_SESSION: 'No user logged in',
  COULD_NOT_LAUNCH: 'Could not launch',
  INTERRUPTED: 'Interrupted by agent restart',
  SYSTEM_SCRIPT_ERROR: 'System script error',
  UNKNOWN: 'Unknown reason',
} as const satisfies Record<ScriptExecutionFailureReason, string>;

/**
 * What each failure reason means for the person reading it, and what to do next: what an execution's page says about
 * a failed run. The agent's own message is the page's Result, so these say what the reason means, not the detail.
 */
export const SCRIPT_EXECUTION_FAILURE_REASON_HINTS = {
  NO_ACK:
    'The device did not pick up the run, most often because it was offline. Run the script again once the device is online.',
  NO_AGENT_RESULT:
    'The device took the run but sent no result back in time. Check that the device is online, then run the script again.',
  AGENT_TIMED_OUT:
    'The script ran past its timeout and was stopped. Raise the timeout, or check what the script waits for.',
  NO_USER_SESSION:
    "The script runs in a user's session, and no one was logged in on the device. Run it again when someone is logged in.",
  COULD_NOT_LAUNCH: "The device could not start the script. The agent's message is in the Result.",
  INTERRUPTED:
    'The agent restarted while the script ran, so its outcome is unknown. Check the device before running the script again.',
  SYSTEM_SCRIPT_ERROR: "One of OpenFrame's own scripts failed on the device. Its output is in the Result.",
  UNKNOWN: "The device reported a reason OpenFrame does not recognize. The agent's message is in the Result.",
} as const satisfies Record<ScriptExecutionFailureReason, string>;

/** What a failure reason means and what to do next, or undefined for no reason or one the table does not know. */
export function scriptExecutionFailureHint(reason: string | null | undefined): string | undefined {
  if (!reason || !Object.prototype.hasOwnProperty.call(SCRIPT_EXECUTION_FAILURE_REASON_HINTS, reason)) return undefined;
  return SCRIPT_EXECUTION_FAILURE_REASON_HINTS[reason as ScriptExecutionFailureReason];
}

/**
 * What a failed execution's reason reads as, or undefined when it has none. A reason the table does not know reads
 * as its raw value, as an unknown status does.
 */
export function scriptExecutionFailureReason(reason: string | null | undefined): string | undefined {
  if (!reason) return undefined;
  return Object.prototype.hasOwnProperty.call(SCRIPT_EXECUTION_FAILURE_REASON_LABELS, reason)
    ? SCRIPT_EXECUTION_FAILURE_REASON_LABELS[reason as ScriptExecutionFailureReason]
    : reason;
}
