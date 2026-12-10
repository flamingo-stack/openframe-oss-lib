import { describe, expect, it } from 'vitest';
import { matchesFilterSearch, searchFilterOptions } from '../filter-option-search';

/**
 * The search of a filter's option list (`meta.filter.search`): a word-prefix match on the option's label, the same in
 * the column dropdown and the filter sheet.
 */
describe('matchesFilterSearch', () => {
  it('finds a label by the start of any of its words, case ignored', () => {
    expect(matchesFilterSearch('Ticket edited', 'edi')).toBe(true);
    expect(matchesFilterSearch('Ticket edited', 'TICK')).toBe(true);
    expect(matchesFilterSearch('Ticket edited', 'Ticket edited')).toBe(true);
  });

  it('needs every word of the query to begin some word of the label', () => {
    expect(matchesFilterSearch('Ticket edited', 'tic ed')).toBe(true);
    expect(matchesFilterSearch('Ticket edited', 'ed tic')).toBe(true);
    expect(matchesFilterSearch('Ticket edited', 'tic del')).toBe(false);
  });

  it('does not find a label by the middle of a word', () => {
    expect(matchesFilterSearch('Ticket edited', 'dited')).toBe(false);
    expect(matchesFilterSearch('Ticket edited', 'cket')).toBe(false);
  });

  it('splits words on punctuation, in the label and the query alike', () => {
    expect(matchesFilterSearch('API-key created', 'key')).toBe(true);
    expect(matchesFilterSearch('Acme (no customer)', 'no cust')).toBe(true);
    expect(matchesFilterSearch('API-key created', 'api-k')).toBe(true);
  });

  it('matches everything while the query has no words', () => {
    expect(matchesFilterSearch('Ticket edited', '')).toBe(true);
    expect(matchesFilterSearch('Ticket edited', '   ')).toBe(true);
  });
});

describe('searchFilterOptions', () => {
  const OPTIONS = [
    { id: 'edited', label: 'Ticket edited' },
    { id: 'deleted', label: 'Ticket deleted' },
    { id: 'login', label: 'User logged in' },
  ];

  it('keeps the options the query finds, in their order', () => {
    expect(searchFilterOptions(OPTIONS, 'tic', []).map(option => option.id)).toEqual(['edited', 'deleted']);
  });

  it('keeps a ticked option the query does not find', () => {
    expect(searchFilterOptions(OPTIONS, 'edi', ['login']).map(option => option.id)).toEqual(['edited', 'login']);
  });

  it('keeps every option while the query is empty', () => {
    expect(searchFilterOptions(OPTIONS, '', [])).toEqual(OPTIONS);
  });
});
