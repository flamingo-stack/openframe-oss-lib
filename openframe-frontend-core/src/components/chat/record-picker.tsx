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
import type { ChatPlaybookOption } from '../../chat-protocol/playbook';
import { recordLinkMarkdown } from '../../chat-protocol/record-link';
import { useChatRuntime } from '../../contexts/chat-runtime-context';
import { LoadingScope } from '../ui/loading-scope';
import { ChatContextPicker } from './chat-context-picker';
import { ContextItemsFieldContext, ContextItemsList } from './context-items-list';
import { usePlaybookRecords } from './hooks/use-playbook-records';
import type {
  ChatContextItem,
  ChatContextPickerConfig,
  ContextItemsRenderArgs,
  PickedRecord,
} from './types/context-item.types';

/** The host's `@` picker, for the pickers outside the composer; null where the host has none. */
export const RecordPickerHostContext = createContext<ChatContextPickerConfig | null>(null);

/** Whether records of this source can be listed here. Where they cannot, the name is typed. */
export function useCanPickRecords(source: string | undefined): boolean {
  const host = useContext(RecordPickerHostContext);
  const runtime = useChatRuntime();
  if (!source) return false;
  return openFrameRecordKindOf(source) ? host !== null : runtime !== null;
}

/** Which records are asked for, and for what. */
export interface RecordItemsOf {
  /** The command's name, without its slash. */
  command: string;
  /** Where the record comes from: a hub source id, or an OpenFrame record type. */
  source: string;
  /** The form's input that picks it; absent for the record after the command. */
  input?: string;
  /** What the server offered with its question: listed before a word is typed. */
  offered?: readonly ChatPlaybookOption[];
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

/** The hub's records of one source, in the list the host's own records are drawn in. */
function HubRecordItems({
  type,
  query,
  selectedKeys,
  onToggle,
  atLimit,
  command,
  source,
  input,
  offered,
}: ContextItemsRenderArgs & RecordItemsOf) {
  const { options, loading } = usePlaybookRecords({ command, source, query, ...(input ? { input } : {}) });
  const inField = useContext(ContextItemsFieldContext) !== null;
  const listed = query === '' && offered && offered.length > 0 ? offered : options;
  const items = useMemo(() => listed.map(option => ({ type, id: option.value, label: option.label })), [listed, type]);
  const behind = loading && listed === options;
  return (
    // Busy while the rows still answer the words before: Enter in the search takes none of them. A field keeps its own
    // rows meanwhile, so it is handed none.
    <div aria-busy={behind || undefined} className="contents">
      <LoadingScope bare active={loading && (inField ? behind : listed.length === 0)}>
        <ContextItemsList
          items={items}
          selectedKeys={selectedKeys}
          onToggle={onToggle}
          atLimit={atLimit}
          emptyLabel="Nothing found"
        />
      </LoadingScope>
    </div>
  );
}
