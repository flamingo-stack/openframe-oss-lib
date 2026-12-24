'use client';

/**
 * THE timeline: events down a rail, each with its marker on the rail (the person's avatar, or an icon for an event no
 * person did), what happened, an optional status badge, when, and anything else under it. Every vertical history in
 * the hub and its sites draws this one: a person's activity on their profile, a pull request's history in the queue, a
 * change set's merge order, a security story's history on the desk and on its public page.
 * Never hand-roll a rail of dots again.
 *
 * Loading (`loading`, or a loading scope): the same rail with each event's marker and lines as skeletons. A page of a
 * paged history held at its size (`reserveRows`): a short page is followed by unseen loading events up to it, so the
 * timeline is one height loading, short and full, and nothing below it moves.
 */

import type { ReactNode } from 'react';
import Link from '../../embed-shims/next-link';
import { useIsHydrated } from '../../hooks/ui/use-is-hydrated';
import { cn, formatRelativeTime } from '../../utils';
import { navLinkTarget, newTabAnchorAttrs } from '../chat/utils/nav-anchor-props';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { useLoadingScope } from './loading-scope';
import { SquareAvatar } from './square-avatar';
import { StatusBadge } from './status-badge';

type BadgeScheme = NonNullable<Parameters<typeof StatusBadge>[0]['colorScheme']>;

export interface TimelineEvent {
  id: string;
  /** When it happened (ISO): shown relative, with the exact time on hover. */
  at?: string | null;
  /** The person who did it: their avatar is the marker and their name opens the line (a link to their page when given, another site's in a new tab). */
  actor?: { name: string; avatarUrl?: string | null; href?: string | null } | null;
  /** The marker when no person did it (an icon). Neither actor nor marker: a dot. */
  marker?: ReactNode;
  /** What happened, after the actor's name. */
  title?: ReactNode;
  /** The event's kind as a badge (Approved, Snoozed, Overdue…). */
  badge?: { text: string; colorScheme: BadgeScheme } | null;
  /** An event that needs someone: its title in the accent. */
  attention?: boolean;
  /** Anything under the line (cards, a reason). */
  children?: ReactNode;
}

/** The marker column and the rail through it, shared by an event and its loading form. */
const LIST_CLASS = 'relative flex flex-col';
const ITEM_CLASS = 'relative flex gap-[var(--spacing-system-sf)] pb-[var(--spacing-system-mf)] last:pb-0';
/** The rail: from under this marker to the next one; the last event has none. */
const RAIL_CLASS = 'absolute left-3 top-7 bottom-0 w-px -translate-x-1/2 bg-ods-border group-last/event:hidden';
const MARKER_CLASS = 'relative z-10 flex h-6 w-6 shrink-0 items-center justify-center';
const DOT_CLASS = 'h-2.5 w-2.5 rounded-full bg-ods-border';
const BODY_CLASS = 'flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xxs)] pt-0.5';
const LINE_CLASS =
  'flex min-w-0 flex-wrap items-center gap-x-[var(--spacing-system-xsf)] gap-y-[var(--spacing-system-xxs)] text-h6';
const TIME_CLASS = 'text-h6 text-ods-text-secondary';

function exactTime(at: string): string {
  const d = new Date(at);
  return Number.isNaN(d.getTime()) ? at : d.toLocaleString();
}

function Marker({ event }: { event: TimelineEvent }) {
  if (event.actor)
    return (
      <SquareAvatar
        src={event.actor.avatarUrl ?? undefined}
        fallback={event.actor.name}
        alt={event.actor.name}
        size="xs"
        variant="round"
      />
    );
  return <>{event.marker ?? <span className={DOT_CLASS} />}</>;
}

export function Timeline({
  events,
  loading = false,
  loadingRows = 0,
  loadingMarker = 'avatar',
  reserveRows = 0,
  className,
}: {
  events: readonly TimelineEvent[];
  loading?: boolean;
  /** Events drawn while loading: the host's page size, limit or declared typical count (a timeline that loads names it). */
  loadingRows?: number;
  /** The marker the loading form draws: a person's avatar, or a dot for a timeline whose events name no person. */
  loadingMarker?: 'avatar' | 'dot';
  /** Hold the timeline at this many events: a short page is followed by unseen loading events up to it. */
  reserveRows?: number;
  className?: string;
}) {
  // A relative time and its exact time (in the visitor's zone) differ between the server and the browser, so the time
  // line holds its height with a blank until the page has hydrated: events read with the page draw from the first paint.
  const hydrated = useIsHydrated();
  if (useLoadingScope() || loading)
    return <TimelineSkeleton rows={Math.max(loadingRows, reserveRows)} marker={loadingMarker} className={className} />;
  return (
    <ol className={cn(LIST_CLASS, className)}>
      {events.map(event => (
        <li key={event.id} className={cn(ITEM_CLASS, 'group/event')}>
          <span className={RAIL_CLASS} aria-hidden />
          <span className={MARKER_CLASS}>
            <Marker event={event} />
          </span>
          <div className={BODY_CLASS}>
            {(event.actor || event.title || event.badge) && (
              <div className={LINE_CLASS}>
                {event.actor &&
                  (event.actor.href ? (
                    <Link
                      href={event.actor.href}
                      className="text-ods-text-primary hover:underline"
                      {...newTabAnchorAttrs(navLinkTarget(null, event.actor.href).isNewTab, event.actor.href)}
                    >
                      {event.actor.name}
                    </Link>
                  ) : (
                    <span className="text-ods-text-primary">{event.actor.name}</span>
                  ))}
                {event.title && (
                  <span
                    className={
                      event.attention
                        ? 'text-ods-accent'
                        : event.actor
                          ? 'text-ods-text-secondary'
                          : 'text-ods-text-primary'
                    }
                  >
                    {event.title}
                  </span>
                )}
                {event.badge && (
                  <StatusBadge text={event.badge.text} variant="button" colorScheme={event.badge.colorScheme} />
                )}
              </div>
            )}
            {event.at && (
              <time className={TIME_CLASS} dateTime={event.at} title={hydrated ? exactTime(event.at) : undefined}>
                {hydrated ? formatRelativeTime(event.at) : '\u00a0'}
              </time>
            )}
            {event.children}
          </div>
        </li>
      ))}
      {Array.from({ length: Math.max(0, reserveRows - events.length) }, (_, i) => (
        <SkeletonEvent key={`reserved-${i}`} marker={loadingMarker} reserved />
      ))}
    </ol>
  );
}

/** One event's loading form; `reserved`: unseen, holding a short page's place. */
function SkeletonEvent({ marker, reserved = false }: { marker: 'avatar' | 'dot'; reserved?: boolean }) {
  return (
    <li className={cn(ITEM_CLASS, 'group/event', reserved && 'invisible')} aria-hidden={reserved || undefined}>
      <span className={RAIL_CLASS} aria-hidden />
      <span className={MARKER_CLASS}>
        {marker === 'avatar' ? <SquareAvatar loading size="xs" variant="round" /> : <span className={DOT_CLASS} />}
      </span>
      <div className={BODY_CLASS}>
        <TextLineSkeleton type="h6" className="w-3/5" />
        <TextLineSkeleton type="h6" className="w-16" />
      </div>
    </li>
  );
}

function TimelineSkeleton({ rows, marker, className }: { rows: number; marker: 'avatar' | 'dot'; className?: string }) {
  return (
    <ol className={cn(LIST_CLASS, className)} aria-busy>
      {Array.from({ length: rows }, (_, i) => (
        <SkeletonEvent key={i} marker={marker} />
      ))}
    </ol>
  );
}
