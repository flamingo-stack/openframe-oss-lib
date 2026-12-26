'use client';

import type { MouseEvent as ReactMouseEvent, ReactNode } from 'react';
import { cn } from '../../utils/cn';
import { LoadingRegion } from '../loading/loading-region';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { LoadingItems } from './loading-scope';
import type { SearchResult } from './search-input';

/** A result row's frame, read by the rows and by their loading state. */
const SEARCH_RESULT_ROW_CLASS =
  'flex min-h-10 items-center border-b border-ods-border px-[var(--spacing-system-sf)] last:border-b-0';

const defaultRenderResult = (result: SearchResult, isHighlighted: boolean) => (
  <div className="flex w-full min-w-0 items-center gap-[var(--spacing-system-sf)]">
    {result.icon && <span className="flex-shrink-0 text-ods-text-secondary [&_svg]:size-4">{result.icon}</span>}
    <div className="min-w-0 flex-1">
      <div
        className={cn('truncate text-h6', isHighlighted ? 'text-ods-accent' : 'text-ods-text-primary')}
        title={result.title}
      >
        {result.title}
      </div>
      {result.description && (
        <div className="mt-0.5 truncate text-ods-text-secondary text-h6" title={result.description}>
          {result.description}
        </div>
      )}
    </div>
    {result.type && <span className="flex-shrink-0 uppercase text-ods-text-muted text-h6">{result.type}</span>}
  </div>
);

/** The id of a row of the list `listId` names: the field points `aria-activedescendant` at the highlighted one. */
export const searchResultRowId = (listId: string, index: number) => `${listId}-${index}`;

interface SearchInputResultsProps {
  /** The list's id: the field that owns it names it in `aria-controls`. */
  listId: string;
  results: SearchResult[];
  /** The results by group label, when the host groups them. */
  groups: Map<string, SearchResult[]> | null;
  isLoading: boolean;
  loadingRows: number;
  emptyText: string;
  highlightedIndex: number;
  onHighlight: (index: number) => void;
  onPick: (result: SearchResult, e: ReactMouseEvent) => void;
  renderResult?: (result: SearchResult, isHighlighted: boolean) => ReactNode;
}

/** What `SearchInput` lists under itself: the results, grouped or not, their loading rows, or that there are none. */
export function SearchInputResults({
  listId,
  results,
  groups,
  isLoading,
  loadingRows,
  emptyText,
  highlightedIndex,
  onHighlight,
  onPick,
  renderResult = defaultRenderResult,
}: SearchInputResultsProps) {
  if (isLoading) {
    // The results while they are read: the dropdown's own rows, a title bar each.
    return (
      <LoadingRegion label="Loading results">
        <LoadingItems count={loadingRows}>
          {() => (
            <div className={SEARCH_RESULT_ROW_CLASS} aria-hidden data-loading-item>
              <TextLineSkeleton type="h6" className="w-2/3" />
            </div>
          )}
        </LoadingItems>
      </LoadingRegion>
    );
  }

  if (results.length === 0)
    return (
      <div className="px-[var(--spacing-system-mf)] py-[var(--spacing-system-sf)] text-ods-text-secondary text-h6">
        {emptyText}
      </div>
    );

  const renderRow = (result: SearchResult, index: number) => {
    const isHighlighted = index === highlightedIndex;
    return (
      <div
        key={result.id}
        id={searchResultRowId(listId, index)}
        data-loading-item
        role="option"
        aria-selected={isHighlighted}
        className={cn(
          SEARCH_RESULT_ROW_CLASS,
          'cursor-pointer transition-colors',
          isHighlighted && 'bg-ods-bg-hover',
          !isHighlighted && 'hover:bg-ods-bg-hover',
        )}
        onClick={e => onPick(result, e)}
        onMouseEnter={() => onHighlight(index)}
      >
        {renderResult(result, isHighlighted)}
      </div>
    );
  };

  if (groups) {
    let globalIndex = 0;
    return Array.from(groups.entries()).map(([groupLabel, groupResults]) => (
      <div key={groupLabel}>
        <div className="bg-ods-bg px-[var(--spacing-system-mf)] py-[var(--spacing-system-xsf)] font-semibold uppercase text-ods-text-secondary text-h6">
          {groupLabel}
        </div>
        {groupResults.map(result => {
          const idx = globalIndex++;
          return renderRow(result, idx);
        })}
      </div>
    ));
  }

  return results.map((result, index) => renderRow(result, index));
}
