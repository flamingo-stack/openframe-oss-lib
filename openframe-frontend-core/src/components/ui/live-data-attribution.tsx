'use client';

import { Fragment } from 'react';
import Link from '../../embed-shims/next-link';
import type { DataChannel, DataLiveSources } from '../../types/data-sync';
import { cn } from '../../utils/cn';
import { LiveDot } from './live-dot';
import { useLoadingScope } from './loading-scope';
import { SourcesRow } from './sources-row';
import { Span } from './typography';

export interface LiveDataAttributionProps {
  /** The sources; null when they could not be read, and then there is no line. */
  live: DataLiveSources | null;
  /** The page that lists every source: the row links to it. */
  sourcesHref: string;
  /** The ways this platform serves the data, in the order they are said. None: the line does not mention any. */
  channels?: readonly DataChannel[];
  /** The sources are still being read (a loading scope does the same). */
  loading?: boolean;
}

/** A caption across the data it is about: one row, and on a phone two short ones. */
const LINE_CLASS =
  'flex flex-col gap-[var(--spacing-system-xxs)] text-ods-text-secondary text-h6 content-sm:flex-row content-sm:items-center content-sm:justify-between content-sm:gap-[var(--spacing-system-mf)]';
/** Quiet on purpose: a caption never competes with the page's own action, so its links show themselves on hover. */
const LINK_CLASS = 'underline-offset-2 hover:text-ods-text-primary hover:underline';

/**
 * Where a page's data comes from when many sources feed it as they publish (OpenSec's home): "Live from <the sources
 * row>" at one end, "Also available over MCP, API and RSS" at the other. One system's last sync is `DataAttribution`.
 */
export function LiveDataAttribution({
  live,
  sourcesHref,
  channels = [],
  loading: loadingProp = false,
}: LiveDataAttributionProps) {
  const loading = useLoadingScope() || loadingProp;
  if (!loading && !live?.total) return null;
  return (
    <div className={LINE_CLASS}>
      <div className="flex min-w-0 items-center gap-[var(--spacing-system-xsf)]">
        <LiveDot className="text-ods-success" />
        <Span tone="inherit" className="shrink-0">
          Live from
        </Span>
        <Link href={sourcesHref} className={cn(LINK_CLASS, 'min-w-0')}>
          <SourcesRow
            sources={live?.sources ?? []}
            total={live?.total ?? 0}
            ringClassName="ring-ods-bg"
            loading={loading}
          />
        </Link>
      </div>
      {channels.length > 0 && (
        <Span tone="inherit" className="shrink-0">
          Also available over{' '}
          {channels.map((channel, i) => (
            <Fragment key={channel.label}>
              {i > 0 && (i === channels.length - 1 ? ' and ' : ', ')}
              <Link href={channel.href} className={LINK_CLASS}>
                {channel.label}
              </Link>
            </Fragment>
          ))}
        </Span>
      )}
    </div>
  );
}
