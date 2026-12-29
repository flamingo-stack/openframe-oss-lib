'use client';

import { Fragment, type ReactNode } from 'react';
import Link from '../../embed-shims/next-link';
import {
  DATA_SYNC_SOURCES,
  LIVE_SOURCE_LOGOS,
  type DataChannel,
  type DataLiveSources,
  type DataSync,
  type DataSyncSource,
} from '../../types/data-sync';
import { cn } from '../../utils/cn';
import { formatDate } from '../../utils/format';
import { ClickupIcon } from '../icons-v2-generated/brand-logos/clickup-icon';
import { GithubClassicIcon } from '../icons-v2-generated/brand-logos/github-classic-icon';
import { HubspotIcon } from '../icons-v2-generated/brand-logos/hubspot-icon';
import { OpenframeLogoGreyIcon } from '../icons-v2-generated/brand-logos/openframe-logo-grey-icon';
import { QuickbooksIcon } from '../icons-v2-generated/brand-logos/quickbooks-icon';
import { StripeIcon } from '../icons-v2-generated/brand-logos/stripe-icon';
import { TextLineSkeleton, UnifiedSkeleton } from '../loading/unified-skeleton';
import { TOOL_MARK_CLASS } from '../platform/tool-badge-mark';
import { AvatarStack } from './avatar-stack';
import { LiveDot } from './live-dot';
import { useLoadingScope } from './loading-scope';

/** The line of a page fed by many sources as they publish, instead of one system's last sync. */
interface LiveDataAttributionProps {
  /** The sources; null when they could not be read, and then there is no line. */
  live: DataLiveSources | null;
  /** The page that lists every source: the count links to it. */
  sourcesHref: string;
  /** The ways this platform serves the data, in the order they are said. None: the line does not mention any. */
  channels?: readonly DataChannel[];
  /** The sources are still being read (a loading scope does the same). */
  loading?: boolean;
}

interface SyncedDataAttributionProps {
  /** The source's mark, sized by the caller (e.g. `<CartaIcon className="h-4 w-4" />`). */
  icon?: ReactNode;
  /** The system the data is read from ("Carta", "QuickBooks", "Vanta"). */
  source: string;
  /** ISO instant of the last successful sync, or null when it never ran. */
  lastUpdated: string | null;
  /** One control at the end of the line: a way to take this data away (a `DownloadButton` for a file of it). */
  action?: ReactNode;
}

export type DataAttributionProps = SyncedDataAttributionProps | LiveDataAttributionProps;

const LINE_CLASS =
  'flex shrink-0 flex-col gap-[var(--spacing-system-xsf)] text-ods-text-primary text-h6 content-sm:flex-row content-sm:items-center content-sm:gap-[var(--spacing-system-sf)]';
const ITEM_CLASS = 'flex items-center gap-[var(--spacing-system-xsf)]';
const ACTION_CLASS = 'flex content-sm:pl-[var(--spacing-system-xs)]';
const UPDATED_CLASS = 'text-ods-text-secondary';
/** A read word inside the line's own words: a bar of the line's height, on its baseline. */
const WORD_BAR_CLASS = 'inline-block align-bottom';

function Separator() {
  return (
    <span className="hidden text-ods-text-secondary content-sm:inline" aria-hidden="true">
      &middot;
    </span>
  );
}

/**
 * THE line that says where a page's data comes from. One system's (the cap table, the financials, the Trust Center):
 * "Data from <source> · Last updated: <date>". Many sources read as they publish (OpenSec's home): "Live from <n>
 * sources <logos>" at one end, "Also available over MCP, API and RSS" at the other.
 */
export function DataAttribution(props: DataAttributionProps) {
  return 'live' in props ? <LiveDataAttribution {...props} /> : <SyncedDataAttribution {...props} />;
}

/** A caption across the foot of the data it is about: one row, and on a phone two short ones. */
const LIVE_LINE_CLASS =
  'flex flex-col gap-[var(--spacing-system-xsf)] text-ods-text-secondary text-h6 content-sm:flex-row content-sm:items-center content-sm:justify-between';
/** Quiet on purpose: a caption never competes with the page's own action, so its links show themselves on hover. */
const LIVE_LINK_CLASS = 'underline-offset-4 hover:text-ods-text-primary hover:underline';
const LIVE_LOGOS_CLASS = 'opacity-60 grayscale';

