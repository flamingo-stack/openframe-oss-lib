'use client';

import { type KeyboardEvent, type ReactNode, useRef } from 'react';
import { cn } from '../../utils/cn';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { BUTTON_KIND_CLASS, Button } from './button';
import { LoadingItems, useLoadingScope } from './loading-scope';
import type { TabItem } from './tab-navigation';

/** The line the rows hang on; a row's own accent line is drawn over it. */
const LIST_CLASS = 'flex w-full flex-col border-l border-ods-border';
/**
 * The lines a row draws while its label is read, a sentence: three in a narrow column, two from 480px of the list's own
 * width and one from 720px.
 */
const LABEL_SKELETONS = [
  { lines: 3, className: '@[480px]:hidden' },
  { lines: 2, className: 'hidden @[480px]:flex @[720px]:hidden' },
  { lines: 1, className: 'hidden @[720px]:flex' },
] as const;

/** The id of a tab, for its panel's `aria-labelledby`; `panelId` is the panel's own id. */
export const verticalTabId = (panelId: string, tabId: string) => `${panelId}-tab-${tabId}`;

/** The keys that move between the tabs of a vertical list, each from the open tab's index. */
const KEY_TARGET: Record<string, (index: number, count: number) => number> = {
  ArrowDown: (index, count) => (index + 1) % count,
  ArrowUp: (index, count) => (index - 1 + count) % count,
  Home: () => 0,
  End: (_, count) => count - 1,
};

/** A list that opens its rows one after another by itself: how long each stays open, and whether that time is running. */
export interface TabAutoAdvance {
  durationMs: number;
  playing: boolean;
}

export interface VerticalTabListProps {
  tabs: TabItem[];
  activeTab: string;
  onTabChange: (tabId: string) => void;
  /** What the list holds, read out as its name. */
  label?: string;
  /** The id of the ONE panel the tabs change (`role="tabpanel"`, `aria-labelledby={verticalTabId(panelId, tab)}`). */
  panelId?: string;
  /** The list plays by itself: the open row shows its time as a line filling along its foot. */
  autoAdvance?: TabAutoAdvance;
  /** The tabs are still read: the list draws its own rows (also in a loading scope). */
  loading?: boolean;
  /** The rows drawn while loading. Default: as many as `tabs`. */
  skeletonCount?: number;
  /** What stands in for each row's `avatar` while loading. */
  skeletonAvatar?: ReactNode;
  className?: string;
}

/** A row's content: its icon or avatar, then its label, whole over as many lines as it takes. */
function RowContent({ tab }: { tab: TabItem }): ReactNode {
  return (
    <>
      {tab.avatar ?? (tab.icon && <tab.icon className="h-6 w-6" />)}
      <span className="min-w-0 flex-1">{tab.label}</span>
    </>
  );
}

/**
 * A strip of tabs drawn as a list, for labels that are sentences (`TabNavigation` with `orientation="vertical"`). Each
 * row shows its whole label; the open one stands on the card's ground with the accent line at its start.
 *
 * One stop for the keyboard: Tab enters on the open row and leaves to the panel; the up and down arrows, Home and End
 * move between the rows and open the one they reach.
 */
export function VerticalTabList({
  tabs,
  activeTab,
  onTabChange,
  label,
  panelId,
  autoAdvance,
  loading: loadingProp = false,
  skeletonCount,
  skeletonAvatar,
  className,
}: VerticalTabListProps) {
  const loading = useLoadingScope() || loadingProp;
  const list = useRef<HTMLDivElement>(null);
  // A list whose open tab is not one of its rows still needs a way in.
  const entry = tabs.some(tab => tab.id === activeTab) ? activeTab : tabs[0]?.id;

  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    const target = KEY_TARGET[event.key];
    const index = tabs.findIndex(tab => tab.id === entry);
    if (!target || index < 0) return;
    event.preventDefault();
    const next = target(index, tabs.length);
    onTabChange(tabs[next].id);
    list.current?.querySelectorAll<HTMLElement>('[role="tab"]')[next]?.focus();
  };

  if (loading)
    return (
      <VerticalTabListSkeleton count={skeletonCount ?? tabs.length} avatar={skeletonAvatar} className={className} />
    );
  return (
    <div
      ref={list}
      role="tablist"
      aria-orientation="vertical"
      aria-label={label}
      onKeyDown={onKeyDown}
      className={cn(LIST_CLASS, className)}
    >
      {tabs.map(tab => {
        const isActive = tab.id === activeTab;
        return (
          <Button
            key={tab.id}
            variant="tabRow"
            type="button"
            role="tab"
            id={panelId && verticalTabId(panelId, tab.id)}
            aria-selected={isActive}
            aria-controls={panelId}
            tabIndex={tab.id === entry ? 0 : -1}
            data-state={isActive ? 'active' : undefined}
            data-loading-item
            onClick={() => onTabChange(tab.id)}
          >
            <RowContent tab={tab} />
            {isActive && autoAdvance && (
              // Runs and pauses with the clock that opens the next row. Nothing to show where nothing moves.
              <span
                aria-hidden="true"
                data-testid="auto-advance"
                className="absolute inset-x-0 bottom-0 h-0.5 origin-left animate-fill-x bg-ods-accent motion-reduce:hidden"
                style={{
                  animationDuration: `${autoAdvance.durationMs}ms`,
                  animationPlayState: autoAdvance.playing ? 'running' : 'paused',
                }}
              />
            )}
          </Button>
        );
      })}
    </div>
  );
}

/** The list while its tabs are read: the same rows, `avatar` standing in for each row's own. */
function VerticalTabListSkeleton({
  count,
  avatar,
  className,
}: {
  count: number;
  avatar?: ReactNode;
  className?: string;
}) {
  return (
    <div className={cn(LIST_CLASS, '@container', className)} aria-hidden>
      <LoadingItems count={count}>
        {() => (
          <div data-loading-item className={BUTTON_KIND_CLASS.tabRow}>
            {avatar}
            {LABEL_SKELETONS.map(({ lines, className: step }) => (
              <TextLineSkeleton key={lines} type="h4" lines={lines} className={cn('min-w-0 flex-1', step)} />
            ))}
          </div>
        )}
      </LoadingItems>
    </div>
  );
}
