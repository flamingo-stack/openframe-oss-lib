export { RecordSearchBar, type RecordSearchBarProps } from './record-search-bar';
export {
  RecordSearchResultRow,
  type RecordSearchResultRowProps,
  type RecordSearchResultRowEntry,
} from './record-search-result-row';
export { formatRelativePath } from './format-relative-path';

// Hook + supporting helpers — moved from hub `hooks/use-docs.ts` so
// embedders can mount the search bar directly without re-implementing
// the debounced fetch + result navigation logic.
export { useRecordSearch, type UseRecordSearchConfig } from './use-record-search';
export { resolveSearchResultAction, type SearchResultAction } from './resolve-search-result-action';
export { mapRecordSearchResults } from './map-record-search-results';
export type { RecordSearchResult } from '../../../chat-protocol/record-search';
