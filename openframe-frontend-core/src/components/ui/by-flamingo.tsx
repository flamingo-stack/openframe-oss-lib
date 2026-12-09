import { cn } from '../../utils/cn';
import { BRAND_NAME } from '../../utils/platform-identity';
import { FlamingoMarkIcon } from '../icons-v2-generated/logos/flamingo-mark-icon';

export interface ByFlamingoProps {
  className?: string;
}

/**
 * THE "by flamingo" byline beside a product's name (OpenSec, OpenFrame): a quiet caption, "by", Flamingo's small mark in
 * its pink and its name in its wordmark face, all in the muted colour. Every lockup of a Flamingo product draws this
 * one, never its own text.
 */
export function ByFlamingo({ className }: ByFlamingoProps) {
  return (
    <span
      className={cn(
        'inline-flex items-center gap-[var(--spacing-system-xxs)] whitespace-nowrap text-ods-text-muted text-h6',
        className,
      )}
    >
      by
      <FlamingoMarkIcon aria-hidden="true" color="var(--ods-flamingo-pink-base)" className="size-3 shrink-0" />
      <span className="font-heading">{BRAND_NAME}</span>
    </span>
  );
}
