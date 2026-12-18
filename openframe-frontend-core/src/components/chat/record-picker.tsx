'use client';

/**
 * Picks the record a playbook's command takes, after it in the composer: the items level of the composer's own `@`
 * picker, in its popover, for one kind of record. A playbook's form asks for one in a field
 * (`RecordField`); both list the same records, through {@link useRecordItems}.
 *
 * An OpenFrame record (`device`, `organization`) is listed by the host, through the `renderItems` its `@` picker uses
 * ({@link RecordPickerHostContext}), so its name never goes to the hub. Anything else is the hub's content, read by
 * `usePlaybookRecords` and drawn in the same list.
 */

import { createContext, useCallback, useContext, useMemo, useRef } from 'react';
import {
  OPENFRAME_RECORD_NOUN,
  OPENFRAME_RECORD_TYPE,
  openFrameRecordKindOf,
} from '../../chat-protocol/openframe-record-types';
import { recordLinkMarkdown } from '../../chat-protocol/record-link';
import { useChatRuntime } from '../../contexts/chat-runtime-context';
import { usePickerKeyboard } from './chat-context-picker-keyboard';
import { ContextItemsSearch, useItemsSearch } from './context-items-search';
import { ContextPickerPopover } from './context-picker-popover';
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

const NOTHING_SELECTED: Set<string> = new Set();
const NOT_OPENED_BY_MENTION = () => false;
const NO_LEVEL_BEHIND = () => false;

export interface RecordPickerProps extends Pick<RecordItemsOf, 'command' | 'source'> {
  /** What one of them is called ("release"). */
  noun?: string;
  initialQuery?: string;
  onPick: (record: PickedRecord) => void;
  /** Closed without a pick, with what was typed in the search. */
  onClose: (query: string) => void;
  className?: string;
}

/**
 * The items search of one kind of record, in the `@` picker's popover, with no level behind it. Enter in its search takes
 * the first item, or closes with the words when none matches.
 */
export function RecordPicker({ command, source, noun, initialQuery, onPick, onClose, className }: RecordPickerProps) {
  const { type, label = noun ?? 'record', renderItems, pickedOf } = useRecordItems({ command, source });
  const entityType = useMemo(() => ({ type, label }), [type, label]);
  const rootRef = useRef<HTMLDivElement>(null);
  const search = useItemsSearch(initialQuery);
  const { current } = search;
  const close = useCallback(() => onClose(current()), [onClose, current]);
  const { onKeyDown } = usePickerKeyboard({
    rootRef,
    open: true,
    view: 'items',
    selfFocusing: true,
    openedByMention: NOT_OPENED_BY_MENTION,
    goBack: NO_LEVEL_BEHIND,
    onClose: close,
  });
  const takeFirstItem = () => {
    // Its list is still on its way: the rows shown answer other words.
    if (search.query.trim() !== search.debounced || rootRef.current?.querySelector('[aria-busy="true"]')) return;
    const first = rootRef.current?.querySelector<HTMLElement>('[role="option"]:not(:disabled)');
    if (first) first.click();
    else close();
  };
  return (
    <ContextPickerPopover
      label={`Choose: ${label}`}
      rootRef={rootRef}
      onClose={close}
      onKeyDown={onKeyDown}
      className={className}
    >
      <ContextItemsSearch
        type={entityType}
        search={search}
        renderItems={renderItems}
        selectedKeys={NOTHING_SELECTED}
        onToggle={item => onPick(pickedOf(item))}
        atLimit={false}
        onEnter={takeFirstItem}
      />
    </ContextPickerPopover>
  );
}
