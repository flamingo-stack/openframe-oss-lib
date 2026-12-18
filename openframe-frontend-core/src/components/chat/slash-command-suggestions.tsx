'use client';

import { type MouseEvent, useEffect, useId, useRef } from 'react';
import type { ArrangedSlashCommand } from '../../chat-protocol/slash-command-sections';
import { cn } from '../../utils/cn';
import { Button } from '../ui/button';
import { EscapeLayer } from '../ui/escape-layer';
import { KeyHints } from '../ui/key-hints';
import { MatchHighlight } from '../ui/match-highlight';
import { ContextMenuActiveRow } from './context-menu-active-row';
import { ContextMenuHeading } from './context-menu-heading';
import type { SlashCommandActionId, SlashCommandSummary } from './types';
import { resolveIcon } from './utils/icon-library';

/** The id of a row of the menu `menuId` names: the editor points `aria-activedescendant` at the highlighted one. */
export function slashRowId(menuId: string, index: number): string {
  return `${menuId}-row-${index}`;
}

/** How the menu is moved through, said under it. */
const SLASH_MENU_KEYS = [
  { keys: '↑↓', does: 'move' },
  { keys: '↵', does: 'choose' },
  { keys: 'esc', does: 'close' },
];

interface SlashCommandSuggestionsProps {
  /** The menu's id: the editor that owns it names it in `aria-controls`. */
  id: string;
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
  /** The command's own actions (Recent, Search, Find…), shown on the highlighted row. None when undefined. */
  onAction?: (cmd: SlashCommandSummary, actionId: SlashCommandActionId) => void;
  /** Optional className override for positioning (e.g. `absolute bottom-full`). */
  className?: string;
}

/**
 * The `/` menu: what a person can type, as a command palette draws it (Raycast, Linear, Slack, VS Code).
 *
 * - **Best match first**: the command whose name is typed (whole, else by its start) leads under "Best match", so
 *   sections never bury what Enter takes; then the sections the server names, in its order, each with its heading and
 *   count. A section with no match is not drawn.
 * - **The lib's menu row** (`ContextMenuActiveRow`, over the `@` picker's row content): icon, title, one line of description, the command to
 *   type at its trailing edge. The typed letters are bold (`MatchHighlight`). Headings are `ContextMenuHeading` and
 *   the footer `KeyHints`.
 * - **Actions on the highlighted row only** (Recent, Search, Find), so the list scans as a list. They take the place of
 *   the command at the row's trailing edge, beside its two lines, so a row never changes height: a row that grew under
 *   the pointer pushed the next row under it, which then took the highlight, and the list jumped.
 * - **Keyboard**: the highlighted row is kept in view; a footer says how to move, choose and close.
 * - **Pointer**: only a pointer that moves takes the highlight (`pointermove`, as cmdk does), so rows that slide under a
 *   resting pointer change nothing, and a highlight the pointer took never scrolls the list.
 *
 * Accessibility: `role="menu"` with `menuitem` rows (`aria-current` on the highlighted one), each row described by its
 * section's heading. Not a listbox: ARIA 1.2 forbids interactive children inside an `option`, and a row hosts buttons.
 */
export function SlashCommandSuggestions({
  id,
  rows,
  query = '',
  highlightedIdx,
  onHover,
  onSelect,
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
        id={id}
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
            const Icon = resolveIcon(cmd.iconName);
            const isHighlighted = idx === highlightedIdx;
            const showActions = isHighlighted && !!onAction && cmd.actions.length > 0;
            return (
              <div key={cmd.id}>
                {heading && (
                  <ContextMenuHeading
                    id={`${headingId}-${idx}`}
                    label={heading}
                    count={counts[idx]}
                    first={idx === 0}
                  />
                )}
                <ContextMenuActiveRow
                  id={slashRowId(id, idx)}
                  active={isHighlighted}
                  groupId={`${headingId}-${headingAt[idx]}`}
                  icon={<Icon size={16} />}
                  label={<MatchHighlight text={cmd.label ?? cmd.id} query={query} />}
                  description={cmd.description}
                  trailing={
                    <span className="min-w-0 max-w-[40%] shrink truncate text-ods-text-secondary text-code">
                      <MatchHighlight text={`/${cmd.id}`} query={`/${query}`} />
                      {cmd.argumentHint && <span className="text-ods-text-tertiary"> {cmd.argumentHint}</span>}
                    </span>
                  }
                  actions={
                    showActions ? (
                      <span className="flex shrink-0 items-center gap-[var(--spacing-system-xs)]">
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
                    ) : undefined
                  }
                  onPointerMove={() => {
                    if (isHighlighted) return;
                    pointerMovedRef.current = true;
                    onHover(idx);
                  }}
                  onClick={() => onSelect(cmd)}
                />
              </div>
            );
          })}
        </div>
        <KeyHints hints={SLASH_MENU_KEYS} />
      </div>
    </EscapeLayer>
  );
}
