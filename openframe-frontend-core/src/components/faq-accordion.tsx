'use client';

import * as AccordionPrimitive from '@radix-ui/react-accordion';
import { useState } from 'react';
import { cn } from '../utils/cn';
import { faqItemAnchor } from '../utils/faq-anchor';
import { FaqAnswer } from './faq/faq-answer';
import { Chevron02DownIcon } from './icons-v2-generated/arrows/chevron-02-down-icon';
import { TextLineSkeleton } from './loading/unified-skeleton';
import { LoadingItems, useLoadingScope } from './ui/loading-scope';

export interface FaqItem {
  id: number | string;
  question: string;
  /** Markdown. */
  answer: string;
}

interface FaqAccordionProps {
  items: FaqItem[];
  defaultOpenIds?: (number | string)[];
  /** The questions are still being read: the accordion draws its skeleton. A loading scope does the same. */
  loading?: boolean;
  /** Rows the skeleton draws: the questions the host reads. Default the items' count, else
   *  `FAQ_ACCORDION_SKELETON_ROWS`. */
  skeletonCount?: number;
  /**
   * The skeleton rows' lines on a phone, a pattern repeated down the list, when the host knows its questions' length (a
   * security story's questions, "Is my company affected by the … flaw?", take two or three). Default
   * `FAQ_PHONE_LINES`.
   */
  skeletonPhoneLines?: readonly number[];
}

/** The list's layout, read by the accordion and by its skeleton, so the skeleton is the accordion's size. */
const LIST_CLASS = 'flex flex-col gap-[var(--spacing-system-sf)]';
/** A question's own card (its anchor offset under the sticky nav), read by the rows and by the loading rows. */
const CARD_CLASS = 'scroll-mt-24 overflow-hidden rounded-lg border border-ods-border bg-ods-card';
/** An open row's question sits closer to its answer than to the card's edge. */
const ROW_CLASS =
  'flex w-full items-center gap-[var(--spacing-system-lf)] px-[var(--spacing-system-lf)] py-[var(--spacing-system-mf)] text-left transition-[padding] duration-300 ease-in-out data-[state=open]:pb-[var(--spacing-system-xsf)] motion-reduce:transition-none';
/** The answer's collapse, in step with the question's padding above it: same time, same curve. */
const COLLAPSE_CLASS =
  'grid grid-rows-[0fr] opacity-0 transition-[grid-template-rows,opacity] duration-300 ease-in-out group-data-[state=open]/faq:grid-rows-[1fr] group-data-[state=open]/faq:opacity-100 motion-reduce:transition-none';
const QUESTION_CLASS = 'text-ods-text-primary text-h3';
const QUESTION_TEXT_CLASS = 'min-w-0 flex-1 break-words';
const CHEVRON_CLASS = 'shrink-0 text-ods-text-secondary';
const CHEVRON_SIZE = 20;
/**
 * Rows the accordion's skeleton draws when not told how many: a typical count for a list of questions whose host
 * states no count (a host that fetches with a count passes it, and the skeleton draws exactly that, at every width).
 */
export const FAQ_ACCORDION_SKELETON_ROWS = 12;
/**
 * A skeleton row's question lines on a phone (one from `content-md`, where a question fits a line), a pattern repeated
 * down the list: typically about every other question wraps on a phone, so the skeleton alternates, starting with a
 * wrapping row.
 */
export const FAQ_PHONE_LINES: readonly number[] = [2, 1];
const phoneLinesAt = (pattern: readonly number[], index: number) =>
  pattern.length > 0 ? pattern[index % pattern.length] : 1;

