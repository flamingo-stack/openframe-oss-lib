'use client';

import { type RefObject, useEffect, useState } from 'react';

import type { ChatPlaybookStepsPart } from '../../chat-protocol/playbook';
import { isActiveStep } from '../../chat-protocol/playbook-run';
import { cn } from '../../utils/cn';
import { ClockIcon } from '../icons-v2-generated';
import { Button } from '../ui/button';
import { LIVE_PULSE_CLASS } from '../ui/skeleton-surface';
import { currentStepNumber } from './playbook-steps-card';

/** The step at work, where the thread draws it. */
const stepElement = (thread: HTMLElement | null, runId: string) =>
  thread?.querySelector<HTMLElement>(`[data-playbook-run="${CSS.escape(runId)}"] [aria-current="step"]`);

/**
 * The step at work, in one line under the thread, while its plan is out of sight: the reader never scrolls to learn where
 * the run is. Pressing it goes to the step.
 */
export function PlaybookPinnedStep({
  plan,
  scrollRef,
  awaitsApproval = false,
  onShow,
  className,
}: {
  plan: ChatPlaybookStepsPart;
  scrollRef: RefObject<HTMLElement | null>;
  /** An action of the step waits for the reader's OK. */
  awaitsApproval?: boolean;
  /** Told before the thread moves, so that whoever follows its end stops. */
  onShow: () => void;
  className?: string;
}) {
  const { steps, title } = plan.data;
  const step = steps.find(isActiveStep);
  const number = currentStepNumber(steps);
  const [outOfSight, setOutOfSight] = useState(false);

  useEffect(() => {
    // `number` is read because each step is another element: the run moving on is another one to watch.
    const target = number > 0 ? stepElement(scrollRef.current, plan.id) : null;
    if (!target || !scrollRef.current) return undefined;
    const observer = new IntersectionObserver(([entry]) => setOutOfSight(!entry.isIntersecting), {
      root: scrollRef.current,
    });
    observer.observe(target);
    return () => {
      observer.disconnect();
      setOutOfSight(false);
    };
  }, [plan.id, number, scrollRef]);

  if (!step || !outOfSight) return null;
  return (
    <div className={cn('border-t border-ods-border py-[var(--spacing-system-xxs)]', className)}>
      <Button
        variant="row"
        data-tone="inline"
        type="button"
        aria-label={`${title}: step ${number} of ${steps.length}, ${step.text}. Show the plan`}
        onClick={() => {
          onShow();
          stepElement(scrollRef.current, plan.id)?.scrollIntoView({ block: 'center', behavior: 'smooth' });
        }}
      >
        <span className="flex h-[1lh] w-4 shrink-0 items-center justify-center" aria-hidden>
          {step.state === 'waiting' || awaitsApproval ? (
            <ClockIcon size={16} className="text-ods-warning" />
          ) : (
            <span className={cn('h-2 w-2 rounded-full bg-ods-flamingo-cyan', LIVE_PULSE_CLASS)} />
          )}
        </span>
        <span className="min-w-0 flex-1 truncate">
          Step {number} of {steps.length} · {step.text}
          {awaitsApproval && ' · Waits for approval'}
        </span>
        <span className="shrink-0 font-bold text-ods-text-primary">Show</span>
      </Button>
    </div>
  );
}
