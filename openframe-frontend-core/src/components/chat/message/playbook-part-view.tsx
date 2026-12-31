import { planAsDrawn } from '../../../chat-protocol/playbook-run';
import { usePlaybookLiveness } from '../playbook-runs-context';
import { PlaybookStepsCard } from '../playbook-steps-card';
import { awaitsApprovalIn, failedCallsOf } from '../utils/activity-layout';
import type { PartViewProps } from './message-body.types';

/** A playbook run's plan, with what each step ran under it. */
export function PlaybookPartView({ part, index, view }: PartViewProps<'data-playbook-steps'>) {
  const liveness = usePlaybookLiveness(part.id);
  const steps = view.layout.steps.get(index);
  const ranIn = (step: number): number[] => steps?.get(step) ?? [];
  return (
    <PlaybookStepsCard
      id={part.id}
      data={planAsDrawn(part, view.parts, liveness === 'running').data}
      liveness={liveness}
      renderStep={step => steps?.get(step)?.map(view.renderPart)}
      failedCalls={step => failedCallsOf(view.parts, ranIn(step))}
      awaitsApproval={step => awaitsApprovalIn(view.parts, ranIn(step))}
    />
  );
}