function LiveDataAttribution({
  live,
  sourcesHref,
  channels = [],
  loading: loadingProp = false,
}: LiveDataAttributionProps) {
  const loading = useLoadingScope() || loadingProp;
  if (!loading && !live?.total) return null;
  return (
    <div className={LIVE_LINE_CLASS}>
      <div className={ITEM_CLASS}>
        <LiveDot className="text-ods-success" />
        <span>
          Live from{' '}
          <Link href={sourcesHref} className={LIVE_LINK_CLASS}>
            {loading || !live ? (
              <TextLineSkeleton type="inherit" as="span" className={cn(WORD_BAR_CLASS, 'w-16')} />
            ) : (
              `${live.total} ${live.total === 1 ? 'source' : 'sources'}`
            )}
          </Link>
        </span>
        <AvatarStack
          people={live?.pictured ?? []}
          max={LIVE_SOURCE_LOGOS}
          size="xs"
          overlap={false}
          label="Sources"
          loading={loading}
          className={LIVE_LOGOS_CLASS}
        />
      </div>
      {channels.length > 0 && (
        <span>
          Also available over{' '}
          {channels.map((channel, i) => (
            <Fragment key={channel.label}>
              {i > 0 && (i === channels.length - 1 ? ' and ' : ', ')}
              <Link href={channel.href} className={LIVE_LINK_CLASS}>
                {channel.label}
              </Link>
            </Fragment>
          ))}
        </span>
      )}
    </div>
  );
}

/** The date is UTC (`formatDate`), so a server-rendered page and its hydrated copy print the same text. */
function SyncedDataAttribution({ icon, source, lastUpdated, action }: SyncedDataAttributionProps) {
  if (useLoadingScope()) return <DataAttributionSkeleton icon={icon} action={action} />;
  return (
    <div className={LINE_CLASS}>
      <div className={ITEM_CLASS}>
        {icon}
        <span>Data from {source}</span>
      </div>
      <Separator />
      <span className={UPDATED_CLASS}>Last updated: {lastUpdated ? formatDate(lastUpdated) : 'Never'}</span>
      {action ? <div className={ACTION_CLASS}>{action}</div> : null}
    </div>
  );
}

/**
 * `DataAttribution` while it is read: the same line (two lines below `content-sm`, one row above it), its own
 * words drawn for real, the source and the date bars of the line's height, so the line does not move when it
 * fills in. The source's mark is the one given (a brand glyph is static), else a box of its size.
 */
function DataAttributionSkeleton({ icon, action }: Pick<SyncedDataAttributionProps, 'icon' | 'action'> = {}) {
  return (
    <div className={LINE_CLASS} aria-hidden="true">
      <div className={ITEM_CLASS}>
        {icon ?? <UnifiedSkeleton className={cn(TOOL_MARK_CLASS, 'rounded')} />}
        <span>
          Data from <TextLineSkeleton type="inherit" as="span" className={`${WORD_BAR_CLASS} w-20`} />
        </span>
      </div>
      <Separator />
      <span className={UPDATED_CLASS}>
        Last updated: <TextLineSkeleton type="inherit" as="span" className={`${WORD_BAR_CLASS} w-24`} />
      </span>
      {/* The control is the page's own, drawn for real but inert while the line is read. */}
      {action ? (
        <div className={ACTION_CLASS} inert>
          {action}
        </div>
      ) : null}
    </div>
  );
}

/** The mark each sync source is drawn with (the app's standard brand marks); its name is `DATA_SYNC_SOURCES`'. */
const DATA_SYNC_ICONS: Record<DataSyncSource, (props: { size?: number }) => ReactNode> = {
  clickup: ClickupIcon,
  hubspot: HubspotIcon,
  github: GithubClassicIcon,
  // The OpenFrame mark drawn in `currentColor`, so it reads as the text beside it in both themes.
  openframe: OpenframeLogoGreyIcon,
  stripe: StripeIcon,
  quickbooks: QuickbooksIcon,
};

/** A sync source's mark, the one `DataSyncLine` draws: for a page that names the source in its own words. */
export function DataSyncIcon({ source, size = 16 }: { source: DataSyncSource; size?: number }) {
  const Icon = DATA_SYNC_ICONS[source];
  return <Icon size={size} />;
}

/**
 * THE sync line of a shared page whose records an API reads from a mirror (the roadmap and the delivery board:
 * ClickUp; the ticket center: HubSpot; the docs and the legal documents: GitHub). The page draws whatever `sync`
 * its endpoint answers, so a host that states none shows no line. `loading` draws the line's skeleton, so the page
 * does not move when it fills in. It sits on its own row, at the end; `inline` leaves it in the caller's row.
 */
export function DataSyncLine({
  sync,
  loading: loadingProp = false,
  stated = true,
  inline = false,
  action,
}: {
  sync?: DataSync | null;
  loading?: boolean;
  /**
   * The host states a sync for this page (its source is a mirror). While the sync is read, the line's skeleton is
   * drawn only then: a page whose host states none shows no line, loading or loaded. Default `true`.
   */
  stated?: boolean;
  inline?: boolean;
  action?: ReactNode;
}) {
  // While the sync is read (in a page's loading state, or `loading`), a host that states one holds its line.
  const inScope = useLoadingScope();
  const loading = (loadingProp || inScope) && stated;
  if (!loading && !(sync && sync.source in DATA_SYNC_ICONS)) return null;
  const line =
    loading || !sync ? (
      <DataAttributionSkeleton action={action} />
    ) : (
      <DataAttribution
        icon={<DataSyncIcon source={sync.source} />}
        source={DATA_SYNC_SOURCES[sync.source]}
        lastUpdated={sync.syncedAt}
        action={action}
      />
    );
  return inline ? line : <div className="flex w-full justify-end">{line}</div>;
}
