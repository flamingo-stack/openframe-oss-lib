import { cn } from '../../utils/cn';
import { BRAND_NAME } from '../../utils/platform-identity';
import { FlamingoMarkIcon } from '../icons-v2-generated/logos/flamingo-mark-icon';

export interface ByFlamingoProps {
  className?: string;
}

/**
 * THE "by flamingo" byline under a product's name (OpenSec, OpenFrame): "by", Flamingo's mark in its pink, and its
 * name in its own wordmark face. Every lockup of a Flamingo product draws this one, never its own text.
 */
export function ByFlamingo({ className }: ByFlamingoProps) {
  return (
    <span
      className={cn(
        'inline-flex items-center gap-[var(--spacing-system-xxs)] whitespace-nowrap text-ods-text-secondary text-h6',
        className,
      )}
    >
      by
      <FlamingoMarkIcon aria-hidden="true" color="var(--ods-flamingo-pink-base)" className="size-3.5 shrink-0" />
      <span className="font-heading font-bold text-ods-text-primary">{BRAND_NAME}</span>
    </span>
  );
}
