'use client';

import { forwardRef, useCallback, useState, type Dispatch, type HTMLAttributes, type SetStateAction } from 'react';
import { cn } from '../../utils/cn';
import { AlertCircleIcon, CheckCircleIcon, DotsLoaderIcon, XmarkCircleIcon } from '../icons-v2-generated';
import { MediaSkeleton, TextLineSkeleton } from '../loading/unified-skeleton';
import type { ToolType } from '../platform';
import { ToolIcon } from '../tool-icon';
import { Button } from '../ui/button';
import { DropdownButton } from '../ui/dropdown-button';
import { useLoadingScope } from '../ui/loading-scope';
import { StatusLine } from '../ui/status-line';
import { CHAT_BLOCK_CLASS, CHAT_BLOCK_FRAME_CLASS } from './chat-block-frame';
import { type ApprovalInputState, type ChatToolCallView, useChatHostExtensions } from './chat-host-extensions';
import { ExpandChevron } from './expand-chevron';
import { useCollapsible } from './hooks/use-collapsible';
import { PolicyEscalationAlert, PolicyReviewRows, hasPolicyReviewRows, isPolicyEscalated } from './policy-review';
import { ArgRow, ResultBlock } from './tool-call-blocks';
import type {
  ApprovalBatchData,
  ApprovalBlockVariant,
  AssistantType,
  ApprovalBatchExecutionState,
  ChatApprovalPartStatus,
  PendingToolCallData,
} from './types';
import type { ChatApprovalOptions, ChatApprovalRuleScope } from './types/message.types';
import { COMMAND_BODY_ARG_KEYS, getCommandText } from './utils/tool-call-helpers';

/**
 * THE approval card: every approval a chat, a board or a notification draws. A single gated call is a batch of one, and a
 * ticket-escalation offer is a client card of one row (`EscalationOfferMessage`).
 */
export interface ApprovalBatchMessageProps extends HTMLAttributes<HTMLDivElement> {
  /** The batch. `null` is a batch still being read (a list's loading row): the block draws its own loading form, as
   *  it does in a loading scope. */
  data: ApprovalBatchData | null;
  status?: ChatApprovalPartStatus;
  /** A row's answer was sent and the server has not said how it went: the buttons stay, inert, so the click moves nothing. */
  answerPending?: boolean;
  /** `options`: a standing approval picked from Approve's menu, and the inputs of the host's editors (`ChatHostExtensions`). */
  onApprove?: (requestId?: string, options?: ChatApprovalOptions) => void | boolean | Promise<void | boolean>;
  onReject?: (requestId?: string) => void | boolean | Promise<void | boolean>;
  /**
   * Cap the tool-call list height so it scrolls internally while the footer
   * (explanations + Approve/Reject) stays pinned below. Omit for the default
   * chat behaviour where the whole batch grows with its content.
   */
  maxBodyHeight?: number | string;
  /** Display name of the user who resolved the request; shown as "by {name}" beside the status tag. */
  resolvedByName?: string | null;
  /** The standing approval the answer gave; shown beside an approved status ("for this chat", "always"). */
  approvedRuleScope?: ChatApprovalRuleScope;
  /**
   * Per-tool execution status icon (queued dots → check/cross). On in dialog messages where tool
   * execution is tracked live; turn off for notifications, which have no execution state and would
   * otherwise show the dots spinner forever after approval. Defaults to on.
   */
  showExecutionStatus?: boolean;
  /**
   * Chat identity. Kept for prop parity with the message renderers; does NOT
   * drive the styling anymore — use `variant` instead. An admin can be
   * looking at a Fae dialog (tickets dialog client tab) and must still see
   * the full admin block.
   */
  assistantType?: AssistantType;
  /**
   * Viewer variant. `'admin'` (default) = full block with command preview,
   * expandable args/result and tool icon. `'client'` = end-client (Fae
   * desktop app) card that shows ONLY the BE-generated title(s) plus the
   * Approve/Reject buttons or the full-text resolved pill ("Approved by
   * {name}") — commands and scripts are never rendered.
   */
  variant?: ApprovalBlockVariant;
  /**
   * Render the footer Approve/Reject buttons (or the resolved-status tag).
   * Turn off when the host owns the actions row — e.g. the approval
   * notification tile. Explanation bullets still render.
   */
  showFooterActions?: boolean;
  /**
   * Draw the "Mingo Escalated" band under each escalated command. Turn off when the host draws it itself — the
   * approval notification tile shows it while its commands are folded away. Defaults to on.
   */
  showEscalationAlerts?: boolean;
}

