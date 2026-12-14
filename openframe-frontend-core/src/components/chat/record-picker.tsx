'use client';

/**
 * Picks the record a playbook asks for, after its command in the composer and in its form: the composer's own `@`
 * picker ({@link ChatContextPicker}), opened straight on one kind of record. There is no second search and no second
 * list.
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
import { extractRecordLinks, recordLinkMarkdown } from '../../chat-protocol/record-link';
import { useChatRuntime } from '../../contexts/chat-runtime-context';
import { LoadingScope } from '../ui/loading-scope';
import { ChatContextPicker } from './chat-context-picker';
import { ContextItemsList } from './context-items-list';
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

function itemOf(option: ChatPlaybookOption, type: string): ChatContextItem {
  return { type, id: extractRecordLinks(option.value)[0]?.id ?? option.value, label: option.label };
}

export interface RecordPickerProps {
  /** The command's name, without its slash. */
  command: string;
  /** Where the record comes from: a hub source id, or an OpenFrame record type. */
  source: string;
  /** The form's input that picks it; absent for the record after the command. */
  input?: string;
  /** What one of them is called ("release"). */
  noun?: string;
  /** What the server offered with its question: listed before a word is typed. */
  offered?: readonly ChatPlaybookOption[];
  selected?: readonly ChatPlaybookOption[];
  /** Several may be picked: the list stays open. */
  many?: boolean;
  /** In the flow under its field, instead of floating over the composer. */
  inline?: boolean;
  initialQuery?: string;
  onPick: (record: PickedRecord) => void;
  /** Closed without a pick, with what was typed in the search. */
  onClose: (query: string) => void;
  className?: string;
}

export function RecordPicker({
  command,
  source,
  input,
  noun,
  offered,
  selected = [],
  many = false,
  inline = false,
  initialQuery,
  onPick,
  onClose,
  className,
}: RecordPickerProps) {
  const host = useContext(RecordPickerHostContext);
  const kind = openFrameRecordKindOf(source);
  const type = kind ?? source;
  const hostRenderItems = host?.renderItems;
  const hostType = kind && host?.entityTypes.find(entity => entity.type === kind);
  const label = hostType?.label ?? (kind ? OPENFRAME_RECORD_NOUN[kind] : noun) ?? 'record';

  const entityType = useMemo(() => ({ type, label }), [type, label]);
  const config = useMemo<ChatContextPickerConfig>(
    () => ({
      entityTypes: [entityType],
      maxItems: many ? host?.maxItems : Number.POSITIVE_INFINITY,
      renderItems: args =>
        kind && hostRenderItems ? (
          hostRenderItems(args)
        ) : (
          <HubRecordItems {...args} command={command} source={source} input={input} offered={offered} />
        ),
    }),
    [entityType, many, host?.maxItems, kind, hostRenderItems, command, source, input, offered],
  );
  const selectedItems = useMemo(() => selected.map(option => itemOf(option, type)), [selected, type]);

  return (
    <ChatContextPicker
      open
      only={entityType}
      inline={inline}
      initialQuery={initialQuery}
      config={config}
      selectedItems={selectedItems}
      onToggleItem={item =>
        onPick(
          kind
            ? {
                value: recordLinkMarkdown({ type: OPENFRAME_RECORD_TYPE[kind], id: item.id }, item.label),
                label: item.label,
                item,
              }
            : { value: item.id, label: item.label },
        )
      }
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
}: ContextItemsRenderArgs & Pick<RecordPickerProps, 'command' | 'source' | 'input' | 'offered'>) {
  const { options, loading } = usePlaybookRecords({ command, source, query, ...(input ? { input } : {}) });
  const listed = query === '' && offered && offered.length > 0 ? offered : options;
  return (
    // Busy while the rows still answer the words before: Enter in the search takes none of them.
    <div aria-busy={(loading && listed === options) || undefined} className="contents">
      <LoadingScope bare active={loading && listed.length === 0}>
        <ContextItemsList
          items={listed.map(option => ({ type, id: option.value, label: option.label }))}
          selectedKeys={selectedKeys}
          onToggle={onToggle}
          atLimit={atLimit}
          emptyLabel="Nothing found"
        />
      </LoadingScope>
    </div>
  );
}
