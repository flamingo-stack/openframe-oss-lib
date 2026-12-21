'use client';

import { forwardRef, useMemo, useState } from 'react';

import { cn } from '../../utils/cn';
import { CheckCircleIcon, DotsLoaderIcon, XmarkCircleIcon } from '../icons-v2-generated';
import type { ToolType } from '../platform';
import { ToolIcon } from '../tool-icon';
import { Button } from '../ui/button';
import { StatusLine, type StatusLineTone } from '../ui/status-line';
import { CHAT_BLOCK_FRAME_CLASS } from './chat-block-frame';
import { type ChatToolCallView, useChatHostExtensions } from './chat-host-extensions';
import { ExpandChevron } from './expand-chevron';
import { useCollapsible } from './hooks/use-collapsible';
import { PolicyEscalationAlert, PolicyReviewRows, hasPolicyReviewRows, isPolicyEscalated } from './policy-review';
import { ArgRow, ResultBlock } from './tool-call-blocks';
import type { ToolExecutionDisplayProps } from './types';
import { COMMAND_BODY_ARG_KEYS } from './utils/tool-call-helpers';

const COMMAND_BODY_KEYS = new Set<string>(COMMAND_BODY_ARG_KEYS);

const ToolExecutionDisplay = forwardRef<HTMLDivElement, ToolExecutionDisplayProps>(
  ({ className, message, assistantType, variant = 'admin', ...props }, ref) => {
    const [expanded, setExpanded] = useState(false);
    const { innerRef, containerStyle } = useCollapsible({ expanded });
    const isClient = assistantType === 'fae';
    // Render audience (consumer-declared, NOT `assistantType`). The end-client
    // Fae app (`'client'`) gets a static, non-expandable row — just the
    // explanation + status; the command/args/result are admin-only detail the
    // end user doesn't need. Every admin surface keeps the expandable accordion.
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
      (variant === 'client' ? message.toolExplanation?.trim() : message.toolTitle?.trim());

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

    // A remote (MCP) read-only tool deliberately publishes NO parameters and NO
    // result — the backend hides both, and sends a human title instead. There is
    // therefore nothing behind the chevron, and offering one is a promise the
    // row cannot keep: the reader expands it and gets an empty box. Render the
    // title as a status line instead, the same static shape the client view uses.
    //
    // Keyed on the absent `integratedToolType`, which is what marks a tool as
    // remote rather than one of ours — and guarded on there being a title to
    // show, so a title-less row keeps the old behaviour rather than collapsing
    // to a blank line.
    const isConciseRemoteRead =
      !message.integratedToolType &&
      !!previewText &&
      !hasHostDetails &&
      argEntries.length === 0 &&
      !hasResult &&
      !reviewRows &&
      !isPolicyEscalated(review);
    const isStaticRow = isClientView || isConciseRemoteRead;
    const hasBody = hasHostDetails || argEntries.length > 0 || reviewRows || hasResult || isExecuting;
    // A run with no arguments and no result has nothing behind a chevron either:
    // its header stays, with no chevron and no click target, so the row never
    // opens onto an empty box. (A run still executing has a body: its live
    // "Result:" placeholder.)
    const isExpanded = expanded && hasBody;

    const renderStatusIcon = () => {
      if (isExecuting) return <DotsLoaderIcon size={16} className="text-ods-text-secondary" />;
      if (isExecuted && message.success === true) return <CheckCircleIcon className="h-4 w-4 text-ods-success" />;
      if (isExecuted && message.success === false) return <XmarkCircleIcon className="h-4 w-4 text-ods-error" />;
      return null;
    };

    // The static row's status line. The run's own wording (`statusLabel`) wins;
    // without one it says what the row's icon says.
    const statusTone: StatusLineTone = isExecuting ? 'working' : message.success === false ? 'error' : 'success';
    const statusLabel =
      message.statusLabel?.trim() || (isExecuting ? 'Working on it' : message.success === false ? 'Failed' : 'Done');

    const headerContent = (
      <>
        {/* Grey `currentColor` mark: the wrapper gives it the secondary colour, as ToolBadge does. */}
        {!isClient && (
          <div className="flex h-5 w-5 shrink-0 items-center justify-center text-ods-text-secondary">
            <ToolIcon toolType={integratedToolType} size={16} />
          </div>
        )}
        <div
          className={cn(
            'min-w-0 flex-1 text-h6',
            isClientView
              ? 'whitespace-pre-wrap break-words text-ods-text-primary'
              : isExpanded
                ? 'whitespace-pre-wrap break-all text-ods-text-primary'
                : 'line-clamp-2 max-h-10 break-all text-ods-text-secondary',
          )}
        >
          {previewText}
        </div>
        <div className="flex h-5 w-5 shrink-0 items-center justify-center">{renderStatusIcon()}</div>
        {!isStaticRow && hasBody && (
          <div className="flex h-5 w-5 shrink-0 items-center justify-center">
            <ExpandChevron expanded={isExpanded} />
          </div>
        )}
      </>
    );

    return (
      <div
        ref={ref}
        className={cn(
          // The command running block keeps its bordered box in both chats
          // (Figma 1972-6109). CLIENT (Fae) only drops the tool icon below.
          'flex w-full flex-col overflow-hidden',
          CHAT_BLOCK_FRAME_CLASS,
          className,
        )}
        {...props}
      >
        {isStaticRow ? (
          // Static, non-expandable row — no chevron, no body. Two cases reach
          // here: the Fae end-user view (command/args/result are admin-only
          // detail) and a remote read-only tool (there IS no detail).
          // It reads as a card: what was done, then one status line under it.
          <div className="flex w-full flex-col gap-[var(--spacing-system-xsf)] p-[var(--spacing-system-sf)] text-left">
            <span className="min-w-0 whitespace-pre-wrap break-words text-ods-text-primary text-h4">{previewText}</span>
            <StatusLine tone={statusTone} label={statusLabel} />
          </div>
        ) : (
          <>
            {hasBody ? (
              // Square: the frame clips the corners, so the hover keeps the frame's own rounding at the top
              // and meets the open body flat at the bottom.
              <Button
                variant="row"
                type="button"
                aria-expanded={expanded}
                onClick={() => setExpanded(prev => !prev)}
                className="rounded-none"
              >
                {headerContent}
              </Button>
            ) : (
              <div className="flex w-full items-start gap-[var(--spacing-system-xs)] p-[var(--spacing-system-s)] text-left">
                {headerContent}
              </div>
            )}

            <div className="w-full" style={containerStyle}>
              <div ref={innerRef}>
                {hasBody && (
                  <div className="flex w-full flex-col items-start gap-0 border-t border-ods-border p-[var(--spacing-system-sf)] text-h6">
                    {hasHostDetails && <div className="w-full">{hostDetails}</div>}
                    {argEntries.map(([key, value]) => (
                      <ArgRow key={key} argKey={key} value={value} />
                    ))}
                    {reviewRows && (
                      <PolicyReviewRows
                        review={review}
                        className={
                          argEntries.length > 0 || hasHostDetails ? 'mt-[var(--spacing-system-xsf)]' : undefined
                        }
                      />
                    )}
                    {hasResult && (
                      <ResultBlock
                        result={message.result}
                        className={argEntries.length > 0 || reviewRows ? 'mt-[var(--spacing-system-xsf)]' : undefined}
                      />
                    )}
                    {isExecuting && (
                      <div
                        className={cn(
                          'flex w-full flex-col items-start gap-[var(--spacing-system-xxs)]',
                          (argEntries.length > 0 || reviewRows || hasHostDetails) && 'mt-[var(--spacing-system-xsf)]',
                        )}
                      >
                        <span className="text-ods-text-secondary">Result:</span>
                        <DotsLoaderIcon size={16} className="text-ods-text-secondary" />
                      </div>
                    )}
                  </div>
                )}
              </div>
            </div>

            {/* A run Mingo escalated (approved, then run) keeps saying so, outside the collapsible part. */}
            <PolicyEscalationAlert review={review} className="border-t border-ods-border" />
          </>
        )}
      </div>
    );
  },
);

ToolExecutionDisplay.displayName = 'ToolExecutionDisplay';

export { ToolExecutionDisplay };
