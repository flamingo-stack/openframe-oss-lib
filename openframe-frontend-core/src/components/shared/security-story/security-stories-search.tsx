'use client';

/**
 * The stories list's search bar: the search bar every list has (`SearchInput`), where words search on Enter and the
 * tags its text matches are offered under it. A picked tag becomes a chip in the bar, removed there.
 */

import { useState } from 'react';
import { useDebounce } from '../../../hooks/ui/use-debounce';
import { useSelfFetch } from '../../../hooks/use-self-fetch';
import type { TagAssoc } from '../../../types/blog';
import { SearchInput } from '../../ui/search-input';

const TYPING_PAUSE_MS = 300;

/** A tag the host offers. */
interface StoryTag {
  slug: string;
  name: string;
}

export interface SecurityStoriesSearchProps {
  /** GET endpoint of the tags the list can be filtered by (`?search=`). */
  tagsEndpoint: string;
  /** The words the list is searched by now, and what to do with new ones ('' clears them). */
  search: string;
  onSearch: (words: string) => void;
  /** The tags the list is filtered by now: their slugs, with the names the list answered. */
  tags: readonly string[];
  tagNames: readonly TagAssoc[] | undefined;
  onTagsChange: (slugs: string[]) => void;
  /** The list is being read: a tag with no name yet draws its loading form. */
  loading?: boolean;
}

export function SecurityStoriesSearch({
  tagsEndpoint,
  search,
  onSearch,
  tags,
  tagNames,
  onTagsChange,
  loading = false,
}: SecurityStoriesSearchProps) {
  const [text, setText] = useState(search);
  // The address changed under the bar (back, a cleared filter): its words are the bar's.
  const [syncedSearch, setSyncedSearch] = useState(search);
  if (syncedSearch !== search) {
    setSyncedSearch(search);
    setText(search);
  }
  // No tag is asked for until the reader comes to the bar; the list under it closes once words were searched.
  const [visited, setVisited] = useState(false);
  const [searched, setSearched] = useState(false);
  const comeBack = () => {
    setVisited(true);
    setSearched(false);
  };

  const words = useDebounce(text.trim(), TYPING_PAUSE_MS);
  const offered = useSelfFetch<{ data: StoryTag[] }>(
    visited ? `${tagsEndpoint}?${new URLSearchParams({ search: words })}` : null,
  );
  // A tag picked from the offer is named at once, before the list has answered with its name.
  const known = [...(tagNames ?? []), ...(offered.data?.data ?? [])];

  return (
    <div onFocus={comeBack}>
      <SearchInput
        collapsible
        placeholder="Search stories or pick a tag"
        value={text}
        onChange={value => {
          setText(value);
          comeBack();
        }}
        onSubmit={value => {
          onSearch(value.trim());
          setSearched(value !== '');
        }}
        filterChips={tags.map(slug => {
          const name = known.find(tag => tag.slug === slug)?.name;
          // A tag the host does not know is shown as the address spells it, so it can still be removed.
          return { id: slug, label: name ?? slug, variant: 'tag' as const, loading: loading && !name };
        })}
        onFilterRemove={slug => onTagsChange(tags.filter(tag => tag !== slug))}
        results={(offered.data?.data ?? [])
          .filter(tag => !tags.includes(tag.slug))
          .map(tag => ({ id: tag.slug, title: tag.name, type: 'Tag' }))}
        isLoading={offered.isLoading}
        onResultSelect={tag => {
          setText(search);
          onTagsChange([...tags, tag.id]);
        }}
        emptyResultsText={text.trim() ? 'No tag by this name. Press Enter to search the stories.' : 'No more tags'}
        showDropdown={searched ? false : undefined}
        minQueryLength={0}
        debounceMs={0}
      />
    </div>
  );
}
