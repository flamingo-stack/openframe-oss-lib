'use client';

import { useCallback, type Dispatch, type SetStateAction } from 'react';
import { type ApprovalInputState, useChatHostExtensions } from './chat-host-extensions';
import type { PendingToolCallData } from './types';

/**
 * One call's host editor. Its `onChange` keeps its identity for the call's life, so an editor may report from an effect
 * that depends on it; a report that changes nothing changes no state.
 */
export function ApprovalInputSlot({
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