export function FaqAccordion({
  items,
  defaultOpenIds = [],
  loading: loadingProp,
  skeletonCount,
  skeletonPhoneLines,
}: FaqAccordionProps) {
  const [openIds, setOpenIds] = useState(() => defaultOpenIds.map(String));
  // In a loading scope the items are the empty record: the accordion is its skeleton.
  const loading = useLoadingScope() || !!loadingProp;
  if (loading)
    return (
      <FaqAccordionSkeleton count={skeletonCount ?? (items.length || undefined)} phoneLines={skeletonPhoneLines} />
    );

  return (
    <AccordionPrimitive.Root type="multiple" value={openIds} onValueChange={setOpenIds} className={LIST_CLASS}>
      {items.map(item => (
        <AccordionPrimitive.Item
          key={item.id}
          value={String(item.id)}
          // Per-row anchor: chat citation chips (`/faqs#faq-item-<id>`) land here via the browser's own hash scroll
          // AND via `FaqSection`'s tween. `scroll-mt-24` keeps the question below the sticky nav.
          id={faqItemAnchor(item.id)}
          className={cn(CARD_CLASS, 'group/faq transition-colors has-[button:hover]:bg-ods-bg-hover')}
          // A question is a read list's row: how many there are is the data's.
          data-loading-item
        >
          <AccordionPrimitive.Header className={QUESTION_CLASS}>
            <AccordionPrimitive.Trigger
              className={cn(
                ROW_CLASS,
                'rounded-lg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ods-focus',
              )}
            >
              <span className={QUESTION_TEXT_CLASS}>{item.question}</span>
              <Chevron02DownIcon
                aria-hidden="true"
                size={CHEVRON_SIZE}
                className={cn(
                  CHEVRON_CLASS,
                  'transition-transform duration-300 group-data-[state=open]/faq:rotate-180 motion-reduce:transition-none',
                )}
              />
            </AccordionPrimitive.Trigger>
          </AccordionPrimitive.Header>
          {/* Mounted while closed (`forceMount`), so every answer is in the page's HTML. The grid 1fr->0fr collapse sits
              INSIDE the Radix part: Radix turns that element's own transitions off to measure it on every toggle, which
              made the answer appear at once and the card jump. */}
          <AccordionPrimitive.Content forceMount>
            <div className={COLLAPSE_CLASS}>
              {/* `inert` while closed: a link in an answer nobody sees takes no keyboard focus. break-words: a long URL
                  has no wrap opportunity, and the card would clip it on a phone. */}
              <div className="min-h-0 overflow-hidden" inert={!openIds.includes(String(item.id))}>
                <div className="break-words px-6 pb-4 text-ods-text-secondary text-h6">
                  <FaqAnswer answer={item.answer} />
                </div>
              </div>
            </div>
          </AccordionPrimitive.Content>
        </AccordionPrimitive.Item>
      ))}
    </AccordionPrimitive.Root>
  );
}

/**
 * The accordion while its questions are read: the list of `count` closed cards, each question a bar (two
 * lines on a phone, one from `content-md`) inside the row's own `h3`, the chevron real.
 */
function FaqAccordionSkeleton({
  count = FAQ_ACCORDION_SKELETON_ROWS,
  phoneLines = FAQ_PHONE_LINES,
  className,
}: {
  count?: number;
  phoneLines?: readonly number[];
  className?: string;
}) {
  return (
    <div className={cn(LIST_CLASS, className)} aria-hidden>
      <LoadingItems count={count}>
        {i => (
          <div className={CARD_CLASS} data-loading-item>
            <h3 className={QUESTION_CLASS}>
              <span className={ROW_CLASS}>
                <span className={QUESTION_TEXT_CLASS}>
                  {/* A typical question's lines: `phoneLines` on a phone; one from `content-md`. */}
                  {phoneLinesAt(phoneLines, i) > 1 ? (
                    <>
                      <TextLineSkeleton
                        type="inherit"
                        as="span"
                        lines={phoneLinesAt(phoneLines, i)}
                        className="w-5/6 content-md:hidden"
                      />
                      <TextLineSkeleton type="inherit" as="span" className="hidden w-5/6 content-md:block" />
                    </>
                  ) : (
                    <TextLineSkeleton type="inherit" as="span" className="w-5/6" />
                  )}
                </span>
                <Chevron02DownIcon aria-hidden="true" size={CHEVRON_SIZE} className={CHEVRON_CLASS} />
              </span>
            </h3>
          </div>
        )}
      </LoadingItems>
    </div>
  );
}
