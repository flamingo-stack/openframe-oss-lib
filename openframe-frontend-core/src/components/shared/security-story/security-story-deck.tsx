'use client';

import { type CSSProperties, type PointerEventHandler, useState } from 'react';
import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { Button } from '../../ui/button/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { Span } from '../../ui/typography';
import { SecurityStoryStageCard } from './security-story-stage-card';

/**
 * Where a card stands, by how far it is from the front: each one behind is a step smaller and shows its top edge above
 * the one before it, 28px tall. Only the transform differs, so a card moves between them without the page being laid out.
 */
const SLOTS = [
  { transform: 'none', scale: 1, className: 'z-30 bg-ods-card' },
  { transform: 'translateY(-28px) scale(0.945)', scale: 0.945, className: 'z-20 bg-ods-menu-hover' },
  { transform: 'translateY(-56px) scale(0.89)', scale: 0.89, className: 'z-10 bg-ods-menu' },
] as const;
/** The room above the front card for the two edges behind it, kept however many stories there are. */
const DECK_CLASS = 'grid min-w-0 pt-14';
/** Every card in ONE grid cell, so all of them, and the deck, are as tall as the tallest. */
const CARD_CLASS =
  'relative min-w-0 origin-top overflow-hidden rounded-2xl border border-ods-border [grid-area:1/1] transition-[transform,background-color] duration-500 [transition-timing-function:cubic-bezier(0.05,0.7,0.1,1)] motion-reduce:transition-none';
/**
 * The stories change by a fade through: the leaving card is gone within 120ms (`deck-leave`'s first part) and only then
 * does the next one's story fade in, so two texts are never read through each other. A leaving card shows its edge's
 * title once it stands behind.
 */
const STORY_CLASS = 'h-full transition-opacity motion-reduce:transition-none';
const LEAVING_STORY_CLASS = 'opacity-0 delay-150 duration-0';
const LEAVING_EDGE_CLASS = '[animation-delay:150ms] [animation-fill-mode:backwards]';

export interface SecurityStoryDeckProps {
  /** The stories in full, in their order. Not needed while `loading`. */
  stories?: readonly SecurityStory[];
  /** The one in front. */
  index?: number;
  /** A card behind was pressed: bring this story to the front. */
  onSelect?: (index: number) => void;
  loading?: boolean;
  /** Fallback detail-href prefix when the host wires no `composeContentUrl`. Default `/stories`. */
  basePath?: string;
  className?: string;
  onPointerEnter?: PointerEventHandler<HTMLElement>;
  onPointerLeave?: PointerEventHandler<HTMLElement>;
}

/**
 * A deck of stories: the open one in front, the next two standing behind it with their short titles on the edges that
 * show, each edge a way to bring its story to the front (the same as its tab in the list beside the deck; the keyboard
 * has the tabs). When the story changes, the front card drops away and goes to the back while the next one rises into
 * its place; under reduced motion they change places at once.
 *
 * Every story's card is in the page, so its links are there for a search engine and nothing is built when it comes up.
 */
export function SecurityStoryDeck({
  stories = [],
  index = 0,
  onSelect,
  loading: loadingProp,
  basePath,
  className,
  ...hover
}: SecurityStoryDeckProps) {
  const loading = useLoadingScope() || !!loadingProp;
  // The card that was in front before this one: it is the one that drops away (state derived during render).
  const [shown, setShown] = useState<{ front: number; left: number | null }>({ front: index, left: null });
  if (shown.front !== index) setShown({ front: index, left: shown.front });

  if (loading)
    return (
      <div className={cn(DECK_CLASS, className)} aria-hidden="true">
        {SLOTS.map((slot, depth) => (
          <div key={slot.scale} className={cn(CARD_CLASS, slot.className)} style={{ transform: slot.transform }}>
            {depth === 0 && <SecurityStoryStageCard loading />}
          </div>
        ))}
      </div>
    );
  return (
    <div className={cn(DECK_CLASS, className)} {...hover}>
      {stories.map((story, i) => {
        const depth = (i - index + stories.length) % stories.length;
        const slot = SLOTS[Math.min(depth, SLOTS.length - 1)];
        const isFront = depth === 0;
        const isLeaving = shown.left === i && !isFront;
        return (
          <div
            key={story.slug}
            data-depth={depth}
            className={cn(
              CARD_CLASS,
              slot.className,
              isLeaving && 'animate-deck-leave motion-reduce:animate-none',
              depth >= SLOTS.length && 'invisible',
            )}
            style={{ transform: slot.transform, '--deck-slot': slot.transform } as CSSProperties}
          >
            <div
              inert={!isFront}
              className={cn(
                STORY_CLASS,
                isFront ? 'opacity-100 delay-100 duration-200' : isLeaving ? LEAVING_STORY_CLASS : 'opacity-0',
              )}
            >
              <SecurityStoryStageCard story={story} basePath={basePath} />
            </div>
            {!isFront && (
              <Button
                variant="row"
                data-tone="link"
                // A second way to its tab, for a pointer: read out, the list would say every story twice.
                aria-hidden="true"
                tabIndex={-1}
                onClick={() => onSelect?.(i)}
                className={cn(
                  'group/edge absolute inset-x-0 top-0 h-8 animate-fade-in py-0 motion-reduce:animate-none',
                  isLeaving && LEAVING_EDGE_CLASS,
                )}
              >
                {/* The card is drawn smaller, its words are not. */}
                <Span
                  size="h6"
                  tone="secondary"
                  className="min-w-0 origin-left truncate transition-colors group-hover/edge:text-ods-text-primary"
                  style={{ transform: `scale(${1 / slot.scale})`, width: `${slot.scale * 100}%` }}
                >
                  {story.shortTitle ?? story.title}
                </Span>
              </Button>
            )}
          </div>
        );
      })}
    </div>
  );
}
