'use client';

import { useRequiredChatRuntime } from '../../../contexts/chat-runtime-context';
import { hostRecordTarget } from '../utils/card-destination';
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
  const destination = href ? hostRecordTarget(href, runtime) : null;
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
