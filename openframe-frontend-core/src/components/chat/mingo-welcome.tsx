'use client';

import type { ReactNode } from 'react';
import { PLAYBOOK_TOLD_CHIPS_LIMIT, type PlaybookChip } from '../../chat-protocol/playbook';
import { cn } from '../../utils/cn';
import { AgentMark } from '../agent-mark';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { CHAT_LIST_FADE_PX, edgeFadeMask } from '../ui/edge-fade-mask';
import { useLoadingScope } from '../ui/loading-scope';
import { useScrollFade } from '../ui/scroll-fade';
import { MingoQuickActionWall } from './mingo-quick-action-wall';
import { MingoSuggestions } from './mingo-suggestions';
import type { QuickActionAccent } from './quick-action-chip';

/** A quick action of the chat's row. */
export interface MingoQuickAction extends PlaybookChip {
  /** Stable React key. */
  id: string;
  label: string;
  icon?: ReactNode;
  /** `'primary'` = accent (yellow) chip, `'outline'` = bordered chip. */
  variant?: 'primary' | 'outline';
  onClick?: () => void;
  /** The full prompt the action asks: in `EmbeddableChat` a click sends it. The
   *  chip `label` is short. Omitted → falls back to `label`. */
  prompt?: string;
  /** What the action does, in one line: under its name in a suggestion card (its `prompt` when absent). */
  description?: string;
}

export interface MingoWelcomeProps {
  /** Greeting heading. Defaults to `Hey, I'm Mingo`. */
  title?: ReactNode;
  /** Greeting sub-line under the heading. */
  subtitle?: ReactNode;
  /** The assistant's own mark, over the heading. None: Mingo's. */
  mark?: ReactNode;
  /** The assistant is still read: the heading and the sub-line draw as bars unless the host gives them. */
  loading?: boolean;
  /** The quick actions, the page's own first: the first few are the suggestions, the others the tags of the row over the
   *  composer, whose "All" lists every one. */
  quickActions?: ReadonlyArray<MingoQuickAction>;
  /** The quick actions are still read: the row draws its tags' loading form, so nothing moves when they land. */
  quickActionsLoading?: boolean;
  /** What the chat can do, told under the greeting (its commands, in their order). Given: these are the cards, and the
   *  row over the composer holds every quick action. None: the first few quick actions are the cards. */
  cards?: ReadonlyArray<MingoQuickAction>;
  /** The cards are still read (the host gives none of its own): the welcome keeps the cards' place, loading. */
  cardsLoading?: boolean;
  /** The tint of the quick-action row's own glyph ("All"), see `QuickActionRowProps.accent`. */
  quickActionAccent?: QuickActionAccent;
  /** Appended to the root element. */
  className?: string;
}

/** The assistant's name where its config states none. */
export const DEFAULT_ASSISTANT_NAME = 'Mingo';
const DEFAULT_TITLE = `Hey, I'm ${DEFAULT_ASSISTANT_NAME}`;
const DEFAULT_SUBTITLE = 'Ready to help with your technical tasks. What can I do for you?';

/**
 * A new chat, on every host: the assistant's mark and greeting centred over the composer (Figma node `113:69208`),
 * what to start with on this page under it ({@link MingoSuggestions}), and the other quick actions in one row above the
 * composer. The greeting and the suggestions scroll on their own in a short panel; the row stays put.
 */
export function MingoWelcome({
  title,
  subtitle,
  mark,
  loading: loadingProp = false,
  quickActions = [],
  quickActionsLoading = false,
  cards = [],
  cardsLoading = false,
  quickActionAccent,
  className,
}: MingoWelcomeProps) {
  const inScope = useLoadingScope();
  const loading = inScope || loadingProp;
  const actionsLoading = (inScope || quickActionsLoading) && quickActions.length === 0;
  // The chat says what it can do: its cards scroll past under the greeting, three in view, and every quick action stays
  // in the row over the composer. While the cards are read the welcome already has their shape, so nothing jumps.
  const told = cards.length > 0 || cardsLoading;
  const cardsPending = (inScope || cardsLoading) && cards.length === 0;
  const { scrollRef, fadeTop, fadeBottom, update: updateScrollFade } = useScrollFade<HTMLDivElement>();

  return (
    <div className={cn('flex min-h-0 flex-1 flex-col gap-[var(--spacing-system-m)]', className)}>
      <div className="relative flex min-h-0 flex-1 flex-col">
        <div
          ref={scrollRef}
          onScroll={updateScrollFade}
          className="flex min-h-0 flex-1 flex-col overflow-y-auto overscroll-contain"
          style={edgeFadeMask({ top: fadeTop && CHAT_LIST_FADE_PX, bottom: fadeBottom && CHAT_LIST_FADE_PX })}
        >
          {/* Grows to fill, so it centres; no `min-h-0`, so a short panel scrolls it instead of squeezing it. */}
          <div className="flex flex-1 flex-col items-center justify-center gap-[var(--spacing-system-l)] px-[var(--spacing-system-l)] py-[var(--spacing-system-xxl)] text-center">
            {mark ?? <AgentMark agent="mingo" className="h-12 w-12" />}
            <div className="flex w-full flex-col items-center gap-[var(--spacing-system-l)]">
              {loading && !title ? (
                <TextLineSkeleton type="h2" className="w-1/2 max-w-64" />
              ) : (
                <p className="text-ods-text-primary text-h2">{title ?? DEFAULT_TITLE}</p>
              )}
              {/* One width for the line and its loading form: a greeting is a sentence of about sixty characters, two
                  lines at this width, so its two loading lines land where the text does. */}
              {loading && !subtitle ? (
                <span className="flex w-full max-w-md flex-col items-center">
                  <TextLineSkeleton as="span" type="h4" className="w-full" />
                  <TextLineSkeleton as="span" type="h4" className="w-3/5" />
                </span>
              ) : (
                <p className="w-full max-w-md text-ods-text-secondary text-h4">{subtitle ?? DEFAULT_SUBTITLE}</p>
              )}
            </div>
            <MingoSuggestions
              actions={told ? cards : quickActions.slice(0, PLAYBOOK_TOLD_CHIPS_LIMIT)}
              loading={told ? cardsPending : actionsLoading}
              marquee={told}
            />
          </div>
        </div>
      </div>

      <MingoQuickActionWall
        quickActions={told ? quickActions : quickActions.slice(PLAYBOOK_TOLD_CHIPS_LIMIT)}
        all={quickActions}
        loading={actionsLoading}
        accent={quickActionAccent}
        reserve
      />
    </div>
  );
}
