import type React from 'react';
import { cn } from '../../../utils/cn';

/**
 * THE card surface of every content and admin card: a rounded border on the
 * page's own background (a card is its border, never a second surface), an
 * accent border and a soft glow on hover, no lift. `isolate` gives the card its
 * own stacking context, so a cover that scales on hover keeps the rounded clip
 * (without it the top corners turn square for the length of the transition).
 *
 * `AdminContentCard` (cover cards) and every admin card with its own layout
 * (a thumbnail row, a table of facts, a row of actions) draw this frame, so the
 * design changes in ONE place.
 */
export const CONTENT_CARD_FRAME_CLASS = cn(
  'group isolate overflow-hidden rounded-2xl',
  'border border-ods-border bg-transparent',
  'transition-[border-color,box-shadow] duration-300 ease-out',
  'hover:border-ods-accent hover:shadow-lg hover:shadow-ods-accent/[0.08]',
);

/** The same frame with no hover: a card's loading skeleton, or a card that opens nothing. */
export const CONTENT_CARD_SKELETON_FRAME_CLASS = 'overflow-hidden rounded-2xl border border-ods-border bg-transparent';

export interface ContentCardFrameProps extends React.HTMLAttributes<HTMLElement> {
  /**
   * The element: an `article` for a card that stands alone, a `div` inside a list
   * item, an `a` for a card that IS its link (it takes `href`, `target`, `rel`).
   */
  as?: 'article' | 'div' | 'li' | 'a';
  href?: string;
  target?: React.HTMLAttributeAnchorTarget;
  rel?: string;
  /** Default true: the frame lights up under the pointer. False for a card a click does nothing on. */
  interactive?: boolean;
}

export function ContentCardFrame({
  as: Tag = 'article',
  interactive = true,
  className,
  children,
  ...rest
}: ContentCardFrameProps) {
  const frame = interactive ? CONTENT_CARD_FRAME_CLASS : CONTENT_CARD_SKELETON_FRAME_CLASS;
  return (
    <Tag className={cn(frame, Tag === 'a' && 'no-underline', className)} {...rest}>
      {children}
    </Tag>
  );
}
