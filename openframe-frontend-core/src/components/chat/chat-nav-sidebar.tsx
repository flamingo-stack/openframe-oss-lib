'use client';

import { forwardRef, type ButtonHTMLAttributes, type HTMLAttributes, type ReactNode } from 'react';
import { useClippedLabelTooltip } from '../../hooks/ui/use-clipped-label-tooltip';
import { cn } from '../../utils/cn';
import { MediaSkeleton, TextLineSkeleton } from '../loading/unified-skeleton';
import { BUTTON_KIND_CLASS, Button } from '../ui/button';
import { LIST_FADE_PX, edgeFadeMask } from '../ui/edge-fade-mask';
import { FloatingTooltip } from '../ui/floating-tooltip';
import { LoadingItems, loadingItemProps, useLoadingScope } from '../ui/loading-scope';
import { useScrollFade } from '../ui/scroll-fade';

export interface ChatNavSidebarItem {
  id: string;
  label: string;
  /** 24px glyph before the label. */
  icon: ReactNode;
  /** The view this item opens is the one on screen. */
  active?: boolean;
  onClick?: () => void;
  /** Still read (its label comes from the server): the row keeps its place and draws its label as a bar. */
  loading?: boolean;
}

export interface ChatNavSidebarProps extends HTMLAttributes<HTMLElement> {
  /** Brand row at the top. */
  logo?: ReactNode;
  /** Primary actions under the logo (new chat, archive, help, ...). */
  items: ChatNavSidebarItem[];
  /** Caption over the list (e.g. "Your Current Chats"). */
  sectionLabel?: string;
  /** Control at the caption's end (e.g. a ⋯ menu that filters or searches the list). */
  sectionActions?: ReactNode;
  /** Pinned between the caption and the list (e.g. a search field). */
  listHeader?: ReactNode;
  /** The list itself, typically `ChatListItem` rows or an empty state. Scrolls
   *  on its own; everything above it stays put. */
  children?: ReactNode;
  /** Pinned under the list, full width, above a divider (e.g. the MSP card). */
  footer?: ReactNode;
}

/**
 * Left rail of the fae chat v2 layout (Figma `chat-sidebar`): brand, a stack of
 * navigation actions, a captioned scrolling list and a pinned footer. It only
 * lays things out; which rows exist, what they show and what selecting them
 * does belong to the host.
 */
const ChatNavSidebar = forwardRef<HTMLElement, ChatNavSidebarProps>(
  ({ className, logo, items, sectionLabel, sectionActions, listHeader, children, footer, ...props }, ref) => {
    const { scrollRef, fadeTop, fadeBottom, update: updateFade } = useScrollFade<HTMLDivElement>();

    return (
      <aside
        ref={ref}
        className={cn('flex h-full w-[296px] shrink-0 flex-col border-r border-ods-border bg-ods-bg', className)}
        {...props}
      >
        <div className="flex min-h-0 flex-1 flex-col gap-[var(--spacing-system-m)] px-[var(--spacing-system-xs)] pt-[var(--spacing-system-mf)]">
          {logo && <div className="flex shrink-0 items-center px-[var(--spacing-system-xs)]">{logo}</div>}

          <nav className="flex shrink-0 flex-col gap-[var(--spacing-system-xxs)]">
            {items.map(item => (
              <ChatNavSidebarButton
                key={item.id}
                icon={item.icon}
                active={item.active}
                onClick={item.onClick}
                disabled={item.loading}
                // The skeleton is hidden from screen readers, so a loading row keeps its name here.
                aria-label={item.loading ? item.label : undefined}
                aria-busy={item.loading || undefined}
              >
                {item.loading ? <TextLineSkeleton as="span" type="h4" className="w-36" /> : item.label}
              </ChatNavSidebarButton>
            ))}
          </nav>

          <div className="flex min-h-0 flex-1 flex-col gap-[var(--spacing-system-xxs)]">
            {sectionLabel && (
              <div className="flex shrink-0 items-end gap-[var(--spacing-system-m)] px-[var(--spacing-system-xs)] pt-[var(--spacing-system-xs)]">
                <p className="min-w-0 flex-1 text-ods-text-secondary text-h5">{sectionLabel}</p>
                {sectionActions}
              </div>
            )}
            {listHeader && <div className="shrink-0">{listHeader}</div>}
            <div className="relative flex min-h-0 flex-1 flex-col">
              <div
                ref={scrollRef}
                onScroll={updateFade}
                className="flex min-h-0 flex-1 flex-col gap-[var(--spacing-system-xxs)] overflow-y-auto overscroll-contain pb-[var(--spacing-system-mf)]"
                style={edgeFadeMask({ top: fadeTop && LIST_FADE_PX, bottom: fadeBottom && LIST_FADE_PX })}
              >
                {children}
              </div>
            </div>
          </div>
        </div>

        {footer && <div className="shrink-0 border-t border-ods-border">{footer}</div>}
      </aside>
    );
  },
);

