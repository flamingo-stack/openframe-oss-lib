import { describe, expect, it } from 'vitest';
import { csvUnescape, parseCsv, toCsv } from '../csv';

describe('parseCsv', () => {
  it('splits rows and cells, trimming each cell', () => {
    expect(parseCsv('a, b ,c\n1,2,3')).toEqual([
      ['a', 'b', 'c'],
      ['1', '2', '3'],
    ]);
  });
  it('keeps commas, doubled quotes and newlines inside a quoted cell', () => {
    expect(parseCsv('name,note\n"Ruiz, Ana","said ""hi""\nthen left"')).toEqual([
      ['name', 'note'],
      ['Ruiz, Ana', 'said "hi"\nthen left'],
    ]);
  });
  it('reads CRLF line ends', () => {
    expect(parseCsv('a,b\r\n1,2\r\n')).toEqual([
      ['a', 'b'],
      ['1', '2'],
    ]);
  });
  it('keeps an empty cell, and reads empty text as no rows', () => {
    expect(parseCsv('a,,c')).toEqual([['a', '', 'c']]);
    expect(parseCsv('')).toEqual([]);
  });
});

describe('a file toCsv wrote reads back to its values', () => {
  it('round-trips quotes, commas and formula-like cells', () => {
    const rows = [{ name: 'Ruiz, Ana', phone: '+1 (305) 555-0100', note: '=SUM(A1)', quote: 'said "hi"' }];
    const cols = (['name', 'phone', 'note', 'quote'] as const).map(k => ({
      header: k,
      value: (r: (typeof rows)[number]) => r[k],
    }));
    const [header, ...body] = parseCsv(toCsv(rows, cols));
    expect(header).toEqual(['name', 'phone', 'note', 'quote']);
    expect(body[0].map(csvUnescape)).toEqual(['Ruiz, Ana', '+1 (305) 555-0100', '=SUM(A1)', 'said "hi"']);
  });
  it('keeps an apostrophe that was not added by the writer', () => {
    expect(csvUnescape("'tis")).toBe("'tis");
  });
});
