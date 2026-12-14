'use client';

/**
 * The step a playbook waits on, over the composer: what is asked and the two answers. The card with the steps opens the
 * answer, so a long one scrolls it away just when it asks; the question stays where the person writes instead.
 *
 * It takes no focus and blocks nothing: the person may type an answer of their own, and it leaves with the run's next
 * turn. The answers are plain words, sent like any message. The card itself only says that the step waits.
 */

import type { ChatMessage } from '../../chat-protocol/chat-message';
import type { ChatPlaybookStepsPart } from '../../chat-protocol/playbook';
import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { StatusLine } from '../ui/status-line';
import type { ChatMessageActions } from './types/message.types';

/** The step the last answer stopped at for the person's OK; null when nothing waits for them. */
export function waitingStepOf(
  messages: readonly ChatMessage[],
): { number: number; total: number; text: string } | null {
  const last = messages[messages.length - 1];
  if (last?.role !== 'assistant') return null;
  const cards = last.parts.filter((part): part is ChatPlaybookStepsPart => part.type === 'data-playbook-steps');
  const card = cards[cards.length - 1];
  // The IT admin answers where they are asked, not here.
  const index = card?.data.steps.findIndex(step => step.state === 'waiting' && step.approval !== 'admin') ?? -1;
  return card && index !== -1
    ? { number: index + 1, total: card.data.steps.length, text: card.data.steps[index].text }
    : null;
}

export interface PlaybookApprovalBarProps {
  messages: readonly ChatMessage[];
  /** The chat's actions: `continuePlaybook` sends the answer, and is absent while nothing can be answered. */
  actions: ChatMessageActions;
  className?: string;
}

export function PlaybookApprovalBar({ messages, actions, className }: PlaybookApprovalBarProps) {
  const onAnswer = actions.continuePlaybook;
  const step = onAnswer ? waitingStepOf(messages) : null;
  if (!onAnswer || !step) return null;
  return (
    <section
      aria-label="Waits for your OK"
      className={cn('shrink-0 duration-200 animate-in fade-in-0 motion-reduce:animate-none', className)}
    >
      <div className="flex flex-wrap items-center gap-x-[var(--spacing-system-mf)] gap-y-[var(--spacing-system-xsf)] rounded-md border border-ods-border bg-ods-card p-[var(--spacing-system-sf)]">
        <div role="status" className="flex min-w-56 flex-1 flex-col gap-[var(--spacing-system-xxs)]">
          <StatusLine tone="waiting" label={`Step ${step.number} of ${step.total} waits for your OK`} />
          <p className="line-clamp-2 min-w-0 break-words text-ods-text-primary text-h6" title={step.text}>
            {step.text}
          </p>
        </div>
        <div className="flex shrink-0 gap-[var(--spacing-system-xsf)]">
          <Button size="small" onClick={() => onAnswer(`Yes, go on with step ${step.number}.`)}>
            Yes, go on
          </Button>
          <Button size="small" variant="outline" onClick={() => onAnswer(`Stop here, before step ${step.number}.`)}>
            Stop here
          </Button>
        </div>
      </div>
    </section>
  );
}
