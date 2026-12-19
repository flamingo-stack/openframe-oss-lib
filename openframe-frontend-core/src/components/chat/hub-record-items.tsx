'use client';

import { useContext, useMemo } from 'react';
import type { ChatPlaybookOption } from '../../chat-protocol/playbook';
import { LoadingWhen } from '../ui/loading-scope';
import { ContextItemsList, ContextItemsPresenterContext } from './context-items-list';
import { type PlaybookRecordSearch, usePlaybookRecords } from './hooks/use-playbook-records';
import type { ContextItemsRenderArgs } from './types/context-item.types';

/** Which records are asked for, and for what. */
export interface RecordItemsOf extends Pick<PlaybookRecordSearch, 'command' | 'source' | 'input'> {
  /** What the server offered with its question: listed before a word is typed. */
  offered?: readonly ChatPlaybookOption[];
}

/** The hub's records of one source, in the list the host's own records are drawn in. */
export function HubRecordItems({
  type,
  query,
  selectedKeys,
  onToggle,
  atLimit,
  pageSize,
  command,
  source,
  input,
  offered,
}: ContextItemsRenderArgs & RecordItemsOf) {
  const { options, loading, hasMore, loadingMore, loadMore } = usePlaybookRecords({
    command,
    source,
    query,
    ...(input ? { input } : {}),
    ...(pageSize ? { pageSize } : {}),
  });
  // Presented by a field (not as rows): the field keeps its own rows while a search is read.
  const inField = useContext(ContextItemsPresenterContext) !== null;
  const listed = query === '' && offered && offered.length > 0 ? offered : options;
  const items = useMemo(() => listed.map(option => ({ type, id: option.value, label: option.label })), [listed, type]);
  const behind = loading && listed === options;
  return (
    // Busy while the rows still answer the words before: Enter in the search takes none of them. A field keeps its own
    // rows meanwhile, so it is handed none.
    <div aria-busy={behind || undefined} className="contents">
      <LoadingWhen loading={loading && (inField ? behind : listed.length === 0)}>
        <ContextItemsList
          items={items}
          selectedKeys={selectedKeys}
          onToggle={onToggle}
          atLimit={atLimit}
          hasMore={listed === options && hasMore}
          onLoadMore={loadMore}
          loadingMore={loadingMore}
          pageSize={pageSize}
          emptyLabel="Nothing found"
        />
      </LoadingWhen>
    </div>
  );
}
