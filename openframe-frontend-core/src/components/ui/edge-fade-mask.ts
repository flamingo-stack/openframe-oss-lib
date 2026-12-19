import type { CSSProperties } from 'react';

/** An edge of a box that can fade. */
export type FadeEdge = 'top' | 'bottom' | 'left' | 'right';

/** How far each edge's fade reaches into the box (px, or any CSS length); left out, `false` or null: that edge stays solid. */
export type FadeEdges = Partial<Record<FadeEdge, number | string | false | null>>;

/** The ODS "scroll gradient": how far an edge fade reaches into a scroller, in px. */
export const SCROLL_FADE_PX = 40;
/** How far a long list's top and bottom fade reach (a modal's or the sidebar's list), in px. */
export const LIST_FADE_PX = 64;
/** How far the chat panel's own lists fade (its welcome and its history), in px. */
export const CHAT_LIST_FADE_PX = 48;

const length = (size: number | string): string => (typeof size === 'number' ? `${size}px` : size);

/** One axis of the mask: transparent at a fading edge, opaque through the middle. */
function axisMask(
  direction: 'to bottom' | 'to right',
  start: FadeEdges[FadeEdge],
  end: FadeEdges[FadeEdge],
): string | null {
  if (!start && !end) return null;
  const stops = [
    ...(start ? ['transparent 0', `black ${length(start)}`] : []),
    ...(end ? [`black calc(100% - ${length(end)})`, 'transparent 100%'] : ['black 100%']),
  ];
  return `linear-gradient(${direction}, ${stops.join(', ')})`;
}

/**
 * THE edge fade every fading surface shares (a list, a scroller, a marquee wall, a clipped preview): the content ITSELF
 * goes transparent toward each edge given, so whatever lies behind shows through and the fade has no colour of its
 * own. It reads right on any ground (a tinted chat panel, a card, a gradient, the light theme), where a gradient painted
 * in a colour shows as a box the moment that colour is not exactly the surface's. Both axes at once intersect. Spread
 * the answer into the faded element's `style`; nothing when no edge fades.
 */
export function edgeFadeMask(edges: FadeEdges): CSSProperties | undefined {
  const layers = [axisMask('to bottom', edges.top, edges.bottom), axisMask('to right', edges.left, edges.right)].filter(
    (layer): layer is string => layer !== null,
  );
  if (layers.length === 0) return undefined;
  const mask = layers.join(', ');
  if (layers.length === 1) return { maskImage: mask, WebkitMaskImage: mask };
  return { maskImage: mask, WebkitMaskImage: mask, maskComposite: 'intersect', WebkitMaskComposite: 'source-in' };
}
