'use client';

import { useRequiredChatRuntime } from '../../../contexts/chat-runtime-context';
import { useMessageSourceOf } from '../message-citations';
import { recordLinkTargetOf } from '../utils/card-destination';
import { sourceRowInputOf } from '../utils/cited-sources';
import { recordChipMenu, useRecordDestination } from './dispatch';
import { RecordChipBox } from './record-chip-box';

/** The lib's chip: the record opens where its card opens (the card's row query, so a chip beside its card adds none). */
export function ResolvedRecordChip({ type, id, label }: { type: string; id: string; label: string }) {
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