const COMMAND_BODY_KEYS = new Set<string>(COMMAND_BODY_ARG_KEYS);

/**
 * One call's host editor. Its `onChange` keeps its identity for the call's life, so an editor may report from an effect
 * that depends on it; a report that changes nothing changes no state.
 */
function ApprovalInputSlot({
  approvalRequestId,
  call,
  disabled,
  setInputs,
}: {
  approvalRequestId: string;
  call: PendingToolCallData;
  disabled: boolean;
  setInputs: Dispatch<SetStateAction<Record<string, ApprovalInputState>>>;
}) {
  const { approvalInput } = useChatHostExtensions();
  const id = call.toolExecutionRequestId;
  const onChange = useCallback(
    (state: ApprovalInputState) =>
      setInputs(current => {
        const known = current[id];
        if (known && known.ready === state.ready && Object.is(known.input, state.input)) return current;
        return { ...current, [id]: state };
      }),
    [id, setInputs],
  );
  if (!approvalInput) return null;
  return <div className="w-full">{approvalInput.render({ approvalRequestId, call, disabled, onChange })}</div>;
}

const RULE_SCOPE_ORDER: readonly ChatApprovalRuleScope[] = ['SESSION', 'ALWAYS'];

/** The standing approvals every gated call of the batch allows: one answer covers them all. */
function batchRuleScopes(calls: readonly PendingToolCallData[]): ChatApprovalRuleScope[] {
  const gated = calls.filter(call => call.requiresApproval);
  if (gated.length === 0) return [];
  return RULE_SCOPE_ORDER.filter(scope => gated.every(call => call.allowedApprovalRuleScopes?.includes(scope)));
}

function defaultRuleScopeLabel(scope: ChatApprovalRuleScope): string {
  if (scope === 'SESSION') return 'Approve for this chat';
  return 'Always approve';
}

/** How long an approved answer stands, beside its status: the same call needs no approval again for that long. */
function approvedRuleScopeText(scope: ChatApprovalRuleScope): string {
  if (scope === 'SESSION') return 'for this chat';
  return 'always';
}

export interface ApprovalStatusTagProps {
  status?: ChatApprovalPartStatus;
  resolvedByName?: string | null;
  inlineResolver?: boolean;
}

/**
 * Status badge for an answered approval batch (approving / approved / rejected /
 * cancelled / failed / unknown); renders nothing while pending. With `inlineResolver` the
 * resolver's name is baked into the tag as a single full-text pill
 * ("Approved by {name}"); otherwise callers render "by {name}" as a separate
 * muted span. `approving`, `failed` and `unknown` name nobody: whoever approved it did not fail it. Also
 * used by the approval notification tile, which hosts the actions row itself
 * (`showFooterActions={false}`).
 */
export function ApprovalStatusTag({ status, resolvedByName, inlineResolver = false }: ApprovalStatusTagProps) {
  const suffix = inlineResolver && resolvedByName ? ` by ${resolvedByName}` : '';
  if (status === 'approving') return <StatusLine tone="working" label="Approving" />;
  if (status === 'approved') return <StatusLine tone="success" label={`Approved${suffix}`} />;
  if (status === 'cancelled') return <StatusLine tone="muted" label={`Canceled${suffix}`} />;
  if (status === 'rejected') return <StatusLine tone="error" label={`Rejected${suffix}`} />;
  if (status === 'failed') return <StatusLine tone="error" label="Failed" />;
  if (status === 'unknown') return <StatusLine tone="muted" label="Outcome unknown" />;
  return null;
}

/** What a pending approval says while it waits: the one place the wording lives. */
export function ApprovalWaitingLine() {
  return <StatusLine tone="waiting" label="Waiting for you" />;
}

/**
 * A card's status and why, as ONE live region, read whole when it changes. It is mounted from the first render, while the
 * card waits too: a screen reader says nothing of a region that appears with its words already in it, and a click on Approve
 * has nothing else to say. `inlineResolver` as on {@link ApprovalStatusTag}; without it the name stands beside the tag.
 */
