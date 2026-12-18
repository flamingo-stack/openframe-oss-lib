'use client';

import { type KeyboardEvent, type MouseEvent, type ReactNode, useEffect, useId, useRef } from 'react';
import type { ArrangedSlashCommand } from '../../chat-protocol/slash-command-sections';
import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { EscapeLayer } from '../ui/escape-layer';
import type { SlashCommandActionId, SlashCommandSourceMeta, SlashCommandSummary } from './types';
import { resolveIcon } from './utils/icon-library';

interface SlashCommandSuggestionsProps {
  /** The rows, in the order drawn, as the host arranged them (`arrangeSlashCommands`): the host's keys walk the same
   *  rows, so the highlighted one is the one Enter takes. Empty list → component renders null. */
  rows: readonly ArrangedSlashCommand<SlashCommandSummary>[];
  /** What is typed after the slash: its letters are bolded in each row. */
  query?: string;
  /** Index of the currently-highlighted suggestion (keyboard cursor or hover). */
  highlightedIdx: number;
  /** Hover callback so keyboard + mouse stay in sync. */
  onHover: (idx: number) => void;
  /** Click / Enter: the row's default action (the host writes `/<cmd> ` for the person to go on). */
  onSelect: (cmd: SlashCommandSummary) => void;
  /** `primarySourceId` → icon, used only when `cmd.iconName` is missing. */
  resolveSourceIcon?: (sourceId: string) => SlashCommandSourceMeta | undefined;
  /** The command's own actions (Recent, Search, Find…), shown on the highlighted row. None when undefined. */
  onAction?: (cmd: SlashCommandSummary, actionId: SlashCommandActionId) => void;
  /** Optional className override for positioning (e.g. `absolute bottom-full`). */
  className?: string;
}

/** The letters typed, bolded where the text starts with them or a word in it does; the rest as it is. */
function withMatch(text: string, query: string): ReactNode {
  const q = query.trim().toLowerCase();
  if (!q) return text;
  const lower = text.toLowerCase();
  const at = lower.startsWith(q)
    ? 0
    : lower.search(new RegExp(`(?<=[\\s/-])${q.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}`));
  if (at < 0) return text;
  return (
    <>
      {text.slice(0, at)}
      <span className="font-bold text-ods-text-primary">{text.slice(at, at + q.length)}</span>
      {text.slice(at + q.length)}
    </>
  );
}

/**
 * The `/` menu: what a person can type, as a command palette draws it (Raycast, Linear, Slack, VS Code).
 *
 * - **Best match first**: the command whose name is typed (whole, else by its start) leads under "Best match", so
 *   sections never bury what Enter takes; then sections (Playbooks, Actions, Look up, Knowledge base, General), each
 *   with its heading and count. A section with no match is not drawn.
 * - **Compact rows**: icon, title, the command to type, one line of description. The typed letters are bold.
 * - **Actions on the highlighted row only** (Recent, Search, Find), so the list scans as a list. They sit at the row's
 *   right edge, beside its two lines, so a row never changes height: a row that grew under the pointer pushed the next
 *   row under it, which then took the highlight, and the list jumped. Where the row is short of room, the command's
 *   argument hint gives way first; the title keeps up to 60% of the line.
 * - **Keyboard**: the highlighted row is kept in view; a footer says how to move, choose and close.
 * - **Pointer**: only a pointer that moves takes the highlight (`pointermove`, as cmdk does), so rows that slide under a
 *   resting pointer change nothing, and a highlight the pointer took never scrolls the list.
 *
 * Accessibility: `role="menu"` with `menuitem` rows (`aria-current` on the highlighted one), each row described by its
 * section's heading. Not a listbox: ARIA 1.2 forbids interactive children inside an `option`, and a row hosts buttons.
 */
