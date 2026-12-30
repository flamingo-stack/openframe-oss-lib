'use client';

import { useChatRuntime } from '../../../contexts/chat-runtime-context';
import { InlineChip } from '../inline-chip';
import { HostRecordChip } from './host-record-chip';
import { ResolvedRecordChip } from './resolved-record-chip';

export interface RecordChipProps {
  type: string;
  id: string;
  label: string;
  /**
   * The host's own page for the record (a route of the host's: the product's device or script page). Absent, the chip
   * opens the record where its card does (`useRecordDestination`); `null`, the host has no page for it.
   */
  href?: string | null;
  /** The record's name is still being read: the chip's own skeleton. */
  loading?: boolean;
}

/**
 * THE chip of a record in a sentence, the lib's and a host's alike: the name in the chat's one inline box
 * (`InlineChip`), opening the record through `RecordAnchor`. Its action, inside the same box: in an answer
 * (`MessageRecordLinkProvider`), the record's "⋯" menu, the same rows as its card (`recordMenuGroups`); for an attached
 * context item, a new-tab link where this window opens tabs (`navigation.opensTabs`). Outside a chat runtime (nothing to
 * route through), and for a record no page shows, it is drawn without a link.
 */
export function RecordChip(props: RecordChipProps) {
  const runtime = useChatRuntime();
  if (props.loading) return <InlineChip label="" loading />;
  if (!runtime) return <InlineChip label={props.label} />;
  const { type, id, label, href } = props;
  return href === undefined ? (
    <ResolvedRecordChip type={type} id={id} label={label} />
  ) : (
    <HostRecordChip type={type} id={id} label={label} href={href} />
  );
}