export function ApprovalFootStatus({
  status,
  resolvedByName,
  approvedRuleScope,
  inlineResolver = false,
  notices,
}: ApprovalStatusTagProps & { approvedRuleScope?: ChatApprovalRuleScope; notices: readonly string[] }) {
  return (
    <div role="status" aria-atomic="true" className="flex w-full flex-col items-start gap-[var(--spacing-system-xxs)]">
      {status === 'pending' ? (
        <ApprovalWaitingLine />
      ) : (
        <div className="flex items-center gap-[var(--spacing-system-xsf)]">
          <ApprovalStatusTag status={status} resolvedByName={resolvedByName} inlineResolver={inlineResolver} />
          {!inlineResolver &&
            resolvedByName &&
            status !== 'approving' &&
            status !== 'failed' &&
            status !== 'unknown' && <span className="text-ods-text-secondary text-h6">by {resolvedByName}</span>}
          {status === 'approved' && approvedRuleScope && (
            <span className="text-ods-text-secondary text-h6">{approvedRuleScopeText(approvedRuleScope)}</span>
          )}
        </div>
      )}
      {notices.map(notice => (
        <p key={notice} className="break-words text-ods-text-secondary text-h6">
          {notice}
        </p>
      ))}
    </div>
  );
}

/** What a row is called on a batch's foot: the words its card shows a person, never a command. */
function footTitleOf(call: PendingToolCallData): string | undefined {
  return call.toolTitle?.trim() || explanationOf(call);
}

/** A record link in the model's words (`[Saved Rule](record://memoryRule/<id>)`), matched whole. */
const RECORD_LINK_IN_TEXT = /\[([^\]\n]*)\]\(record:\/\/[^)\s]*\)/g;

/**
 * Why Mingo asks, as plain text: the card draws it as text, not markdown, so a record link it cites reads as its own
 * words ("per Saved Rule") instead of the raw link.
 */
function explanationOf(call: Pick<PendingToolCallData, 'toolExplanation'>): string | undefined {
  return call.toolExplanation?.replace(RECORD_LINK_IN_TEXT, '$1').trim() || undefined;
}

/**
 * What a card's foot says with no row opened, once however many rows it is about. A tool's own output stays in its row: it
 * can be long, and an end client must not see it. Two different sentences each name their rows, or "this one" has no referent
 * and "ask again" reads as being about the row that may have run.
 */
function batchFootNotices(data: ApprovalBatchData): string[] {
  const rowsByNotice = new Map<string, string[]>();
  for (const call of data.toolCalls) {
    const row = data.executions?.[call.toolExecutionRequestId];
    if (!row || !(row.outcomeUnknown || row.refused) || !row.result) continue;
    const title = footTitleOf(call);
    rowsByNotice.set(row.result, [...(rowsByNotice.get(row.result) ?? []), ...(title ? [title] : [])]);
  }
  if (rowsByNotice.size < 2) return [...rowsByNotice.keys()];
  return [...rowsByNotice].map(([notice, titles]) => (titles.length > 0 ? `${titles.join(', ')}: ${notice}` : notice));
}

function getArgEntries(call: PendingToolCallData): Array<[string, unknown]> {
  const args = call.toolCallArguments;
  if (!args || typeof args !== 'object') return [];
  return Object.entries(args).filter(
    ([k, v]) => !COMMAND_BODY_KEYS.has(k) && v !== null && v !== undefined && v !== '',
  );
}

/**
 * Status icon for one tool call inside an approved/done batch.
 *  - pending batch     → null (chevron-only row, no status icon); a warning circle when Mingo escalated the call
 *  - approved, no exec → DotsLoaderIcon (queued / waiting for backend)
 *  - approving         → as approved: no row can have its check yet, and one refused has its cross
 *  - executing         → DotsLoaderIcon
 *  - done + success    → green check
 *  - done + failure    → red cross, in a failed batch and one nobody knows the end of too
 *  - nobody knows       → null: a cross would say it failed, and it may have gone through
 *  - failed, no exec   → null (a row with no gate of its own that never started: nothing runs it now)
 */
function ExecutionStatusIcon({
  batchStatus,
  execution,
  escalated,
}: {
  batchStatus?: ChatApprovalPartStatus;
  execution: ApprovalBatchExecutionState | undefined;
  escalated: boolean;
}) {
  if (batchStatus === 'pending' && escalated)
    // Decorative: the "Mingo Escalated" band under the row says it in words.
    return <AlertCircleIcon className="h-4 w-4 text-ods-warning" aria-hidden />;
  const cross = <XmarkCircleIcon role="img" aria-label="Failed" className="h-4 w-4 text-ods-error" />;
  if (batchStatus === 'unknown') return execution?.success === false ? cross : null;
  if (batchStatus !== 'approved' && batchStatus !== 'approving' && batchStatus !== 'failed') return null;
  if (!execution && batchStatus === 'failed') return null;
  if (execution?.outcomeUnknown) return null;
  if (!execution || execution.status === 'executing')
    return <DotsLoaderIcon size={16} className="text-ods-text-secondary" />;
  if (execution.success === false) return cross;
  return <CheckCircleIcon role="img" aria-label="Done" className="h-4 w-4 text-ods-success" />;
}

