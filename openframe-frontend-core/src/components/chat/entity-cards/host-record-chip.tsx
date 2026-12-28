'use client';

import { useRequiredChatRuntime } from '../../../contexts/chat-runtime-context';
import { linkAddress, navLinkTarget } from '../utils/nav-anchor-props';
import { isRelativeHref } from '../utils/new-tab-rel';
import { recordChipMenu } from './dispatch';
import { RecordChipBox } from './record-chip-box';

/** A host's chip: the record opens on the host's own page for it. */
export function HostRecordChip({
  type,
  id,
  label,
  href,
}: {
  type: string;
  id: string;
  label: string;
  href: string | null;
}) {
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
