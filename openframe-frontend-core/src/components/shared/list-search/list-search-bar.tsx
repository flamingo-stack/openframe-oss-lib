'use client';

/**
 * THE search bar of a list whose search is applied (roadmap, releases, tickets, security stories): what is typed is the
 * visitor's until Enter applies it, emptying the field takes the search off at once, and a search applied elsewhere (Back,
 * a cleared filter) shows in the field. The filters a list is narrowed by can stand in it as chips.
 *
 * With `suggest` it also offers the list's own first results while a visitor types, as the docs' search bar
 * (`RecordSearchBar`) offers its: the same field and rows, from the second letter on, nothing on focus, and a click or Enter
 * opens the one picked. They come from the list's own endpoint, so a suggestion is always something the list would find.
 */

import { useState } from 'react';
import { useChatRuntime } from '../../../contexts/chat-runtime-context';
import { useDebounce } from '../../../hooks/ui/use-debounce';
import { useSelfFetch } from '../../../hooks/use-self-fetch';
import { isModifierClick } from '../../chat/utils/chat-nav-resolution';
import { executeNavigationImperative, executeNewTabNavigation } from '../../chat/utils/execute-navigation';
import { SearchInput, type SearchInputProps } from '../../ui/search-input';
import { RecordSearchResultRow } from '../record-search/record-search-result-row';

const TYPING_PAUSE_MS = 300;
const MIN_LETTERS = 2;
const SUGGESTIONS_LIMIT = 5;

/** A record offered under the field. */
export interface ListSuggestion {
  /** Its `record://<type>/<id>` address, which names it and gives its row the type's icon. */
  sourceId: string;
  title: string;
  /** Where the list's own card of it leads (`resolveContentHref`). */
  href: string;
  targetPlatform?: string | null;
}

export interface ListSuggest<T> {
  /** The list's endpoint, asked for the words typed: at most `limit` records. */
  urlOf: (words: string, limit: number) => string;
  /** The records of its answer. */
  itemsOf: (answer: T) => ListSuggestion[];
  /** What the field says when there is none. */
  emptyText: string;
}

export interface ListSearchBarProps<T> extends Pick<
  SearchInputProps,
  'placeholder' | 'filterChips' | 'onFilterRemove' | 'collapsible' | 'className'
> {
  /** The words the list is searched by now, and what to do with new ones ('' takes the search off). */
  search: string;
  onSearch: (words: string) => void;
  suggest?: ListSuggest<T>;
}

export function ListSearchBar<T = unknown>({ search, onSearch, suggest, ...field }: ListSearchBarProps<T>) {
  const runtime = useChatRuntime();
  const [text, setText] = useState(search);
  // The search changed under the field: its words are the field's. Adjusted while rendering, so no frame shows the old.
  const [syncedSearch, setSyncedSearch] = useState(search);
  if (syncedSearch !== search) {
    setSyncedSearch(search);
    setText(search);
  }

  // Words the list is already searched by are answered by the list: only new ones are suggested for.
  const typed = text.trim();
  const suggesting = !!suggest && typed.length >= MIN_LETTERS && typed !== search;
  const words = useDebounce(typed, TYPING_PAUSE_MS);
  const found = useSelfFetch<T>(
    suggesting && words.length >= MIN_LETTERS ? suggest.urlOf(words, SUGGESTIONS_LIMIT) : null,
  );
  const suggestions = suggest && found.data ? suggest.itemsOf(found.data) : [];

  const open: SearchInputProps['onResultSelect'] = (result, modifiers) => {
    const picked = suggestions.find(({ sourceId }) => sourceId === result.id);
    if (!picked) return;
    const target = { runtime, href: picked.href, targetPlatform: picked.targetPlatform ?? null };
    // A row is no link, so the browser does not open it in a new tab by itself. Enter brings no modifiers.
    (isModifierClick({ button: 0, ...modifiers }) ? executeNewTabNavigation : executeNavigationImperative)(target);
  };

  return (
    <SearchInput
      {...field}
      value={text}
      onChange={setText}
      onSubmit={value => onSearch(value.trim())}
      results={suggestions.map(({ sourceId, title }) => ({ id: sourceId, title, metadata: { sourceId } }))}
      renderResult={(result, isHighlighted) => <RecordSearchResultRow result={result} isHighlighted={isHighlighted} />}
      onResultSelect={open}
      isLoading={words !== typed || found.isLoading}
      loadingRows={SUGGESTIONS_LIMIT}
      emptyResultsText={suggest?.emptyText}
      showDropdown={suggesting ? undefined : false}
      minQueryLength={MIN_LETTERS}
      debounceMs={0}
    />
  );
}
