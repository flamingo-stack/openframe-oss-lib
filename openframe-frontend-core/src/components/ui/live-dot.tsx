import { cn } from '../../utils/cn';

/** THE pulsing "on air" dot (a LIVE tag, a line of live data): the text's colour, still when the reader asks for less motion. */
export function LiveDot({ className }: { className?: string }) {
  return (
    <span
      aria-hidden
      className={cn('size-2 shrink-0 animate-live-pulse rounded-full bg-current motion-reduce:animate-none', className)}
    />
  );
}