ChatNavSidebar.displayName = 'ChatNavSidebar';

interface ChatNavSidebarButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  icon: ReactNode;
  active?: boolean;
}

function ChatNavSidebarButton({ icon, active, className, children, ...props }: ChatNavSidebarButtonProps) {
  return (
    <Button
      variant="row"
      type="button"
      aria-current={active ? 'page' : undefined}
      data-state={active ? 'active' : undefined}
      // The current entry is marked by the accent text alone: no surface, hovered or selected.
      data-tone="link"
      className={className}
      {...props}
    >
      <span className={cn('flex shrink-0 [&_svg]:size-6', active ? 'text-ods-accent' : 'text-ods-text-secondary')}>
        {icon}
      </span>
      <span className="min-w-0 flex-1 truncate">{children}</span>
    </Button>
  );
}

export interface ChatListItemProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'title'> {
  title: ReactNode;
  /** Second line (e.g. the ticket number). */
  subtitle?: ReactNode;
  /** 16px mark before the title (e.g. a resolved check). */
  leading?: ReactNode;
  /** 24px status glyph at the row's end. */
  trailing?: ReactNode;
  /** The chat open on screen. */
  active?: boolean;
  /** The chat is still being read: the row draws its skeleton (as it does in a loading scope). */
  loading?: boolean;
  /** The row's place in its list: picks the loading title bar's width, so a page of loading rows reads like a list. */
  index?: number;
  /**
   * `'compact'`: the three-column shell's chat item — 32px, a 14px title, the
   * selected chat on the shell's tint (ODS v2 `open colors/yellow sec`). Default:
   * the 40px row with an 18px title.
   */
  size?: 'default' | 'compact';
}

/** The compact row's box and its selected tint (over the row kind's accent fill). */
const COMPACT_ITEM_CLASS = cn(
  'h-8 gap-[var(--spacing-system-xsf)] px-[var(--spacing-system-xsf)] py-[var(--spacing-system-xxs)] text-h6',
  'data-[tone=accent]:data-[state=active]:bg-ods-accent-tint data-[tone=accent]:data-[state=active]:hover:bg-ods-accent-tint data-[tone=accent]:data-[state=active]:active:bg-ods-accent-tint',
);

/** A loading chat row's title widths, cycled by index: a believable spread, the same on every load. Shared by every
 *  chat list's loading rows. */
export const SKELETON_TITLE_WIDTHS = ['w-3/5', 'w-4/5', 'w-2/5', 'w-3/4', 'w-1/2', 'w-2/3'];

/** The trailing glyph's 24px box at the row's end, loaded and loading. */
const TRAILING_CLASS = 'flex shrink-0 items-center [&_svg]:size-6';

/** The row's box, loaded and loading: the lib's list row (`Button variant="row"`), which the loading `div` draws too. */
const CHAT_LIST_ITEM_CLASS = cn(BUTTON_KIND_CLASS.row, 'shrink-0');

