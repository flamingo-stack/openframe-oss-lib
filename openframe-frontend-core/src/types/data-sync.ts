/**
 * Every system a shared page's records are mirrored from, with the name a page shows for it. THE list: `DataSync`,
 * `DataSyncLine`'s and `DataSyncIcon`'s marks, the docs hook and every host that answers a `sync` read it.
 */
export const DATA_SYNC_SOURCES = {
  clickup: 'ClickUp',
  hubspot: 'HubSpot',
  github: 'GitHub',
  openframe: 'OpenFrame',
  stripe: 'Stripe',
  quickbooks: 'QuickBooks',
} as const;

export type DataSyncSource = keyof typeof DATA_SYNC_SOURCES;

export function isDataSyncSource(value: unknown): value is DataSyncSource {
  return typeof value === 'string' && Object.prototype.hasOwnProperty.call(DATA_SYNC_SOURCES, value);
}

/**
 * Where a list's records are mirrored from and when that mirror last read them: the `sync` a shared page's
 * endpoint answers beside its records, drawn by `DataSyncLine`. Server-safe.
 */
export interface DataSync {
  /** The system the records are read from. */
  source: DataSyncSource;
  /** ISO instant of the mirror's last successful read, or null when it never ran. */
  syncedAt: string | null;
}

/** A source as a sources row shows it: its name, and its avatar or its site's icon. */
export interface PicturedSource {
  key?: string;
  name: string;
  avatarUrl?: string | null;
}

/** The faces a `SourcesRow` draws before its "+N" circle, loading or loaded. A host reads as many. */
export const SOURCES_ROW_FACES = 4;

/** What a page's data is pulled from as it is published. */
export interface DataLiveSources {
  /** Every source there is. */
  total: number;
  /** The first of them, best known first. */
  sources: PicturedSource[];
}

/** A way to take the data away ("MCP", "API", "RSS"), and the page that says how. */
export interface DataChannel {
  label: string;
  href: string;
}
