import { approvalBatchIdOf, approvalStatusOf } from '../../../chat-protocol/chat-message';
import { ApprovalBatchMessage } from '../approval-batch-message';
import { ErrorMessageDisplay } from '../error-message-display';
import { ToolExecutionDisplay } from '../tool-execution-display';
import type { ChatApprovalOptions, ChatMessageActions } from '../types/message.types';
import {
  approvalBatchViewOf,
  failedBeforeRunning,
  toolExecutionDataOf,
  waitsOnAnotherTier,
} from '../utils/tool-part-display';
import { boundTo } from './bound-action';
import type { PartViewProps } from './message-body.types';

/** The handlers of a card that resolves, or none: a thread with no way to act draws it read-only. Approve carries what
 *  the card picked beside it (a standing approval, the host editors' inputs). */
function approvalHandlers(actions: ChatMessageActions | undefined, id: string) {
  const approve = actions?.approve;
  return {
    onApprove: approve
      ? // A plain approve is the one-argument call it always was.
        (requestId?: string, options?: ChatApprovalOptions) =>
          options ? approve(requestId ?? id, options) : approve(requestId ?? id)
      : undefined,
    onReject: boundTo(actions?.reject, id),
  };
}

/** A call: its line of work, or ONE approval card for a run of parts with one `batchId` (a single gated part is a batch
 *  of one). */
export function ToolPartView({ part, index, view }: PartViewProps<'dynamic-tool'>) {
  const { actions, assistantType, approvalVariant } = view;
  const batched = approvalBatchIdOf(part) !== undefined;
  const approvalRows = batched ? view.batches.get(index) : approvalStatusOf(part) ? [part] : undefined;
  const drawnInBatch = batched && !approvalRows;
  if (drawnInBatch) return null;
  if (!approvalRows) {
    const showInputError = failedBeforeRunning(part) && part.state === 'output-error';
    if (showInputError) return <ErrorMessageDisplay title={part.errorText} />;
    return (
      <ToolExecutionDisplay
        message={toolExecutionDataOf(part)}
        assistantType={assistantType}
        variant={approvalVariant}
      />
    );
  }
  if (approvalRows.some(row => waitsOnAnotherTier(row, view.displayApprovalTypes))) return null;
  const batch = approvalBatchViewOf(approvalRows);
  return (
    <ApprovalBatchMessage
      data={batch.data}
      status={batch.status}
      answerPending={batch.answerPending}
      resolvedByName={batch.resolvedByName}
      approvedRuleScope={batch.approvedRuleScope}
      {...approvalHandlers(actions, batch.data.approvalRequestId)}
      assistantType={assistantType}
      variant={approvalVariant}
    />
  );
}