interface ToolCallRowProps {
  call: PendingToolCallData;
  expanded: boolean;
  onToggle: () => void;
  batchStatus?: ChatApprovalPartStatus;
  execution: ApprovalBatchExecutionState | undefined;
  showExecutionStatus: boolean;
  showEscalationAlert: boolean;
}

// ADMIN-only row: command preview header, expandable args/result. The client
// variant never renders tool calls — see the `variant === 'client'` branch of
// `<ApprovalBatchMessage>`.
function ToolCallRow({
  call,
  expanded,
  onToggle,
  batchStatus,
  execution,
  showExecutionStatus,
  showEscalationAlert,
}: ToolCallRowProps) {
  const { toolCall: hostToolCall } = useChatHostExtensions();
  const toolType = (call.toolType as ToolType) || 'OPENFRAME';
  const { innerRef, containerStyle } = useCollapsible({ expanded });
  const ended = execution?.status === 'done' ? execution : undefined;
  // A call the host knows draws the host's words; a refusal or an unknown outcome is the card's own sentence, kept.
  const hostView: ChatToolCallView | undefined =
    hostToolCall?.handles(call.toolName) && !ended?.refused && !ended?.outcomeUnknown
      ? {
          toolName: call.toolName,
          ...(call.toolCallArguments ? { arguments: call.toolCallArguments } : {}),
          ...(ended?.result !== undefined ? { result: ended.result } : {}),
          ...(ended?.success !== undefined ? { success: ended.success } : {}),
        }
      : undefined;
  const command = (hostView && hostToolCall?.summary?.(hostView)) || getCommandText(call);
  const hostDetails = hostView ? hostToolCall?.details?.(hostView) : undefined;
  const args = hostView ? [] : getArgEntries(call);
  const result = hostView ? undefined : ended?.result;
  const review = call.policyReview;
  const escalated = isPolicyEscalated(review);
  const reviewRows = hasPolicyReviewRows(review);
  const hasHostDetails = hostDetails !== undefined && hostDetails !== null && hostDetails !== false;
  const hasExpandableBody =
    hasHostDetails || args.length > 0 || reviewRows || (typeof result === 'string' && result.length > 0);

  return (
    <div className="flex w-full flex-col items-start border-b border-ods-border bg-ods-card last:border-b-0">
      {/* Square, as the tool card's header: the frame clips the corners and the rows meet flat. */}
      <Button variant="row" type="button" onClick={onToggle} aria-expanded={expanded} className="rounded-none">
        {/* The tool mark is the grey `currentColor` cut, so the wrapper sets the colour it takes; without it
            the icon inherits the message text's primary (white). Same treatment as ToolBadge. */}
        <div className="flex h-5 w-5 shrink-0 items-center justify-center text-ods-text-secondary">
          <ToolIcon toolType={toolType} size={16} />
        </div>
        <div
          className={cn(
            'min-w-0 flex-1 text-h6',
            expanded
              ? 'whitespace-pre-wrap break-all text-ods-text-primary'
              : 'line-clamp-2 max-h-10 break-all text-ods-text-secondary',
          )}
        >
          {command}
        </div>
        {/* The escalation mark is the review's, not the run's: it shows where the run status is off too. */}
        {(showExecutionStatus || (batchStatus === 'pending' && escalated)) && (
          <div className="flex h-5 w-5 shrink-0 items-center justify-center">
            <ExecutionStatusIcon batchStatus={batchStatus} execution={execution} escalated={escalated} />
          </div>
        )}
        <div className="flex h-5 w-5 shrink-0 items-center justify-center">
          <ExpandChevron expanded={expanded} />
        </div>
      </Button>

      <div className="w-full" style={containerStyle}>
        <div ref={innerRef}>
          {hasExpandableBody && (
            <div className="flex w-full flex-col items-start gap-0 bg-ods-card px-[var(--spacing-system-sf)] pb-[var(--spacing-system-sf)] text-h6">
              {hasHostDetails && <div className="w-full">{hostDetails}</div>}
              {args.map(([key, value]) => (
                <ArgRow key={key} argKey={key} value={value} />
              ))}
              {reviewRows && (
                <PolicyReviewRows
                  review={review}
                  className={args.length > 0 || hasHostDetails ? 'mt-[var(--spacing-system-xsf)]' : undefined}
                />
              )}
              {result && (
                <ResultBlock
                  result={result}
                  className={args.length > 0 || reviewRows ? 'mt-[var(--spacing-system-xsf)]' : undefined}
                />
              )}
            </div>
          )}
        </div>
      </div>

      {/* Outside the collapsible part: an escalation is read before anyone opens the command. */}
      {showEscalationAlert && <PolicyEscalationAlert review={review} className="border-t border-ods-border" />}
    </div>
  );
}

