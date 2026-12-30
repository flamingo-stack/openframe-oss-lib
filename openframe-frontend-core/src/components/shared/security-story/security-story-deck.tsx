'use client';

import type { HTMLAttributes, PointerEventHandler, ReactNode } from 'react';
import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { Button } from '../../ui/button/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { Span } from '../../ui/typography';
import { SecurityStoryStageCard } from './security-story-stage-card';

/** How much of a card behind shows above the one before it: its padding and most of its title, whose foot the next card covers. */
const EDGE_PX = 24;
/** How much smaller each card is than the one before it. */
const SCALE_STEP = 0.03;
const scaleOf = (depth: number) => 1 - depth * SCALE_STEP;
/** Where a card stands, by how far it is from the front, over the cards behind it. */
const placeOf = (depth: number, count: number) => ({
  transform: depth === 0 ? 'none' : `translateY(${-depth * EDGE_PX}px) scale(${scaleOf(depth)})`,
  zIndex: count - depth,
});
/** How far a card behind has sunk into the page: the page's own ground over the card's, more on each one further back. */
const sunkBy = (depth: number) => 1 - 0.7 ** depth;

/**
 * How the deck moves. ONE spring for everything that moves (`ease-spring`: no bounce), on `transform` and `opacity`
 * alone, which the browser's compositor runs by itself however busy the page is. Transitions, never keyframes: a change
 * of mind midway goes on from where the cards are. Nothing teleports, and no moment shows an empty card: the frames
 * change places while, on top of them, the story that leaves fades as the next one comes up in its place.
 */
const MOVE_CLASS =
  'origin-top transition-transform [transition-duration:600ms] ease-spring motion-reduce:transition-none';
const FADE_CLASS = 'transition-opacity duration-200 motion-reduce:transition-none';

const DECK_CLASS = 'isolate grid min-w-0';
/**
 * The room above the front card for the edges of the cards behind it, in px: how far down what stands beside a deck of
 * `count` stories starts to be level with its front card.
 */
export const securityStoryDeckRoom = (count: number) => Math.max(count - 1, 0) * EDGE_PX;
/** Frames and stories share ONE grid cell, so all of them, and the deck, are as tall as the tallest story. */
const CELL_CLASS = 'min-w-0 [grid-area:1/1]';
const FRAME_CLASS = cn(
  CELL_CLASS,
  MOVE_CLASS,
  'relative overflow-hidden rounded-2xl border border-ods-border bg-ods-card',
);
/**
 * Where a story that is not in front waits: a hint of its card's place behind, not the place itself. Two stories cross
 * for a tenth of a second, and this close together they read as one changing, where an edge apart they read as two texts.
 */
const STORY_BEHIND = 'translateY(-8px) scale(0.985)';

/** One card without its story: its ground and its border, sunk into the page by how far back it stands. */
function DeckFrame({
  depth,
  count,
  children,
  ...rest
}: { depth: number; count: number; children?: ReactNode } & HTMLAttributes<HTMLDivElement>) {
  return (
    <div {...rest} data-depth={depth} className={FRAME_CLASS} style={placeOf(depth, count)}>
      <div
        aria-hidden="true"
        className={cn('pointer-events-none absolute inset-0 bg-ods-bg', FADE_CLASS)}
        style={{ opacity: sunkBy(depth) }}
      />
      {children}
    </div>
  );
}

export interface SecurityStoryDeckProps {
  /** The stories in full, in their order: a card each, so pass as many as should stand in the deck. Not needed while `loading`. */
  stories?: readonly SecurityStory[];
  /** The one in front. */
  index?: number;
  /** A card behind was pressed: bring this story to the front. */
  onSelect?: (index: number) => void;
  loading?: boolean;
  /** How many cards stand in the deck while it loads: as many as the stories it will hold. */
  skeletonCount: number;
  /** The host serves a "How Mingo fixes it" page under each story: the link on its card opens that page. */
  fixPages?: boolean;
  className?: string;
  onPointerEnter?: PointerEventHandler<HTMLElement>;
  onPointerLeave?: PointerEventHandler<HTMLElement>;
}

/**
 * A deck of stories: the open one in front, every other standing behind it with their short titles on the edges that
 * show, each edge a way to bring its story to the front (the same as its tab in the list beside the deck; the keyboard
 * has the tabs). When the story changes, every card moves to its new place at once on one spring; under reduced motion
 * they change places with none.
 *
 * Every story is in the page, so its links are there for a search engine and nothing is built when it comes up.
 */
export function SecurityStoryDeck({
  stories = [],
  index = 0,
  onSelect,
  loading: loadingProp,
  skeletonCount,
  fixPages,
  className,
  ...hover
}: SecurityStoryDeckProps) {
  const loading = useLoadingScope() || !!loadingProp;
  if (loading)
    return (
      <div
        className={cn(DECK_CLASS, className)}
        style={{ paddingTop: securityStoryDeckRoom(skeletonCount) }}
        aria-hidden="true"
      >
        {Array.from({ length: skeletonCount }, (_, depth) => (
          <DeckFrame key={depth} data-loading-item depth={depth} count={skeletonCount} />
        ))}
        <div className={CELL_CLASS} style={{ zIndex: skeletonCount + 1 }}>
          <SecurityStoryStageCard loading />
        </div>
      </div>
    );
  const count = stories.length;
  const depthOf = (i: number) => (i - index + count) % count;
  return (
    <div className={cn(DECK_CLASS, className)} style={{ paddingTop: securityStoryDeckRoom(count) }} {...hover}>
      {stories.map((story, i) => {
        const depth = depthOf(i);
        const scale = scaleOf(depth);
        return (
          <DeckFrame key={story.slug} data-loading-item depth={depth} count={count}>
            <Button
              variant="row"
              data-tone="link"
              // A second way to its tab, for a pointer: read out, the list would say every story twice.
              aria-hidden="true"
              tabIndex={-1}
              onClick={() => onSelect?.(i)}
              className={cn(
                // Laid out as a card is, taller than its edge: the card in front covers the rest.
                'group/edge absolute inset-x-0 top-0 h-auto items-start px-[var(--spacing-system-lf)] pb-0 pt-[var(--spacing-system-sf)]',
                FADE_CLASS,
                depth === 0 && 'pointer-events-none opacity-0',
              )}
            >
              {/* The card is drawn smaller, its words are not. */}
              <Span
                size="h6"
                tone="secondary"
                className={cn(MOVE_CLASS, 'min-w-0 origin-top-left truncate group-hover/edge:text-ods-text-primary')}
                style={{ transform: `scale(${1 / scale})`, width: `${scale * 100}%` }}
              >
                {story.shortTitle ?? story.title}
              </Span>
            </Button>
          </DeckFrame>
        );
      })}
      {stories.map((story, i) => {
        const depth = depthOf(i);
        return (
          <div
            key={story.slug}
            data-story
            inert={depth !== 0}
            className={cn(CELL_CLASS, MOVE_CLASS)}
            // Over every frame, whichever is in front.
            style={{ transform: depth === 0 ? 'none' : STORY_BEHIND, zIndex: count + 1 }}
          >
            <div className={cn('h-full', FADE_CLASS, depth === 0 ? 'opacity-100' : 'opacity-0')}>
              <SecurityStoryStageCard story={story} fixPage={fixPages} />
            </div>
          </div>
        );
      })}
    </div>
  );
}