export function SlashCommandSuggestions({
  rows,
  query = '',
  highlightedIdx,
  onHover,
  onSelect,
  resolveSourceIcon,
  onAction,
  className,
}: SlashCommandSuggestionsProps) {
  const headingId = useId();
  const listRef = useRef<HTMLDivElement>(null);
  /** The last highlight came from the pointer: the row is where the pointer is, so the list is not scrolled to it. */
  const pointerMovedRef = useRef(false);
  useEffect(() => {
    if (pointerMovedRef.current) {
      pointerMovedRef.current = false;
      return;
    }
    const row = listRef.current?.querySelector<HTMLElement>('[aria-current="true"]');
    // Not every renderer lays rows out (a test's DOM has no scrolling).
    if (typeof row?.scrollIntoView === 'function') row.scrollIntoView({ block: 'nearest' });
  }, [highlightedIdx, rows]);
  if (rows.length === 0) return null;
  // Each heading's count: the rows from it to the next heading.
  const counts = rows.map((row, at) => {
    if (!row.heading) return 0;
    const next = rows.findIndex((later, after) => after > at && later.heading !== null);
    return (next < 0 ? rows.length : next) - at;
  });
  // Each row's heading: the nearest one at or above it.
  const headingAt = rows.reduce<number[]>(
    (at, row, idx) => [...at, row.heading !== null ? idx : (at[idx - 1] ?? 0)],
    [],
  );
  return (
    <EscapeLayer>
      <div
        role="menu"
        aria-label="Slash command suggestions"
        // A click in the list keeps the focus (and the caret) in the input it completes; the click itself still fires.
        onMouseDown={e => e.preventDefault()}
        className={cn(
          'absolute bottom-full left-0 right-0 z-50 mb-2 flex max-h-[26rem] flex-col overflow-hidden',
          'rounded-md border border-ods-border bg-ods-card shadow-lg',
          className,
        )}
      >
        <div ref={listRef} className="min-h-0 flex-1 overflow-y-auto overscroll-contain py-[var(--spacing-system-xxs)]">
          {rows.map(({ command: cmd, heading }, idx) => {
            const sectionId = `${headingId}-${headingAt[idx]}`;
            const Icon = resolveIcon(cmd.iconName);
            const fromSource =
              !cmd.iconName && cmd.primarySourceId ? resolveSourceIcon?.(cmd.primarySourceId) : undefined;
            const SourceIcon = fromSource?.Icon;
            const title = cmd.label ?? fromSource?.label ?? cmd.id;
            const isHighlighted = idx === highlightedIdx;
            const showActions = isHighlighted && !!onAction && cmd.actions.length > 0;
            return (
              <div key={cmd.id}>
                {heading && (
                  <div
                    id={`${headingId}-${idx}`}
                    role="presentation"
                    className={cn(
                      'flex items-center justify-between px-[var(--spacing-system-m)] pb-[var(--spacing-system-xxs)] pt-[var(--spacing-system-sf)] text-ods-text-secondary text-h5',
                      idx > 0 && 'mt-[var(--spacing-system-xxs)] border-t border-ods-border',
                    )}
                  >
                    <span>{heading}</span>
                    <span className="text-ods-text-tertiary">{counts[idx]}</span>
                  </div>
                )}
                <div
                  role="menuitem"
                  aria-current={isHighlighted ? 'true' : undefined}
                  aria-describedby={sectionId}
                  tabIndex={-1}
                  onPointerMove={() => {
                    if (isHighlighted) return;
                    pointerMovedRef.current = true;
                    onHover(idx);
                  }}
                  onClick={() => onSelect(cmd)}
                  onKeyDown={(e: KeyboardEvent<HTMLDivElement>) => {
                    // Enter/Space activate; arrow keys are owned by the parent input (which manages `highlightedIdx`).
                    if (e.key === 'Enter' || e.key === ' ') {
                      e.preventDefault();
                      onSelect(cmd);
                    }
                  }}
                  className={cn(
                    'mx-[var(--spacing-system-xxs)] flex cursor-pointer gap-[var(--spacing-system-sf)] rounded-sm px-[var(--spacing-system-s)] py-[var(--spacing-system-xs)] outline-none transition-colors',
                    isHighlighted ? 'bg-ods-bg-hover' : 'hover:bg-ods-bg-hover',
                  )}
                >
                  <span className="mt-0.5 flex size-5 shrink-0 items-center justify-center text-ods-text-secondary">
                    {SourceIcon ? <SourceIcon className="size-4" /> : <Icon size={16} />}
                  </span>
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="flex min-w-0 items-baseline gap-[var(--spacing-system-xsf)]">
                      <span className="max-w-[60%] shrink-0 truncate text-ods-text-primary text-h6">
                        {withMatch(title, query)}
                      </span>
                      <span className="ml-auto min-w-0 truncate text-ods-text-secondary text-code">
                        {withMatch(`/${cmd.id}`, `/${query}`)}
                        {cmd.argumentHint && <span className="text-ods-text-tertiary"> {cmd.argumentHint}</span>}
                      </span>
                    </span>
                    <span className="truncate text-ods-text-tertiary text-h6">{cmd.description}</span>
                  </span>
                  {showActions && (
                    <span className="flex shrink-0 items-center gap-[var(--spacing-system-xs)] self-center">
                      {cmd.actions.map(action => (
                        <Button
                          key={action.id}
                          type="button"
                          variant="outline"
                          size="small"
                          onClick={(e: MouseEvent<HTMLButtonElement>) => {
                            e.stopPropagation();
                            onAction(cmd, action.id);
                          }}
                        >
                          {action.label}
                        </Button>
                      ))}
                    </span>
                  )}
                </div>
              </div>
            );
          })}
        </div>
        <div
          aria-hidden
          className="flex shrink-0 items-center gap-[var(--spacing-system-m)] border-t border-ods-border px-[var(--spacing-system-m)] py-[var(--spacing-system-xs)] text-ods-text-tertiary text-h6"
        >
          <span>
            <kbd className="text-ods-text-secondary text-code">↑↓</kbd> move
          </span>
          <span>
            <kbd className="text-ods-text-secondary text-code">↵</kbd> choose
          </span>
          <span>
            <kbd className="text-ods-text-secondary text-code">esc</kbd> close
          </span>
        </div>
      </div>
    </EscapeLayer>
  );
}
