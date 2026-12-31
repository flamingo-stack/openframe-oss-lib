'use client';

import { forwardRef, useEffect, useId, useState } from 'react';

import { cn } from '../../utils/cn';
import { Chevron02LeftIcon, Chevron02RightIcon } from '../icons-v2-generated';
import { Button } from '../ui/button';
import { OwnAnswerRow } from './own-answer-row';
import type { AskDisplayProps } from './types';

/** Why the card is locked. Surfaced twice on purpose: as the veil's `title`
 *  (mouse) and as the group's `aria-describedby` text (keyboard / screen
 *  reader) — a disabled control that doesn't say why reads as a bug. */
const LOCKED_HINT = 'This question was already answered';

/**
 * `data-ask` part — the assistant asking WHICH reading of an ambiguous question it
 * should answer, as a card of numbered options instead of prose bullets
 * (Figma 1:13775).
 *
 * The one card for it in every chat: the hub's and OpenFrame's. Picking a row
 * sends its `label` verbatim as the user's next message, so the row text IS the
 * protocol.
 *
 * Without `onSelect` the card renders LOCKED — dimmed under a veil, rows
 * `disabled`, not-allowed cursor. That is the normal end state: `ChatMessageList`
 * withholds the handler as soon as any user message follows the card, because
 * the question it asked has been answered and re-clicking it would send a stale
 * label into a conversation that moved on. Same state on observer surfaces,
 * where a click would post into someone else's dialog.
 *
 * A run of consecutive `data-ask` parts is one card with a pager ("1 of 2"), so a
 * turn that asks twice reads as a single block. With one card the pager is
 * absent entirely — there is nothing to page through.
 *
 * Its last row takes the person's own words, unless `listedOnly`: a playbook that takes only what its questions list.
 */
const AskDisplay = forwardRef<HTMLDivElement, AskDisplayProps>(
  ({ className, cards, onSelect, listedOnly = false, ...props }, ref) => {
    const [index, setIndex] = useState(0);
    const lockedHintId = useId();

    // A shrinking run (parts replaced mid-stream) must not strand the pager
    // past the end — clamp instead of rendering an undefined card.
    useEffect(() => {
      setIndex(current => (current < cards.length ? current : Math.max(0, cards.length - 1)));
    }, [cards.length]);

    const active = cards[Math.min(index, cards.length - 1)];
    if (!active) return null;

    const showPager = cards.length > 1;
    const isInteractive = !!onSelect;

    return (
      <div
        ref={ref}
        role="group"
        aria-label={active.question}
        // A disabled control must say WHY. The veil's `title` is a mouse-only
        // affordance, so the same sentence is also carried as group description
        // text — that is what a screen-reader user hears on entering the card,
        // instead of two silently "dimmed" buttons.
        aria-describedby={isInteractive ? undefined : lockedHintId}
        className={cn(
          'flex flex-col gap-[var(--spacing-system-s)] rounded-md border border-ods-border bg-ods-bg p-[var(--spacing-system-s)]',
          className,
        )}
        {...props}
      >
        <div className="flex items-center gap-[var(--spacing-system-m)]">
          <p className="min-w-0 flex-1 break-words text-ods-text-primary text-h4">{active.question}</p>
          {showPager && (
            <div className="flex shrink-0 items-center gap-[var(--spacing-system-xxs)]">
              <Button
                variant="bare"
                size="icon-sm"
                type="button"
                aria-label="Previous question"
                onClick={() => setIndex(current => (current > 0 ? current - 1 : cards.length - 1))}
              >
                <Chevron02LeftIcon size={16} />
              </Button>
              <span className="whitespace-nowrap text-ods-text-secondary text-h6">
                {index + 1} of {cards.length}
              </span>
              <Button
                variant="bare"
                size="icon-sm"
                type="button"
                aria-label="Next question"
                onClick={() => setIndex(current => (current < cards.length - 1 ? current + 1 : 0))}
              >
                <Chevron02RightIcon size={16} />
              </Button>
            </div>
          )}
        </div>

        {/* Locked state = the rows' own `disabled` (assistive tech hears
            "dimmed button", focus skips them, clicks can't fire) PLUS a veil
            over the whole block. The veil is what makes it READ as locked: it
            greys the answers down to caption weight without touching their
            markup, and — sitting above the rows — it owns the pointer, so the
            not-allowed cursor and the "why" tooltip show anywhere over the
            list, not just on a row. The pager stays live above it: paging is
            reading, not answering. */}
        <div className="relative">
          <div className="flex flex-col overflow-hidden rounded-md border border-ods-border">
            {/* Rows carry the divider on their TOP edge except the first, so the
                list never ends on a hanging border. */}
            {active.options.map((option, optionIndex) => (
              <Button
                variant="row"
                key={`${option.label}-${optionIndex}`}
                type="button"
                disabled={!isInteractive}
                onClick={() => onSelect?.(option.label)}
              >
                <span className="shrink-0 text-ods-text-secondary text-h4">{optionIndex + 1}.</span>
                <span className="flex min-w-0 flex-1 flex-col">
                  <span className="break-words text-ods-text-primary text-h4">{option.label}</span>
                  {option.description && (
                    <span className="break-words text-ods-text-secondary text-h6">{option.description}</span>
                  )}
                </span>
              </Button>
            ))}
            {!listedOnly && <OwnAnswerRow key={active.question} number={active.options.length + 1} onSend={onSelect} />}
          </div>
          {!isInteractive && (
            <>
              <span id={lockedHintId} className="sr-only">
                {LOCKED_HINT}
              </span>
              <div
                aria-hidden="true"
                title={LOCKED_HINT}
                className="absolute inset-0 cursor-not-allowed rounded-md bg-ods-bg/40"
              />
            </>
          )}
        </div>
      </div>
    );
  },
);

AskDisplay.displayName = 'AskDisplay';

export { AskDisplay };
