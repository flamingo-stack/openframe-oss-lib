'use client';

import { cn } from '../../utils/cn';

/** One key and what it does ("↵", "choose"). */
export interface KeyHint {
  keys: string;
  does: string;
}

/**
 * The keys a list moves with, said once under it (a command menu's "↑↓ move · ↵ choose · esc close"). For sighted
 * keyboard users only: the list's own roles tell a screen reader how to move, so this is hidden from it.
 */
export function KeyHints({ hints, className }: { hints: readonly KeyHint[]; className?: string }) {
  return (
    <div
      aria-hidden
      className={cn(
        'flex shrink-0 items-center gap-[var(--spacing-system-m)] border-t border-ods-border px-[var(--spacing-system-m)] py-[var(--spacing-system-xs)] text-ods-text-tertiary text-h6',
        className,
      )}
    >
      {hints.map(hint => (
        <span key={hint.keys}>
          <kbd className="text-ods-text-secondary text-code">{hint.keys}</kbd> {hint.does}
        </span>
      ))}
    </div>
  );
}
