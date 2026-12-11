import type { HTMLAttributes, ReactNode } from 'react';

import { cn } from '../../utils/cn';
import { TextLineSkeleton } from '../loading/unified-skeleton';

/**
 * THE text of a page: an ODS type step and an ODS tone, never a raw `<p className="text-h6 text-ods-…">` or
 * `<span className="text-h5 …">`. `P` is a paragraph, `Span` a run inside a line; both take the same two props, so one
 * place decides how a sentence reads wherever it is drawn.
 */

/** The ODS text tones (`inherit`: the surrounding element's colour, for a run inside a coloured line). */
export const TYPOGRAPHY_TONE_CLASS = {
  primary: 'text-ods-text-primary',
  secondary: 'text-ods-text-secondary',
  tertiary: 'text-ods-text-tertiary',
  muted: 'text-ods-text-muted',
  accent: 'text-ods-accent',
  error: 'text-ods-error',
  warning: 'text-ods-warning',
  success: 'text-ods-success',
  inherit: '',
} as const;

/** The ODS type steps (`badge`: a badge's stamp; `inherit`: the surrounding element's step). */
export const TYPOGRAPHY_SIZE_CLASS = {
  h1: 'text-h1',
  h2: 'text-h2',
  h3: 'text-h3',
  h4: 'text-h4',
  h5: 'text-h5',
  h6: 'text-h6',
  code: 'text-code',
  badge: 'text-badge',
  inherit: '',
} as const;

export type TypographyTone = keyof typeof TYPOGRAPHY_TONE_CLASS;
export type TypographySize = keyof typeof TYPOGRAPHY_SIZE_CLASS;

export interface TypographyProps extends Omit<HTMLAttributes<HTMLElement>, 'children'> {
  children?: ReactNode;
  /** Default `primary`. */
  tone?: TypographyTone;
  /** Default `h6`, the size of copy in cards, modals and drawers; `h4` for body text. */
  size?: TypographySize;
  /**
   * The text is read data still being read: one line of its own type step, in its box. Only when told: most copy is
   * fixed and reads the same in a loading scope.
   */
  loading?: boolean;
}

/** The classes of a `P` or a `Span` at this size and tone, for an element that must stay another tag (a `dd`, a link). */
export function typographyClass(size: TypographySize = 'h6', tone: TypographyTone = 'primary'): string {
  return cn(TYPOGRAPHY_SIZE_CLASS[size], TYPOGRAPHY_TONE_CLASS[tone]);
}

function lineSkeleton(size: TypographySize) {
  // Spans, not divs: a <div> inside a <p> is invalid HTML, and React reports it as a hydration error.
  return (
    <TextLineSkeleton
      type={size === 'badge' ? 'h6' : size}
      as="span"
      className={size === 'inherit' ? 'w-24' : 'w-2/3'}
    />
  );
}

/** A paragraph of copy. */
export function P({ children, tone = 'primary', size = 'h6', className, loading, ...rest }: TypographyProps) {
  return (
    <p {...rest} className={cn(typographyClass(size, tone), className)}>
      {loading ? lineSkeleton(size) : children}
    </p>
  );
}

/** A run of text inside a line (a label, a count, a date). */
export function Span({ children, tone = 'primary', size = 'h6', className, loading, ...rest }: TypographyProps) {
  return (
    <span {...rest} className={cn(typographyClass(size, tone), className)}>
      {loading ? lineSkeleton(size) : children}
    </span>
  );
}
