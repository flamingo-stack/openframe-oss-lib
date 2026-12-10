'use client';

import { type ReactNode, useEffect, useId, useRef } from 'react';
import { useNotificationPermission } from '../../../hooks/ui';
import { cn } from '../../../utils/cn';
import { ClockHistoryIcon, ArrowRightUpIcon, Settings01Icon } from '../../icons-v2-generated';
import { BellOffIcon } from '../../icons-v2-generated/interface/bell-off-icon';
import { LoadingRegion } from '../../loading/loading-region';
import { UnifiedSkeleton } from '../../loading/unified-skeleton';
import { useAppLayoutDrawerContainer } from '../../navigation/app-layout-context';
import { AppLayoutDrawer, AppLayoutDrawerContent } from '../../navigation/app-layout-drawer';
import { Popover, PopoverContent, PopoverTrigger } from '../../popover';
import { Button, SplitButton } from '../../ui/button';
import { Drawer, DrawerContent, DrawerTitle } from '../../ui/drawer';
import { Switch } from '../../ui/switch';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '../../ui/tooltip';
import { NotificationTile } from './notification-tile';
import { useOptionalNotifications } from './notifications-context';
import type { Notification, RenderNotificationTile } from './types';

export interface NotificationDrawerProps {
  className?: string;
  liveDurationMs?: number;
  loadMoreRootMargin?: string;
  renderTile?: RenderNotificationTile;
  /**
   * Draw the title's × close button. Off by default: the header bell turns into × while the drawer
   * is open. A host without a desktop header (`AppLayout desktopHeader={false}`) has no such bell.
   */
  showClose?: boolean;
}

export function NotificationDrawer({
  className,
  liveDurationMs,
  loadMoreRootMargin = '200px',
  renderTile: renderTileProp,
  showClose = false,
}: NotificationDrawerProps) {
  const ctx = useOptionalNotifications();
  // Inside AppLayout the drawer renders in-layout (dims and covers only the
  // main content area — header and sidebar stay interactive). Outside of it
  // (Storybook, non-AppLayout hosts) it falls back to the viewport Drawer.
  const layoutContainer = useAppLayoutDrawerContainer();

  if (!ctx) return null;

  const {
    notifications,
    unreadCount,
    isOpen,
    showPopups,
    open,
    close,
    markRead,
    markAllRead,
    markSettled,
    setShowPopups,
    showDesktopPopups,
    setShowDesktopPopups,
    desktopPopupsConfigured,
    onHistoryClick,
    historyHref,
    hasMore,
    isLoadingMore,
    loadMore,
    renderTile: ctxRenderTile,
  } = ctx;

  const renderTile = renderTileProp ?? ctxRenderTile;

  const unreadNotifications = notifications.filter(n => !n.read);

  const content = (
    <>
      <div className="px-[var(--spacing-system-m)] pt-[var(--spacing-system-m)]">
        <DrawerTitle
          hideClose={!showClose}
          className="truncate"
          actions={
            <div className="flex shrink-0 items-center gap-[var(--spacing-system-xs)] self-center">
              <Button
                variant="link"
                size="compact"
                noPaddingX
                type="button"
                data-tone="neutral"
                disabled={unreadCount === 0}
                onClick={markAllRead}
              >
                Mark All Complete
              </Button>
              <NotificationSettingsPopover>
                <ShowNotificationsToggleRow checked={showPopups} onChange={setShowPopups} />
                {desktopPopupsConfigured && (
                  <DesktopNotificationsToggleRow checked={showDesktopPopups} onChange={setShowDesktopPopups} />
                )}
              </NotificationSettingsPopover>
            </div>
          }
        >
          New Notifications
        </DrawerTitle>
      </div>

      <DrawerScrollList
        unreadNotifications={unreadNotifications}
        liveDurationMs={liveDurationMs}
        onComplete={markRead}
        onSettle={markSettled}
        hasMore={hasMore}
        isLoadingMore={isLoadingMore}
        loadMore={loadMore}
        loadMoreRootMargin={loadMoreRootMargin}
        renderTile={renderTile}
      />

      <div className="flex flex-col gap-[var(--spacing-system-xs)] px-[var(--spacing-system-m)] pb-[var(--spacing-system-m)]">
        <NotificationsHistoryButton
          onClick={
            onHistoryClick
              ? () => {
                  onHistoryClick();
                  close();
                }
              : undefined
          }
          historyHref={historyHref}
        />
      </div>
    </>
  );

  if (layoutContainer) {
    return (
      <AppLayoutDrawer open={isOpen} onOpenChange={v => (v ? open() : close())}>
        <AppLayoutDrawerContent
          side="right"
          aria-describedby={undefined}
          // md matches the content's default mobileBreakpoint: below it the
          // panel is forced full-bleed (w-full), so the fixed width must not
          // apply there or the panel would detach from the right edge.
          className={cn('gap-[var(--spacing-system-m)] p-[var(--spacing-system-zero)] md:w-[26rem]', className)}
        >
          {content}
        </AppLayoutDrawerContent>
      </AppLayoutDrawer>
    );
  }

  return (
    <Drawer open={isOpen} onOpenChange={v => (v ? open() : close())}>
      <DrawerContent
        side="right"
        aria-describedby={undefined}
        offsetHeader
        className={cn(
          'w-[calc(100vw-2rem)] gap-[var(--spacing-system-m)] p-[var(--spacing-system-zero)] sm:w-[26rem] sm:max-w-[calc(100vw-2rem)]',
          className,
        )}
      >
        {content}
      </DrawerContent>
    </Drawer>
  );
}

