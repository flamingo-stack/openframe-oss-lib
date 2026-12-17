'use client';

/**
 * Picks the record a playbook's command takes, after it in the composer: the composer's own `@` picker
 * ({@link ChatContextPicker}), opened straight on one kind of record. A playbook's form asks for one in a field
 * (`RecordField`); both list the same records, through {@link useRecordItems}.
 *
 * An OpenFrame record (`device`, `organization`) is listed by the host, through the `renderItems` its `@` picker uses
 * ({@link RecordPickerHostContext}), so its name never goes to the hub. Anything else is the hub's content, read by
 * `usePlaybookRecords` and drawn in the same list.
 */

import { createContext, useContext, useMemo } from 'react';
import {
  OPENFRAME_RECORD_NOUN,
  OPENFRAME_RECORD_TYPE,
  openFrameRecordKindOf,
} from '../../chat-protocol/openframe-record-types';
import { recordLinkMarkdown } from '../../chat-protocol/record-link';
import { useChatRuntime } from '../../contexts/chat-runtime-context';
import { ChatContextPicker } from './chat-context-picker';
import { HubRecordItems, type RecordItemsOf } from './hub-record-items';
import type { ChatContextItem, ChatContextPickerConfig, PickedRecord } from './types/context-item.types';

/** The host's `@` picker, for the pickers outside the composer; null where the host has none. */
export const RecordPickerHostContext = createContext<ChatContextPickerConfig | null>(null);

/** Whether records of this source can be listed here. Where they cannot, the name is typed. */
export function useCanPickRecords(source: string | undefined): boolean {
  const host = useContext(RecordPickerHostContext);
  const runtime = useChatRuntime();
  if (!source) return false;
  return openFrameRecordKindOf(source) ? host !== null : runtime !== null;
}

export interface RecordItems {
  type: string;
  /** What the host calls one of them, when it is an OpenFrame record. */
  label: string | undefined;
  renderItems: ChatContextPickerConfig['renderItems'];
  /** What picking an item puts after the command or in the form. */
  pickedOf: (item: ChatContextItem) => PickedRecord;
}

/** The list of one kind of record, whoever holds it. */
export function useRecordItems({ command, source, input, offered }: RecordItemsOf): RecordItems {
  const host = useContext(RecordPickerHostContext);
  const kind = openFrameRecordKindOf(source);
  const hostRenderItems = host?.renderItems;
  const label = kind && (host?.entityTypes.find(entity => entity.type === kind)?.label ?? OPENFRAME_RECORD_NOUN[kind]);
  return useMemo(
    () => ({
      type: kind ?? source,
      label,
      renderItems: args =>
        kind && hostRenderItems ? (
          hostRenderItems(args)
        ) : (
          <HubRecordItems {...args} command={command} source={source} input={input} offered={offered} />
        ),
      pickedOf: item =>
        kind
          ? {
              value: recordLinkMarkdown({ type: OPENFRAME_RECORD_TYPE[kind], id: item.id }, item.label),
              label: item.label,
              item,
            }
          : { value: item.id, label: item.label },
    }),
    [kind, source, label, hostRenderItems, command, input, offered],
  );
}

const NOTHING_SELECTED: ChatContextItem[] = [];

export interface RecordPickerProps extends Pick<RecordItemsOf, 'command' | 'source'> {
  /** What one of them is called ("release"). */
  noun?: string;
  initialQuery?: string;
  onPick: (record: PickedRecord) => void;
  /** Closed without a pick, with what was typed in the search. */
  onClose: (query: string) => void;
  className?: string;
}

export function RecordPicker({ command, source, noun, initialQuery, onPick, onClose, className }: RecordPickerProps) {
  const { type, label = noun ?? 'record', renderItems, pickedOf } = useRecordItems({ command, source });
  const entityType = useMemo(() => ({ type, label }), [type, label]);
  const config = useMemo<ChatContextPickerConfig>(
    () => ({ entityTypes: [entityType], maxItems: Number.POSITIVE_INFINITY, renderItems }),
    [entityType, renderItems],
  );
  return (
    <ChatContextPicker
      open
      only={entityType}
      initialQuery={initialQuery}
      config={config}
      selectedItems={NOTHING_SELECTED}
      onToggleItem={item => onPick(pickedOf(item))}
      onClose={onClose}
      className={className}
    />
  );
}
