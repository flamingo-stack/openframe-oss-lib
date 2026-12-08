/**
 * How a script execution's status and source are presented: one table, read
 * by the product's Execution History, its execution page and the pictures of
 * them. No JSX and no imports, so a server module or a skeleton can read it.
 */

/**
 * The statuses a script execution has (the product's `ScriptExecutionStatus`). SCRIPT_ERROR: the script ran and
 * exited non-zero, its own outcome. FAILED: OpenFrame could not run it to the end, and its failure reason says why.
 */
export type ScriptExecutionStatus = 'QUEUED' | 'RUNNING' | 'SUCCESS' | 'SCRIPT_ERROR' | 'FAILED';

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
 * What a failed execution's reason reads as, or undefined when it has none. A reason the table does not know reads
 * as its raw value, as an unknown status does.
 */
export function scriptExecutionFailureReason(reason: string | null | undefined): string | undefined {
  if (!reason) return undefined;
  return Object.prototype.hasOwnProperty.call(SCRIPT_EXECUTION_FAILURE_REASON_LABELS, reason)
    ? SCRIPT_EXECUTION_FAILURE_REASON_LABELS[reason as ScriptExecutionFailureReason]
    : reason;
}