interface DrawerScrollListProps {
  unreadNotifications: Notification[];
  liveDurationMs?: number;
  onComplete: (id: string) => void;
  onSettle: (id: string) => void;
  hasMore: boolean;
  isLoadingMore: boolean;
  loadMore?: () => void;
  loadMoreRootMargin: string;
  renderTile?: RenderNotificationTile;
}

function DrawerScrollList({
  unreadNotifications,
  liveDurationMs,
  onComplete,
  onSettle,
  hasMore,
  isLoadingMore,
  loadMore,
  loadMoreRootMargin,
  renderTile,
}: DrawerScrollListProps) {
  const scrollRef = useRef<HTMLDivElement>(null);
  const sentinelRef = useRef<HTMLDivElement>(null);
  // Refreshed after every commit, declared before the observer effect so it
  // wins the same flush. Not in the render body: the reader is the
  // IntersectionObserver callback, which cannot fire before a commit.
  const loadMoreRef = useRef(loadMore);
  useEffect(() => {
    loadMoreRef.current = loadMore;
  });

  useEffect(() => {
    if (!loadMore || !hasMore || isLoadingMore) return undefined;
    const sentinel = sentinelRef.current;
    const root = scrollRef.current;
    if (!sentinel || !root) return undefined;
    const observer = new IntersectionObserver(
      entries => {
        if (entries[0]?.isIntersecting) loadMoreRef.current?.();
      },
      { root, rootMargin: loadMoreRootMargin },
    );
    observer.observe(sentinel);
    return () => observer.disconnect();
  }, [hasMore, isLoadingMore, loadMore, loadMoreRootMargin]);

  const isEmpty = unreadNotifications.length === 0;
  return (
    <div
      ref={scrollRef}
      className="flex flex-1 flex-col gap-[var(--spacing-system-xs)] overflow-y-auto px-[var(--spacing-system-m)]"
    >
      {isEmpty && !isLoadingMore ? (
        <EmptyState />
      ) : (
        <>
          {unreadNotifications.map(n => {
            const custom = renderTile?.(n, { onComplete, onSettle, liveDurationMs });
            if (custom) return <div key={n.id}>{custom}</div>;
            return (
              <NotificationTile
                key={n.id}
                notification={n}
                liveDurationMs={liveDurationMs}
                onComplete={onComplete}
                onSettle={onSettle}
              />
            );
          })}
          {isLoadingMore && <DrawerLoadingTiles />}
          {loadMore && hasMore && <div ref={sentinelRef} className="h-1" aria-hidden="true" />}
        </>
      )}
    </div>
  );
}

function DrawerLoadingTiles() {
  return (
    // `contents`: the tiles stay the list's own items; the region adds the one announcement.
    <LoadingRegion label="Loading more notifications" className="contents">
      <UnifiedSkeleton className="h-16 w-full shrink-0 rounded-md border border-ods-border" />
      <UnifiedSkeleton className="h-16 w-full shrink-0 rounded-md border border-ods-border" />
    </LoadingRegion>
  );
}

