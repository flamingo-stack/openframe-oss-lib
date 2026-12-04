/**
 * CSV, written and read: ONE module for every export and import in the lib and the hub (`toCsv`, `parseCsv`).
 *
 * Beyond RFC-4180 quoting, cells are FORMULA-NEUTRALIZED: a spreadsheet treats a
 * leading `=`, `+`, `-` or `@` as a formula, so an exported value like
 * `=HYPERLINK("http://evil","click")` executes on open (CSV injection). A cell
 * that starts with one of those AND is not a plain numeric literal gets a leading
 * apostrophe, which Excel/Sheets strip on display.
 */

export const CSV_CONTENT_TYPE = 'text/csv;charset=utf-8;';

const NUMERIC_LITERAL = /^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/;
const FORMULA_PREFIX = /^[=+\-@]/;

/** Quote + neutralize a single cell. */
export function csvEscape(value: unknown): string {
  if (value === null || value === undefined) return '';
  let cell = String(value);
  if (FORMULA_PREFIX.test(cell) && !NUMERIC_LITERAL.test(cell)) cell = `'${cell}`;
  if (cell.includes(',') || cell.includes('"') || cell.includes('\n') || cell.includes('\r')) {
    return `"${cell.replace(/"/g, '""')}"`;
  }
  return cell;
}

export interface CsvColumn<TRow> {
  /** Header text (escaped like any other cell). */
  header: string;
  /** Cell value for a row. */
  value: (row: TRow) => unknown;
}

/** Serialize rows to a CSV document (header + `\n`-joined rows). */
export function toCsv<TRow>(rows: readonly TRow[], columns: readonly CsvColumn<TRow>[]): string {
  const header = columns.map(c => csvEscape(c.header)).join(',');
  const body = rows.map(row => columns.map(c => csvEscape(c.value(row))).join(','));
  return [header, ...body].join('\n');
}

/**
 * A cell as it was before `csvEscape` neutralized it: the leading apostrophe added before `=`, `+`, `-` or `@` is
 * removed, so a file this module wrote reads back to the values it was written from.
 */
export function csvUnescape(cell: string): string {
  return cell.trim().replace(/^'(?=[=+\-@])/, '');
}

/**
 * CSV text to rows of cells (RFC 4180): quoted cells may hold commas, doubled quotes and line breaks; CRLF and LF line
 * ends; each cell trimmed. Empty text is no rows.
 */
export function parseCsv(csv: string): string[][] {
  const rows: string[][] = [];
  let row: string[] = [];
  let cell = '';
  let quoted = false;
  for (let i = 0; i < csv.length; i++) {
    const ch = csv[i];
    if (quoted) {
      if (ch === '"' && csv[i + 1] === '"') {
        cell += '"';
        i++;
      } else if (ch === '"') quoted = false;
      else cell += ch;
    } else if (ch === '"') quoted = true;
    else if (ch === ',') {
      row.push(cell.trim());
      cell = '';
    } else if (ch === '\n' || (ch === '\r' && csv[i + 1] === '\n')) {
      row.push(cell.trim());
      cell = '';
      if (ch === '\r') i++;
      rows.push(row);
      row = [];
    } else cell += ch;
  }
  if (cell || row.length > 0) {
    row.push(cell.trim());
    rows.push(row);
  }
  return rows;
}
