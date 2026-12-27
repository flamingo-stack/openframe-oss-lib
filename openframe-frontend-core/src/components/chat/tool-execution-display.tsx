'use client';

import { forwardRef, useMemo } from 'react';

import { cn } from '../../utils/cn';
import type { ToolType } from '../platform';
import { ToolIcon } from '../tool-icon';
import { StatusLine, type StatusLineTone } from '../ui/status-line';
import { ACTIVITY_DETAIL_CLASS, ActivityRow, type ActivityState } from './activity-row';
import { type ChatToolCallView, useChatHostExtensions } from './chat-host-extensions';
import { PolicyEscalationAlert, PolicyReviewRows, hasPolicyReviewRows } from './policy-review';
import { ArgRow, ResultBlock } from './tool-call-blocks';
import type { ToolExecutionDisplayProps } from './types';
import { COMMAND_BODY_ARG_KEYS, getToolCallTitle } from './utils/tool-call-helpers';

const COMMAND_BODY_KEYS = new Set<string>(COMMAND_BODY_ARG_KEYS);

/** What a run with no words of its own is called: the first line of what it ran (the row opens onto the rest), else its name. */
const firstLineOf = (args: Record<string, unknown> | undefined, name: string): string =>
  getToolCallTitle({ args, name }).trim().split('\n', 1)[0];

const ToolExecutionDisplay = forwardRef<HTMLDivElement, ToolExecutionDisplayProps>(
  ({ className, message, assistantType, variant = 'admin', ...props }, ref) => {
    const isClient = assistantType === 'fae';
    // Render audience (consumer-declared, NOT `assistantType`). The end-client
    // Fae app (`'client'`) gets a line that never opens: the explanation and its
    // status; the command, its arguments and its output are the admin's.
    const isClientView = variant === 'client';

    const isExecuting = message.type === 'EXECUTING_TOOL';
    const isExecuted = message.type === 'EXECUTED_TOOL';
    const integratedToolType = (message.integratedToolType as ToolType) || 'OPENFRAME';

    // Header text depends on the render audience (the consumer-declared
    // `variant`, NOT `assistantType`: a ticket's Fae client tab on the admin
    // dashboard is still `assistantType === 'fae'`). The end-client Fae app
    // (`variant === 'client'`) reads the human-readable explanation (what/why);
    // every admin surface reads the concise BE-provided title. Each falls back
    // to the other when its preferred field is absent (older backends /
    // EXECUTED rows).
    const { toolCall: hostToolCall } = useChatHostExtensions();
    // A run the host knows draws the host's words (admin only): its one line, and its body for the raw args and result.
    const hostView: ChatToolCallView | undefined =
      !isClientView && hostToolCall?.handles(message.toolFunction)
        ? {
            toolName: message.toolFunction,
            ...(message.parameters ? { arguments: message.parameters } : {}),
            ...(isExecuted && message.result !== undefined ? { result: message.result } : {}),
            ...(isExecuted && message.success !== undefined ? { success: message.success } : {}),
          }
        : undefined;
    const hostDetails = hostView ? hostToolCall?.details?.(hostView) : undefined;
    const hasHostDetails = hostDetails !== undefined && hostDetails !== null && hostDetails !== false;
    const previewText =
      (hostView && hostToolCall?.summary?.(hostView)) ||
      (isClientView ? message.toolExplanation : message.toolTitle)?.trim() ||
      // An older backend, or a run whose words never came: what ran, never a blank line. The end client sees no command.
      (isClientView
        ? message.toolTitle?.trim() || 'Working on your request'
        : message.toolExplanation?.trim() || firstLineOf(message.parameters, message.toolFunction));

    const hostDraws = hostView !== undefined;
    const argEntries = useMemo<Array<[string, unknown]>>(() => {
      if (hostDraws) return [];
      if (!message.parameters || typeof message.parameters !== 'object') return [];
      const entries = Object.entries(message.parameters).filter(([, v]) => v !== null && v !== undefined && v !== '');
      // The end client (Fae app) never sees the raw command/query/script body —
      // only the secondary args. Every admin surface DOES: surface the command
      // body first (as a labeled `command:` row), then the rest of the args.
      if (variant === 'client') {
        return entries.filter(([k]) => !COMMAND_BODY_KEYS.has(k));
      }
      const commandEntries = entries.filter(([k]) => COMMAND_BODY_KEYS.has(k));
      const otherEntries = entries.filter(([k]) => !COMMAND_BODY_KEYS.has(k));
      return [...commandEntries, ...otherEntries];
    }, [hostDraws, message.parameters, variant]);

    const hasResult = !hostDraws && isExecuted && typeof message.result === 'string' && message.result.length > 0;
    // Admin-only detail, like the command: the end-client card is the static row below, which draws no body.
    const review = message.policyReview;
    const reviewRows = hasPolicyReviewRows(review);

    // The static row's status line. The run's own wording (`statusLabel`) wins;
    // without one it says what the row's icon says.
    const statusTone: StatusLineTone = isExecuting ? 'working' : message.success === false ? 'error' : 'success';
    const ownWords = message.statusLabel?.trim();
    const statusLabel = ownWords || (isExecuting ? 'Working on it' : message.success === false ? 'Failed' : 'Done');

    if (isClientView) {
      return (
        <div
          ref={ref}
          className={cn('grid w-full min-w-0 grid-cols-1 gap-[var(--spacing-system-xxs)]', className)}
          {...props}
        >
          <span className="min-w-0 whitespace-pre-wrap break-words text-ods-text-primary text-h4">{previewText}</span>
          <StatusLine tone={statusTone} label={statusLabel} />
        </div>
      );
    }

    // A remote read-only tool publishes no arguments and no result on purpose: its row is a line with nothing to open.
    const hasDetail = hasHostDetails || argEntries.length > 0 || reviewRows || hasResult;
    const state: ActivityState = isExecuting ? 'running' : message.success === false ? 'failed' : 'done';
    return (
      <div ref={ref} className={cn('w-full min-w-0', className)} {...props}>
        <ActivityRow
          state={state}
          label={ownWords ? `${previewText} · ${ownWords}` : previewText}
          // The mark is the grey `currentColor` cut: it takes the row's own colour.
          icon={isClient ? undefined : <ToolIcon toolType={integratedToolType} size={16} />}
          startedAt={message.startedAt}
          endedAt={message.endedAt}
        >
          {hasDetail && (
            <div className={cn(ACTIVITY_DETAIL_CLASS, 'grid grid-cols-1 gap-[var(--spacing-system-xsf)]')}>
              {hasHostDetails && <div className="w-full">{hostDetails}</div>}
              {argEntries.length > 0 && (
                <div className="min-w-0">
                  {argEntries.map(([key, value]) => (
                    <ArgRow key={key} argKey={key} value={value} />
                  ))}
                </div>
              )}
              {reviewRows && <PolicyReviewRows review={review} />}
              {hasResult && <ResultBlock result={message.result} />}
            </div>
          )}
        </ActivityRow>
        {/* A run Mingo escalated (approved, then run) keeps saying so, without the row being opened. */}
        <PolicyEscalationAlert review={review} className="rounded-md" />
      </div>
    );
  },
);

ToolExecutionDisplay.displayName = 'ToolExecutionDisplay';

export { ToolExecutionDisplay };
