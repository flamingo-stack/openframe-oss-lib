'use client';

import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { DropdownButton } from '../ui/dropdown-button';
import type { ApprovalBatchMessageProps } from './approval-batch-message';
import { confirmationOption, isNameConfirmed } from './approval-confirmation';
import { type ApprovalInputState, useChatHostExtensions } from './chat-host-extensions';
import type { PendingToolCallData } from './types';
import type { ChatApprovalOptions, ChatApprovalRuleScope } from './types/message.types';

const RULE_SCOPE_ORDER: readonly ChatApprovalRuleScope[] = ['SESSION', 'ALWAYS'];

/** The standing approvals every gated call of the batch allows: one answer covers them all. */
export function batchRuleScopes(calls: readonly PendingToolCallData[]): ChatApprovalRuleScope[] {
  const gated = calls.filter(call => call.requiresApproval);
  if (gated.length === 0) return [];
  return RULE_SCOPE_ORDER.filter(scope => gated.every(call => call.allowedApprovalRuleScopes?.includes(scope)));
}

function defaultRuleScopeLabel(scope: ChatApprovalRuleScope): string {
  if (scope === 'SESSION') return 'Approve for this chat';
  return 'Always approve';
}

type ApprovalBatchActionsProps = Pick<ApprovalBatchMessageProps, 'onApprove' | 'onReject' | 'answerPending'> & {
  approvalRequestId: string;
  editedCalls: readonly PendingToolCallData[];
  inputs: Readonly<Record<string, ApprovalInputState>>;
  ruleScopes: readonly ChatApprovalRuleScope[];
  scopeCall: PendingToolCallData | undefined;
  escalated: boolean;
  isProcessing: boolean;
  setIsProcessing: (isProcessing: boolean) => void;
  /** The names the batch asks to have typed before Approve (`confirmationNamesOf`), and what is typed so far. */
  confirmationNames: readonly string[];
  typedName: string;
};

export function ApprovalBatchActions({
  approvalRequestId,
  editedCalls,
  inputs,
  ruleScopes,
  scopeCall,
  answerPending,
  escalated,
  isProcessing,
  setIsProcessing,
  confirmationNames,
  typedName,
  onApprove,
  onReject,
}: ApprovalBatchActionsProps) {
  const extensions = useChatHostExtensions();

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
      ...confirmationOption(typedName, confirmationNames),
    };
    setIsProcessing(true);
    try {
      await onApprove?.(approvalRequestId, Object.keys(options).length > 0 ? options : undefined);
    } finally {
      setIsProcessing(false);
    }
  };

  const handleReject = async () => {
    setIsProcessing(true);
    try {
      await onReject?.(approvalRequestId);
    } finally {
      setIsProcessing(false);
    }
  };

  const inputsReady = editedCalls.every(call => inputs[call.toolExecutionRequestId]?.ready === true);
  const approveDisabled =
    isProcessing || answerPending || !onApprove || !inputsReady || !isNameConfirmed(typedName, confirmationNames);
  return (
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
}
