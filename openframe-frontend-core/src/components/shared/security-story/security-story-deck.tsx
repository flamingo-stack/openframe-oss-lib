'use client';

import type { PointerEventHandler, ReactNode } from 'react';
import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { Button } from '../../ui/button/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { Span } from '../../ui/typography';
import { SecurityStoryStageCard } from './security-story-stage-card';

/**
 * Where a card stands, by how far it is from the front: each one behind is a step smaller and shows its top edge above
 * the one before it, 28px tall.
 */
const SLOTS = [
  { transform: 'none', scale: 1, order: 'z-30' },
  { transform: 'translateY(-28px) scale(0.945)', scale: 0.945, order: 'z-20' },
  { transform: 'translateY(-56px) scale(0.89)', scale: 0.89, order: 'z-10' },
] as const;
const slotOf = (depth: number) => SLOTS[Math.min(depth, SLOTS.length - 1)];
/** The shade of an edge that shows, by its card's place: a wash over the card's own ground, gone 40px down. */
const EDGE_SHADE = ['opacity-0', 'opacity-100', 'opacity-60'] as const;

/**
 * How the deck moves. ONE spring for everything that moves (`ease-spring`: no bounce), on `transform` and `opacity`
 * alone, which the browser's compositor runs by itself however busy the page is. Transitions, never keyframes: a change
 * of mind midway goes on from where the cards are. Nothing teleports, and no moment shows an empty card: the frames
 * change places while, on top of them, the story that leaves fades as the next one comes up in its place.
 */
const MOVE_CLASS =
  'origin-top transition-transform [transition-duration:600ms] ease-spring motion-reduce:transition-none';
const FADE_CLASS = 'transition-opacity duration-200 motion-reduce:transition-none';

/** The room above the front card for the two edges behind it, kept however many stories there are. */
const DECK_CLASS = 'isolate grid min-w-0 pt-14';
/** Frames and stories share ONE grid cell, so all of them, and the deck, are as tall as the tallest story. */
const CELL_CLASS = 'min-w-0 [grid-area:1/1]';
const FRAME_CLASS = cn(
  CELL_CLASS,
  MOVE_CLASS,
  'relative overflow-hidden rounded-2xl border border-ods-border bg-ods-card',
);
/** Over every frame, whichever is in front. */
const STORY_CLASS = cn(CELL_CLASS, 'z-40');
/**
 * Where a story that is not in front waits: a hint of its card's place behind, not the place itself. Two stories cross
 * for a tenth of a second, and this close together they read as one changing, where 28px apart they read as two texts.
 */
const STORY_BEHIND = 'translateY(-8px) scale(0.985)';

/** One card without its story: its ground, its border and the shade of its edge. */
function DeckFrame({ depth, children }: { depth: number; children?: ReactNode }) {
  const slot = slotOf(depth);
  return (
    <div
      data-depth={depth}
      className={cn(FRAME_CLASS, slot.order, depth >= SLOTS.length && 'invisible')}
      style={{ transform: slot.transform }}
    >
      <div
        aria-hidden="true"
        className={cn(
          'pointer-events-none absolute inset-x-0 top-0 h-10 bg-gradient-to-b from-ods-menu-hover to-transparent',
          FADE_CLASS,
          EDGE_SHADE[Math.min(depth, EDGE_SHADE.length - 1)],
        )}
      />
      {children}
    </div>
  );
}

export interface SecurityStoryDeckProps {
  /** The stories in full, in their order. Not needed while `loading`. */
  stories?: readonly SecurityStory[];
  /** The one in front. */
  index?: number;
  /** A card behind was pressed: bring this story to the front. */
  onSelect?: (index: number) => void;
  loading?: boolean;
  /** The path of the records' pages, for a row the server answers with no address. Default `/stories`. */
  basePath?: string;
  /** The host serves a "How Mingo fixes it" page under each story: the link on its card opens that page. */
  fixPages?: boolean;
  className?: string;
  onPointerEnter?: PointerEventHandler<HTMLElement>;
  onPointerLeave?: PointerEventHandler<HTMLElement>;
}

/**
 * A deck of stories: the open one in front, the next two standing behind it with their short titles on the edges that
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
  basePath,
  fixPages,
  className,
  ...hover
}: SecurityStoryDeckProps) {
  const loading = useLoadingScope() || !!loadingProp;
  if (loading)
    return (
      <div className={cn(DECK_CLASS, className)} aria-hidden="true">
        {SLOTS.map((slot, depth) => (
          <DeckFrame key={slot.scale} depth={depth} />
        ))}
        <div className={STORY_CLASS}>
          <SecurityStoryStageCard loading />
        </div>
      </div>
    );
  const depthOf = (i: number) => (i - index + stories.length) % stories.length;
  return (
    <div className={cn(DECK_CLASS, className)} {...hover}>
      {stories.map((story, i) => {
        const depth = depthOf(i);
        const { scale } = slotOf(depth);
        return (
          <DeckFrame key={story.slug} depth={depth}>
            <Button
              variant="row"
              data-tone="link"
              // A second way to its tab, for a pointer: read out, the list would say every story twice.
              aria-hidden="true"
              tabIndex={-1}
              onClick={() => onSelect?.(i)}
              className={cn(
                'group/edge absolute inset-x-0 top-0 h-8 py-0',
                FADE_CLASS,
                depth === 0 && 'pointer-events-none opacity-0',
              )}
            >
              {/* The card is drawn smaller, its words are not. */}
              <Span
                size="h6"
                tone="secondary"
                className={cn(MOVE_CLASS, 'min-w-0 origin-left truncate group-hover/edge:text-ods-text-primary')}
                style={{ transform: `scale(${1 / scale})`, width: `${slotOf(1).scale * 100}%` }}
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
            className={cn(STORY_CLASS, MOVE_CLASS)}
            style={{ transform: depth === 0 ? 'none' : STORY_BEHIND }}
          >
            <div className={cn('h-full', FADE_CLASS, depth === 0 ? 'opacity-100' : 'opacity-0')}>
              <SecurityStoryStageCard story={story} basePath={basePath} fixPage={fixPages} />
            </div>
          </div>
        );
      })}
    </div>
  );
}