function EmptyState() {
  return (
    <div className="flex flex-1 flex-col items-center justify-center gap-[var(--spacing-system-xs)] py-[var(--spacing-system-l)]">
      <BellOffIcon size={24} className="text-ods-text-secondary" />
      <p className="text-ods-text-secondary text-h6">No new notifications</p>
    </div>
  );
}

/**
 * The pop-up settings, behind the header's settings button. They are set once and rarely touched again, so they do
 * not take the list's height on every open; a popover over the drawer, not a block in its flow, so opening them moves
 * nothing. Closed on every open of the drawer: its content unmounts on close.
 */
function NotificationSettingsPopover({ children }: { children: ReactNode }) {
  return (
    <TooltipProvider delayDuration={300}>
      <Tooltip>
        <Popover>
          <PopoverTrigger asChild>
            <TooltipTrigger asChild>
              <Button variant="bare" size="icon-sm" type="button" aria-label="Notification settings">
                <Settings01Icon />
              </Button>
            </TooltipTrigger>
          </PopoverTrigger>
          <PopoverContent
            aria-label="Notification settings"
            align="end"
            className="w-80 max-w-[var(--radix-popover-content-available-width)] overflow-hidden rounded-md border-ods-border bg-ods-card p-0 text-ods-text-primary"
          >
            {children}
          </PopoverContent>
        </Popover>
        <TooltipContent side="bottom">Notification settings</TooltipContent>
      </Tooltip>
    </TooltipProvider>
  );
}

interface ToggleRowProps {
  checked: boolean;
  onChange: (value: boolean) => void;
}

function ShowNotificationsToggleRow({ checked, onChange }: ToggleRowProps) {
  const id = useId();
  return (
    <div className="flex items-center gap-[var(--spacing-system-s)] border-b border-ods-border p-[var(--spacing-system-sf)] last:border-b-0">
      <Switch
        checked={checked}
        onCheckedChange={onChange}
        aria-labelledby={`${id}-title`}
        aria-describedby={`${id}-hint`}
      />
      <div className="min-w-0 flex-1">
        <p id={`${id}-title`} className="text-ods-text-primary text-h4">
          Show Notifications
        </p>
        <p id={`${id}-hint`} className="text-ods-text-secondary text-h6">
          Show pop-up messages for new alerts
        </p>
      </div>
    </div>
  );
}

/** Switching on prompts for browser permission and commits only when granted; denied renders disabled (can't re-prompt programmatically); unsupported (SSR, iOS Safari) hides the row. */
function DesktopNotificationsToggleRow({ checked, onChange }: ToggleRowProps) {
  const { supported, permission, request } = useNotificationPermission();
  const id = useId();
  if (!supported) return null;

  const blocked = permission === 'denied';

  const handleChange = async (value: boolean) => {
    if (!value || permission === 'granted') {
      onChange(value);
      return;
    }
    if ((await request()) === 'granted') onChange(true);
  };

  return (
    <div className="flex items-center gap-[var(--spacing-system-s)] border-b border-ods-border p-[var(--spacing-system-sf)] last:border-b-0">
      <Switch
        checked={checked && permission === 'granted'}
        disabled={blocked}
        onCheckedChange={handleChange}
        aria-labelledby={`${id}-title`}
        aria-describedby={`${id}-hint`}
      />
      <div className="min-w-0 flex-1">
        <p id={`${id}-title`} className={cn('text-h4', blocked ? 'text-ods-text-secondary' : 'text-ods-text-primary')}>
          Desktop Notifications
        </p>
        <p id={`${id}-hint`} className="text-ods-text-secondary text-h6">
          {blocked ? 'Enable notifications in your browser settings' : 'Notify when this tab is in the background'}
        </p>
      </div>
    </div>
  );
}

interface HistoryButtonProps {
  onClick?: () => void;
  historyHref?: string;
}

function NotificationsHistoryButton({ onClick, historyHref }: HistoryButtonProps) {
  return (
    <SplitButton
      variant="outline"
      fullWidth
      onClick={onClick}
      mainDisabled={!onClick}
      leftIcon={<ClockHistoryIcon className="text-ods-text-secondary" />}
      groupAriaLabel="Notifications history"
      iconAction={{
        icon: <ArrowRightUpIcon className="text-ods-text-secondary" />,
        'aria-label': 'Open notifications history in a new tab',
        href: historyHref,
        openInNewTab: true,
        disabled: !historyHref,
      }}
    >
      Notifications History
    </SplitButton>
  );
}