/**
 * One row of the `ChatNavSidebar` list (Figma `chat-list-item`): a one-line
 * title over a caption, an optional mark before the title and a status glyph
 * at the end. The selected row takes the accent's secondary fill, so a tenant
 * accent recolours it with the rest of the brand. ONE switch (`useLoadingScope() || loading`): while the chat is read
 * the SAME row (an inert `div`) draws its title and caption as bars and its trailing glyph as an icon box; the `leading`
 * mark stays.
 */
const ChatListItem = forwardRef<HTMLButtonElement, ChatListItemProps>(
  (
    {
      className,
      title,
      subtitle,
      leading,
      trailing,
      active,
      loading: loadingProp = false,
      index = 0,
      size = 'default',
      ...props
    },
    ref,
  ) => {
    const loading = useLoadingScope() || loadingProp;
    // A title the list clips: its full text in a tooltip over it, only while clipped and where a pointer can hover.
    const { ref: titleRef, enabled: titleTooltip } = useClippedLabelTooltip<HTMLSpanElement>(title);
    const content = (
      <>
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="flex min-w-0 items-center gap-[var(--spacing-system-xxs)]">
            {leading && <span className="flex shrink-0 items-center [&_svg]:size-4">{leading}</span>}
            {loading ? (
              <TextLineSkeleton type="h4" className={SKELETON_TITLE_WIDTHS[index % SKELETON_TITLE_WIDTHS.length]} />
            ) : (
              <FloatingTooltip
                content={title}
                side="top"
                as="span"
                disabled={!titleTooltip}
                triggerClassName="min-w-0 flex-1"
              >
                <span
                  ref={titleRef}
                  className={cn(
                    'block min-w-0 truncate',
                    size === 'compact' ? 'text-h6' : 'text-h4',
                    active ? 'text-ods-accent' : 'text-ods-text-primary',
                  )}
                >
                  {title}
                </span>
              </FloatingTooltip>
            )}
          </span>
          {subtitle != null &&
            (loading ? (
              <TextLineSkeleton type="h6" className="w-1/3" />
            ) : (
              <span className={cn('truncate text-h6', active ? 'text-ods-text-primary' : 'text-ods-text-secondary')}>
                {subtitle}
              </span>
            ))}
        </span>
        {loading
          ? trailing != null && (
              // The status glyph's 24px box (`MediaSkeleton.Icon` md), the loaded glyph's size.
              <span className={TRAILING_CLASS}>
                <MediaSkeleton.Icon size="md" />
              </span>
            )
          : trailing && <span className={TRAILING_CLASS}>{trailing}</span>}
      </>
    );
    if (loading) {
      return (
        <div
          aria-hidden
          data-tone="accent"
          className={cn(CHAT_LIST_ITEM_CLASS, className)}
          {...loadingItemProps(props)}
        >
          {content}
        </div>
      );
    }
    return (
      <Button
        variant="row"
        ref={ref}
        type="button"
        aria-current={active ? 'true' : undefined}
        data-state={active ? 'active' : undefined}
        // The selected chat takes the accent's secondary fill, with no hover surface.
        data-tone="accent"
        className={cn('shrink-0', size === 'compact' && COMPACT_ITEM_CLASS, className)}
        {...props}
      >
        {content}
      </Button>
    );
  },
);

ChatListItem.displayName = 'ChatListItem';

/**
 * A chat list's first page while it is read: `count` loading {@link ChatListItem} rows (the list's page size), each a
 * list item, with the caption and trailing parts the list's loaded rows have.
 */
function ChatListItemLoadingPage({
  count,
  subtitle = false,
  trailing = false,
}: {
  count: number;
  subtitle?: boolean;
  trailing?: boolean;
}) {
  return (
    <LoadingItems count={count}>
      {index => (
        <ChatListItem
          loading
          index={index}
          title=""
          subtitle={subtitle ? '' : undefined}
          trailing={trailing ? '' : undefined}
          data-loading-item
        />
      )}
    </LoadingItems>
  );
}

export { ChatNavSidebar, ChatListItem, ChatListItemLoadingPage };