/**
 * The block while its batch is read. Admin: the frame, ONE command row (a typical batch holds one; its command a
 * two-line clamp, so two bars), and the footer with one explanation line, the waiting line and the Approve / Reject
 * buttons (real and inert: static copy). Client (the Fae card): one title line, the waiting line and the buttons.
 */
const ApprovalBatchLoading = forwardRef<
  HTMLDivElement,
  HTMLAttributes<HTMLDivElement> & { showFooterActions: boolean; variant: ApprovalBlockVariant }
>(({ className, showFooterActions, variant, ...props }, ref) =>
  variant === 'client' ? (
    <div ref={ref} aria-hidden className={cn('mb-[var(--spacing-system-xsf)]', CHAT_BLOCK_CLASS, className)} {...props}>
      <p className="w-full text-h4">
        <TextLineSkeleton type="inherit" as="span" className="inline-block w-3/4 align-middle" />
      </p>
      {showFooterActions && <ApprovalWaitingLine />}
      {showFooterActions && (
        <div className="flex w-full items-center gap-[var(--spacing-system-xsf)]">
          <Button
            size="small-legacy"
            variant="accent"
            tabIndex={-1}
            className="h-8 px-[var(--spacing-system-xsf)] text-h5"
          >
            Approve
          </Button>
          <Button
            size="small-legacy"
            variant="outline"
            tabIndex={-1}
            className="h-8 px-[var(--spacing-system-xsf)] text-h5"
          >
            Reject
          </Button>
        </div>
      )}
    </div>
  ) : (
    <div
      ref={ref}
      aria-hidden
      className={cn('mb-[var(--spacing-system-xsf)] flex flex-col overflow-hidden', CHAT_BLOCK_FRAME_CLASS, className)}
      {...props}
    >
      <div className="flex w-full flex-col items-start bg-ods-card">
        <Button variant="row" type="button" tabIndex={-1} className="rounded-none">
          <div className="flex h-5 w-5 shrink-0 items-center justify-center">
            <MediaSkeleton.Icon size="sm" />
          </div>
          <div className="flex min-w-0 flex-1 flex-col text-h6">
            <TextLineSkeleton type="inherit" className="w-full" />
            <TextLineSkeleton type="inherit" className="w-2/3" />
          </div>
          <div className="flex h-5 w-5 shrink-0 items-center justify-center">
            <ExpandChevron expanded={false} />
          </div>
        </Button>
      </div>
      <div className="flex flex-col items-start justify-center gap-[var(--spacing-system-xsf)] border-t border-ods-border p-[var(--spacing-system-sf)]">
        <ul className="w-full list-disc pl-5 text-ods-text-primary text-h6">
          <li>
            <TextLineSkeleton type="inherit" as="span" className="inline-block w-3/4 align-middle" />
          </li>
        </ul>
        {showFooterActions && <ApprovalWaitingLine />}
        {showFooterActions && (
          <div className="flex items-center gap-[var(--spacing-system-xsf)]">
            <Button
              size="small-legacy"
              variant="accent"
              tabIndex={-1}
              className="h-8 px-[var(--spacing-system-xsf)] text-h5"
            >
              Approve
            </Button>
            <Button
              size="small-legacy"
              variant="outline"
              tabIndex={-1}
              className="h-8 px-[var(--spacing-system-xsf)] text-h5"
            >
              Reject
            </Button>
          </div>
        )}
      </div>
    </div>
  ),
);
ApprovalBatchLoading.displayName = 'ApprovalBatchLoading';

