'use client';

import { type KeyboardEvent, type ReactNode, useRef } from 'react';
import Link from '../../embed-shims/next-link';
import { cn } from '../../utils/cn';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { BUTTON_KIND_CLASS, Button } from './button';
import { LoadingItems, useLoadingScope } from './loading-scope';
import type { TabItem } from './tab-navigation';

/** The line the rows hang on; a row's own accent line is drawn over it. */
const LIST_CLASS = 'flex w-full flex-col border-l border-ods-border';
/** Where the rows are tabs and links by width (`href` on the tabs): links under the content's lg step, tabs from it. */
const LINKS_ONLY_CLASS = 'content-lg:hidden';
const TABS_ONLY_CLASS = 'hidden content-lg:flex';
/** The lines a row draws while its label is read, a sentence: three in a narrow column, one where the list is wide. */
const NARROW_LABEL_LINES = 3;

/** The id of a tab, for its panel's `aria-labelledby`; `panelId` is the panel's own id. */
export const verticalTabId = (panelId: string, tabId: string) => `${panelId}-tab-${tabId}`;

/** The keys that move between the tabs of a vertical list, each from the open tab's index. */
const KEY_TARGET: Record<string, (index: number, count: number) => number> = {
  ArrowDown: (index, count) => (index + 1) % count,
  ArrowUp: (index, count) => (index - 1 + count) % count,
  Home: () => 0,
  End: (_, count) => count - 1,
};

export interface VerticalTabListProps {
  tabs: TabItem[];
  activeTab: string;
  onTabChange: (tabId: string) => void;
  /** What the list holds, read out as its name. */
  label?: string;
  /** The id of the ONE panel the tabs change (`role="tabpanel"`, `aria-labelledby={verticalTabId(panelId, tab)}`). */
  panelId?: string;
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
 *
 * With `href` on the tabs the same rows are links on a screen with no room for a panel beside them: both forms are in
 * the page and its width shows one, so nothing moves once the page is running.
 */
export function VerticalTabList({
  tabs,
  activeTab,
  onTabChange,
  label,
  panelId,
  loading: loadingProp = false,
  skeletonCount,
  skeletonAvatar,
  className,
}: VerticalTabListProps) {
  const loading = useLoadingScope() || loadingProp;
  const list = useRef<HTMLDivElement>(null);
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
      <VerticalTabListSkeleton count={skeletonCount ?? tabs.length} avatar={skeletonAvatar} className={className} />
    );
  return (
    <>
      {links && (
        <nav aria-label={label} className={cn(LIST_CLASS, LINKS_ONLY_CLASS, className)}>
          {tabs.map((tab, index) => (
            <Link
              key={tab.id}
              href={tab.href ?? ''}

              // The first row leads the list, as the open one does where there is a panel.
              data-state={index === 0 ? 'active' : undefined}
              className={BUTTON_KIND_CLASS.tabRow}
            >
              <RowContent tab={tab} />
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
              <RowContent tab={tab} />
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
            <TextLineSkeleton type="h4" lines={NARROW_LABEL_LINES} className="min-w-0 flex-1 @[720px]:hidden" />
            <TextLineSkeleton type="h4" className="hidden min-w-0 flex-1 @[720px]:flex" />
          </div>
        )}
      </LoadingItems>
    </div>
  );
}
