'use client';

import { useChatRuntime, useRequiredChatRuntime } from '../../../contexts/chat-runtime-context';
import { InlineChip } from '../inline-chip';
import { useMessageSourceOf } from '../message-citations';
import { recordLinkTargetOf } from '../utils/card-destination';
import { sourceRowInputOf } from '../utils/cited-sources';
import { linkAddress, navLinkTarget } from '../utils/nav-anchor-props';
import { isRelativeHref } from '../utils/new-tab-rel';
import { recordChipMenu, useRecordDestination } from './dispatch';
import { RecordChipBox } from './record-chip-box';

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
  return props.href === undefined ? <ResolvedRecordChip {...props} /> : <HostRecordChip {...props} href={props.href} />;
}

/** The lib's chip: the record opens where its card opens (the card's row query, so a chip beside its card adds none). */
function ResolvedRecordChip({ type, id, label }: RecordChipProps) {
  const runtime = useRequiredChatRuntime();
  // The message's own source part says where the record lives, as it does for its card: a row this platform cannot
  // read leaves the chip its link.
  const source = useMessageSourceOf(type, id);
  const url = source ? (sourceRowInputOf(source).externalUrl ?? null) : null;
  const { finalChatRef, hostRoute, isNewTab, path } = useRecordDestination({ type, id, title: label, url });
  const href = finalChatRef.url ?? null;
  return (
    <RecordChipBox
      record={finalChatRef}
      label={label}
      destination={recordLinkTargetOf({
        url: href,
        targetPlatform: finalChatRef.targetPlatform ?? null,
        path,
        hostRoute,
        isNewTab,
      })}
      runtime={runtime}
      menuOf={recordChipMenu}
    />
  );
}

/** A host's chip: the record opens on the host's own page for it. */
function HostRecordChip({ type, id, label, href }: RecordChipProps & { href: string | null }) {
  const runtime = useRequiredChatRuntime();
  const target = href ? navLinkTarget(runtime, href, null, { hostRoute: isRelativeHref(href) }) : null;
  const destination =
    href && target
      ? {
          url: linkAddress(target, href),
          targetPlatform: null,
          path: null,
          hostRoute: target.hostRoute,
          isNewTab: target.isNewTab,
        }
      : null;
  return (
    <RecordChipBox
      record={{ type, id, title: label, url: destination?.url ?? null }}
      label={label}
      destination={destination}
      runtime={runtime}
      menuOf={recordChipMenu}
    />
  );
}
