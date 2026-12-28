'use client';

import { type RefObject, useEffect, useState } from 'react';

import type { ChatPlaybookStepsPart } from '../../chat-protocol/playbook';
import { isActiveStep } from '../../chat-protocol/playbook-run';
import { usePrefersReducedMotion } from '../../hooks/ui/use-prefers-reduced-motion';
import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { LIVE_PULSE_CLASS } from '../ui/skeleton-surface';
import { STEP_WORDS, StepMark, drawnStateOf } from './playbook-step-state';
import { currentStepNumber } from './playbook-steps-card';

/** The step at work, where the thread draws it. */
const stepElement = (thread: HTMLElement | null, planId: string) =>
  thread?.querySelector<HTMLElement>(`[data-playbook-run="${CSS.escape(planId)}"] [aria-current="step"]`);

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
  const atWork = step !== undefined;
  const [outOfSight, setOutOfSight] = useState(false);
  const reducedMotion = usePrefersReducedMotion();

  useEffect(() => {
    // Read again when the run moves on (each step is another element) and when a step begins: until then the thread marks none.
    const target = atWork && number > 0 ? stepElement(scrollRef.current, plan.id) : null;
    const missingScrollTarget = !target || !scrollRef.current;
    if (missingScrollTarget) return undefined;
    const observer = new IntersectionObserver(([entry]) => setOutOfSight(!entry.isIntersecting), {
      root: scrollRef.current,
    });
    observer.observe(target);
    return () => {
      observer.disconnect();
      setOutOfSight(false);
    };
  }, [plan.id, number, atWork, scrollRef]);

  const hidePinnedStep = !step || !outOfSight;
  if (hidePinnedStep) return null;
  const state = drawnStateOf(step, 'running', awaitsApproval);
  const words = STEP_WORDS[state];
  return (
    <div className={cn('border-t border-ods-border py-[var(--spacing-system-xxs)]', className)}>
      <Button
        variant="row"
        data-tone="inline"
        type="button"
        onClick={() => {
          onShow();
          stepElement(scrollRef.current, plan.id)?.scrollIntoView({
            block: 'center',
            behavior: reducedMotion ? 'auto' : 'smooth',
          });
        }}
      >
        <span className="flex h-[1lh] w-4 shrink-0 items-center justify-center" aria-hidden>
          {state === 'doing' ? (
            <span className={cn('h-2 w-2 rounded-full bg-ods-flamingo-cyan', LIVE_PULSE_CLASS)} />
          ) : (
            <StepMark state={state} />
          )}
        </span>
        <span className="min-w-0 flex-1 truncate">
          <span className="sr-only">{title}:</span> Step {number} of {steps.length} · {step.text}
          {words && ` · ${words.label}`}
        </span>
        <span className="shrink-0 font-bold text-ods-text-primary">
          Show <span className="sr-only">the plan</span>
        </span>
      </Button>
    </div>
  );
}
