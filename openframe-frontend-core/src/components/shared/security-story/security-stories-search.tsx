'use client';

/**
 * The stories list's search bar, as every search bar here works: it suggests the stories the typed words find from the
 * second letter on, one opens on a click or Enter, and Enter with none picked searches the list. The suggestions are the
 * list's own first results, so a misspelled name finds what the list would. A tag the list is filtered by is a chip in it.
 */

import { useState } from 'react';
import { useChatRuntime } from '../../../contexts/chat-runtime-context';
import { useDebounce } from '../../../hooks/ui/use-debounce';
import { useSelfFetch } from '../../../hooks/use-self-fetch';
import type { TagAssoc } from '../../../types/blog';
import { SECURITY_STORY_DOCUMENT_TYPE, type SecurityStoryListResponse } from '../../../types/security-story';
import { resolveContentHref } from '../../../utils/content-href';
import { executeNavigationImperative, executeNewTabNavigation } from '../../chat/utils/execute-navigation';
import { SearchInput, type SearchInputProps } from '../../ui/search-input';
import { DocSearchResultRow } from '../doc-search/doc-search-result-row';

const TYPING_PAUSE_MS = 300;
const MIN_LETTERS = 2;
const SUGGESTIONS_LIMIT = 5;

export interface SecurityStoriesSearchProps {
  /** GET endpoint of the list, which the suggestions come from too. */
  endpoint: string;
  /** Fallback detail-href prefix, as the list's cards take it. */
  basePath: string;
  /** The words the list is searched by now, and what to do with new ones ('' clears them). */
  search: string;
  onSearch: (words: string) => void;
  /** The tags the list is filtered by now: their slugs, with the names the list answered. */
  tags: readonly string[];
  tagNames: readonly TagAssoc[] | undefined;
  onTagsChange: (slugs: string[]) => void;
  /** The list is being read: a tag with no name yet draws its loading form. */
  loading?: boolean;
  className?: string;
}

export function SecurityStoriesSearch({
  endpoint,
  basePath,
  search,
  onSearch,
  tags,
  tagNames,
  onTagsChange,
  loading = false,
  className,
}: SecurityStoriesSearchProps) {
  const runtime = useChatRuntime();
  const [text, setText] = useState(search);
  // The address changed under the bar (back, a cleared filter): its words are the bar's.
  const [syncedSearch, setSyncedSearch] = useState(search);
  if (syncedSearch !== search) {
    setSyncedSearch(search);
    setText(search);
  }

  // Words the list is already searched by are answered by the list: only new ones are suggested for.
  const typed = text.trim();
  const suggesting = typed.length >= MIN_LETTERS && typed !== search;
  const words = useDebounce(typed, TYPING_PAUSE_MS);
  const found = useSelfFetch<SecurityStoryListResponse>(
    suggesting && words.length >= MIN_LETTERS
      ? `${endpoint}?${new URLSearchParams({ search: words, pageSize: String(SUGGESTIONS_LIMIT) })}`
      : null,
  );
  const stories = found.data?.data ?? [];

  const openStory: SearchInputProps['onResultSelect'] = (result, modifiers) => {
    const story = stories.find(({ id }) => id === result.id);
    if (!story) return;
    const { href, targetPlatform } = resolveContentHref(runtime?.composeContentUrl, {
      type: SECURITY_STORY_DOCUMENT_TYPE,
      slug: story.slug,
      basePath,
      url: story.url,
    });
    // A row is no link, so the browser does not open it in a new tab by itself.
    const newTab = modifiers?.metaKey || modifiers?.ctrlKey || modifiers?.shiftKey;
    (newTab ? executeNewTabNavigation : executeNavigationImperative)({ runtime, href, targetPlatform });
  };

  return (
    <SearchInput
      collapsible
      className={className}
      placeholder="Search stories"
      value={text}
      onChange={setText}
      onSubmit={value => onSearch(value.trim())}
      filterChips={tags.map(slug => {
        const name = tagNames?.find(tag => tag.slug === slug)?.name;
        // A tag the host does not know is shown as the address spells it, so it can still be removed.
        return { id: slug, label: name ?? slug, variant: 'tag' as const, loading: loading && !name };
      })}
      onFilterRemove={slug => onTagsChange(tags.filter(tag => tag !== slug))}
      results={stories.map(({ id, title }) => ({
        id,
        title,
        metadata: { sourceId: `record://${SECURITY_STORY_DOCUMENT_TYPE}/${id}` },
      }))}
      renderResult={(result, isHighlighted) => <DocSearchResultRow result={result} isHighlighted={isHighlighted} />}
      onResultSelect={openStory}
      isLoading={words !== typed || found.isLoading}
      loadingRows={SUGGESTIONS_LIMIT}
      emptyResultsText="No story found"
      showDropdown={suggesting ? undefined : false}
      minQueryLength={MIN_LETTERS}
      debounceMs={0}
    />
  );
}
