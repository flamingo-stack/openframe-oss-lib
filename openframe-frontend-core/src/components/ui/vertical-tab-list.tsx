'use client';

import { type KeyboardEvent, type ReactNode, useRef, useState } from 'react';
import Link from '../../embed-shims/next-link';
import { cn } from '../../utils/cn';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { BUTTON_KIND_CLASS, Button } from './button';
import { LoadingItems, useLoadingScope } from './loading-scope';
import type { TabItem } from './tab-navigation';

/** The line the rows hang on; a row's own accent line is drawn over it. */
const LIST_CLASS = 'flex w-full flex-col border-l border-ods-border';
/** Where the rows are links and tabs by width (`href` on the tabs): links below the content's lg step, tabs from it. */
const LINKS_ONLY_CLASS = 'content-lg:hidden';
const TABS_ONLY_CLASS = 'hidden content-lg:flex';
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
  /**
   * What a row shows in place of its label: for a row of several lines. Its words are the tab's name. Called with no tab
   * while the tabs are read: the same row, as its loading form.
   */
  renderRow?: (tab?: TabItem) => ReactNode;
  className?: string;
}

/**
 * A row's content: its icon or avatar, then its label, whole over as many lines as it takes. Behind it the open row's
 * ground and accent line, a layer that fades in and out (opacity alone, so the browser's compositor runs it), and on it,
 * in a list that plays, the row's time: a line that runs and pauses with the clock that opens the next one, and fades
 * with the layer from where it got to. `run` is a new value each time the row opens, which starts the line over.
 */
function RowContent({
  tab,
  open,
  run,
  autoAdvance,
  renderRow,
}: {
  tab: TabItem;
  open: boolean;
  run: number;
  autoAdvance?: TabAutoAdvance;
  renderRow?: VerticalTabListProps['renderRow'];
}): ReactNode {
  return (
    <>
      <span
        aria-hidden="true"
        className={cn(
          'absolute inset-y-0 -left-0.5 right-0 -z-10 border-l-2 border-ods-accent bg-ods-card transition-opacity duration-300 motion-reduce:transition-none',
          open ? 'opacity-100' : 'opacity-0',
        )}
      >
        {autoAdvance && run > 0 && (
          <span
            key={run}
            data-testid={open ? 'auto-advance' : undefined}
            className="absolute inset-x-0 bottom-0 h-0.5 origin-left animate-fill-x bg-ods-accent motion-reduce:hidden"
            style={{
              animationDuration: `${autoAdvance.durationMs}ms`,
              animationPlayState: open && autoAdvance.playing ? 'running' : 'paused',
            }}
          />
        )}
      </span>
      {tab.avatar ?? (tab.icon && <tab.icon className="h-6 w-6" />)}
      <span className="min-w-0 flex-1">{renderRow ? renderRow(tab) : tab.label}</span>
    </>
  );
}

/**
 * A strip of tabs drawn as a list, for labels that are sentences (`TabNavigation` with `orientation="vertical"`). Each
 * row shows its whole label; the open one stands on the card's ground with the accent line at its start.
 *
 * One stop for the keyboard: Tab enters on the open row and leaves to the panel; the up and down arrows, Home and End
 * move between the rows and open the one they reach.
 *
 * With `href` on every tab the same rows are links to those pages on a screen with no room for a panel beside them, the
 * open one lit (and timed) alike: both forms are in the page and its width shows one, so nothing moves once it runs.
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
  renderRow,
  className,
}: VerticalTabListProps) {
  const loading = useLoadingScope() || loadingProp;
  const list = useRef<HTMLDivElement>(null);
  // How many times a row was opened, and at which of them each row was opened last (state derived during render).
  const [runs, setRuns] = useState<{ open: string; count: number; of: Record<string, number> }>({
    open: activeTab,
    count: 1,
    of: { [activeTab]: 1 },
  });
  if (runs.open !== activeTab)
    setRuns({ open: activeTab, count: runs.count + 1, of: { ...runs.of, [activeTab]: runs.count + 1 } });
  const links = tabs.length > 0 && tabs.every(tab => tab.href);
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
      <VerticalTabListSkeleton
        count={skeletonCount ?? tabs.length}
        avatar={skeletonAvatar}
        renderRow={renderRow}
        className={className}
      />
    );
  return (
    <>
      {links && (
        <nav aria-label={label} className={cn(LIST_CLASS, LINKS_ONLY_CLASS, className)}>
          {tabs.map(tab => (
            <Link
              key={tab.id}
              href={tab.href ?? ''}
              data-state={tab.id === activeTab ? 'active' : undefined}
              className={BUTTON_KIND_CLASS.tabRow}
            >
              <RowContent
                tab={tab}
                open={tab.id === activeTab}
                run={runs.of[tab.id] ?? 0}
                autoAdvance={autoAdvance}
                renderRow={renderRow}
              />
            </Link>
          ))}
        </nav>
      )}
      <div
        ref={list}
        role="tablist"
        aria-orientation="vertical"
        aria-label={label}
        onKeyDown={onKeyDown}
        className={cn(LIST_CLASS, links && TABS_ONLY_CLASS, className)}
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
              <RowContent
                tab={tab}
                open={isActive}
                run={runs.of[tab.id] ?? 0}
                autoAdvance={autoAdvance}
                renderRow={renderRow}
              />
            </Button>
          );
        })}
      </div>
    </>
  );
}

/** The list while its tabs are read: the same rows, `avatar` standing in for each row's own. */
function VerticalTabListSkeleton({
  count,
  avatar,
  renderRow,
  className,
}: {
  count: number;
  avatar?: ReactNode;
  renderRow?: VerticalTabListProps['renderRow'];
  className?: string;
}) {
  return (
    <div className={cn(LIST_CLASS, '@container', className)} aria-hidden>
      <LoadingItems count={count}>
        {() => (
          <div data-loading-item className={BUTTON_KIND_CLASS.tabRow}>
            {avatar}
            {renderRow ? (
              <span className="min-w-0 flex-1">{renderRow()}</span>
            ) : (
              LABEL_SKELETONS.map(({ lines, className: step }) => (
                <TextLineSkeleton key={lines} type="h4" lines={lines} className={cn('min-w-0 flex-1', step)} />
              ))
            )}
          </div>
        )}
      </LoadingItems>
    </div>
  );
}