const ApprovalBatchMessage = forwardRef<HTMLDivElement, ApprovalBatchMessageProps>(
  (
    {
      className,
      data,
      onApprove,
      onReject,
      status = 'pending',
      answerPending = false,
      maxBodyHeight,
      resolvedByName,
      approvedRuleScope,
      showExecutionStatus = true,
      assistantType: _assistantType,
      variant = 'admin',
      showFooterActions = true,
      showEscalationAlerts = true,
      ...props
    },
    ref,
  ) => {
    const [expandedId, setExpandedId] = useState<string | null>(null);
    const [isProcessing, setIsProcessing] = useState(false);
    const extensions = useChatHostExtensions();
    // The host's editors' reports, by call. A call with an editor that has not reported holds Approve.
    const [inputs, setInputs] = useState<Record<string, ApprovalInputState>>({});
    const isClient = variant === 'client';
    // ONE switch: in a loading scope, or with no batch yet, the block is its own loading form (the null check sits in
    // the condition itself, so `data` is narrowed below it).
    const inLoadingScope = useLoadingScope();
    if (inLoadingScope || data === null) {
      return (
        <ApprovalBatchLoading
          ref={ref}
          className={className}
          variant={variant}
          showFooterActions={showFooterActions}
          {...props}
        />
      );
    }

    const explanations = data.toolCalls.map(explanationOf).filter((s): s is string => !!s);
    // Said with no row opened: the rows of an answered batch stay collapsed.
    const notices = batchFootNotices(data);
    // A click moves nothing: the foot keeps its height until the server has said how every row went.
    const keepsButtons = status === 'pending' || answerPending;
    // An approval Mingo escalated is approved in the warning colour (Figma 1374-105483), the admin view only.
    const escalated = !isClient && data.toolCalls.some(c => isPolicyEscalated(c.policyReview));

    const editedCalls = isClient
      ? []
      : data.toolCalls.filter(call => call.requiresApproval && extensions.approvalInput?.handles(call));
    const inputsReady = editedCalls.every(call => inputs[call.toolExecutionRequestId]?.ready === true);
    const ruleScopes = isClient ? [] : batchRuleScopes(data.toolCalls);
    const scopeCall = data.toolCalls.find(call => call.requiresApproval) ?? data.toolCalls[0];

    const handleApprove = async (ruleScope?: ChatApprovalRuleScope) => {
      const toolCallInputs = editedCalls.flatMap<NonNullable<ChatApprovalOptions['toolCallInputs']>[number]>(call => {
        const toolExecutionRequestId = call.toolExecutionRequestId;
        const input = inputs[toolExecutionRequestId]?.input;
        if (!input) return [];
        if ('remember' in input) {
          return [{ remember: { ...input.remember, toolExecutionRequestId } }];
        }
        return [{ forget: { ...input.forget, toolExecutionRequestId } }];
      });
      const options: ChatApprovalOptions = {
        ...(ruleScope ? { ruleScope } : {}),
        ...(toolCallInputs.length > 0 ? { toolCallInputs } : {}),
      };
      setIsProcessing(true);
      try {
        await onApprove?.(data.approvalRequestId, Object.keys(options).length > 0 ? options : undefined);
      } finally {
        setIsProcessing(false);
      }
    };

    const handleReject = async () => {
      setIsProcessing(true);
      try {
        await onReject?.(data.approvalRequestId);
      } finally {
        setIsProcessing(false);
      }
    };

    const approveDisabled = isProcessing || answerPending || !onApprove || !inputsReady;
    const actionButtons = (
      <>
        {ruleScopes.length > 0 && scopeCall ? (
          // Approve once, or from Approve's menu for the rest of this chat / always (what the backend allows).
          <DropdownButton
            label="Approve"
            action={{ onClick: () => void handleApprove() }}
            menuAriaLabel="More ways to approve"
            items={ruleScopes.map(scope => ({
              id: scope,
              label: extensions.approvalRuleScopeLabel?.(scope, scopeCall) ?? defaultRuleScopeLabel(scope),
              onClick: () => void handleApprove(scope),
            }))}
            variant={escalated ? 'warning' : 'accent'}
            size="small-legacy"
            disabled={approveDisabled}
            align="start"
          />
        ) : (
          <Button
            size="small-legacy"
            variant={escalated ? 'warning' : 'accent'}
            onClick={() => void handleApprove()}
            disabled={approveDisabled}
            className={cn(
              !escalated && 'bg-ods-accent text-ods-bg hover:bg-ods-accent/90',
              'text-h5',
              'h-8 px-[var(--spacing-system-xsf)]',
            )}
          >
            Approve
          </Button>
        )}
        <Button
          size="small-legacy"
          variant="outline"
          onClick={handleReject}
          disabled={isProcessing || answerPending || !onReject}
          className={cn(
            'border-ods-border bg-ods-card',
            'text-ods-text-primary text-h5',
            'h-8 px-[var(--spacing-system-xsf)] hover:bg-ods-bg',
          )}
        >
          Reject
        </Button>
      </>
    );

    // CLIENT (Fae end-user) card — Figma 203-11947 "fae-approval-block".
    // One bordered card: BE-generated title(s) + Approve/Reject buttons or the
    // full-text resolved pill ("Approved by {name}"). No commands, scripts,
    // expansion or execution icons — the end client must not see them.
    if (isClient) {
      const titles = data.toolCalls.map(c => explanationOf(c) || c.toolTitle?.trim()).filter((s): s is string => !!s);
      return (
        <div ref={ref} className={cn('mb-[var(--spacing-system-xsf)]', CHAT_BLOCK_CLASS, className)} {...props}>
          {titles.length > 0 ? (
            titles.map((title, i) => (
              <p key={i} className="w-full whitespace-pre-line break-words text-ods-text-primary text-h4">
                {title}
              </p>
            ))
          ) : (
            <p className="w-full text-ods-text-primary text-h4">Approval required</p>
          )}
          {showFooterActions && (
            <ApprovalFootStatus
              status={status}
              resolvedByName={resolvedByName}
              approvedRuleScope={approvedRuleScope}
              inlineResolver
              notices={notices}
            />
          )}
          {showFooterActions && keepsButtons && (
            <div className="flex w-full items-center gap-[var(--spacing-system-xsf)]">{actionButtons}</div>
          )}
        </div>
      );
    }

    const showFooterBlock = explanations.length > 0 || showFooterActions;

    return (
      <div
        ref={ref}
        className={cn(
          'mb-[var(--spacing-system-xsf)] flex flex-col overflow-hidden',
          CHAT_BLOCK_FRAME_CLASS,
          className,
        )}
        {...props}
      >
        <div
          className={cn('flex flex-col', maxBodyHeight != null && 'overflow-y-auto overscroll-contain')}
          style={maxBodyHeight != null ? { maxHeight: maxBodyHeight } : undefined}
        >
          {data.toolCalls.map(call => (
            <ToolCallRow
              key={call.toolExecutionRequestId}
              call={call}
              expanded={expandedId === call.toolExecutionRequestId}
              onToggle={() =>
                setExpandedId(prev => (prev === call.toolExecutionRequestId ? null : call.toolExecutionRequestId))
              }
              batchStatus={status}
              showEscalationAlert={showEscalationAlerts}
              execution={data.executions?.[call.toolExecutionRequestId]}
              showExecutionStatus={showExecutionStatus}
            />
          ))}
        </div>

        {showFooterBlock && (
          <div className="flex flex-col items-start justify-center gap-[var(--spacing-system-xsf)] border-t border-ods-border p-[var(--spacing-system-sf)]">
            {explanations.length > 0 && (
              <ul className="w-full list-disc pl-5 text-ods-text-primary text-h6">
                {explanations.map((expl, i) => (
                  <li key={i}>{expl}</li>
                ))}
              </ul>
            )}

            {showFooterActions &&
              keepsButtons &&
              extensions.approvalInput &&
              editedCalls.map(call => (
                <ApprovalInputSlot
                  key={call.toolExecutionRequestId}
                  approvalRequestId={data.approvalRequestId}
                  call={call}
                  disabled={isProcessing || answerPending || !onApprove}
                  setInputs={setInputs}
                />
              ))}
            {showFooterActions && (
              <ApprovalFootStatus
                status={status}
                resolvedByName={resolvedByName}
                approvedRuleScope={approvedRuleScope}
                notices={notices}
              />
            )}
            {showFooterActions && keepsButtons && (
              <div className="flex items-center gap-[var(--spacing-system-xsf)]">{actionButtons}</div>
            )}
          </div>
        )}
      </div>
    );
  },
);

ApprovalBatchMessage.displayName = 'ApprovalBatchMessage';

export { ApprovalBatchMessage };
