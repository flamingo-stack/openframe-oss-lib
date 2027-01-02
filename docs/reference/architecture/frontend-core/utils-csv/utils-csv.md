# Utils Csv

The Utils Csv module provides the shared CSV serialization and parsing boundary for the OpenFrame frontend library. It centralizes export formatting, RFC 4180-style cell escaping, spreadsheet formula neutralization, and conversion of CSV text back into trimmed cell matrices.

The module is intentionally small and dependency-free. Its public surface consists of the `CsvColumn` row-to-column contract, the `CSV_CONTENT_TYPE` response constant, and the `csvEscape`, `csvUnescape`, `toCsv`, and `parseCsv` functions.

Source: [Utils Csv implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/csv.ts)

## Purpose and Scope

Utils Csv supports two complementary workflows:

- **Export:** Convert typed application rows into a CSV document with a header row.
- **Import:** Convert CSV text into an array of rows, where every row is an array of string cells.
- **Safety:** Neutralize spreadsheet formulas during export while preserving the original value when the module parses its own output.
- **Format handling:** Support commas, quoted cells, escaped quotes, embedded line breaks, LF line endings, and CRLF line endings.

The module does not infer domain schemas, map headers to object properties, validate column counts, or convert parsed strings into numbers, dates, or booleans. Those responsibilities remain with the caller.

## Architecture Overview

Utils Csv is a leaf utility in `openframe-frontend-core`. It has no runtime dependency on application services, storage, networking, or UI components. Callers provide row data and column definitions for export, or CSV text for parsing.

```mermaid
flowchart LR
    Caller["Frontend Caller"] --> Export["toCsv"]
    Caller --> Import["parseCsv"]
    Export --> Escape["csvEscape"]
    Escape --> CsvDocument["CSV Document"]
    CsvDocument --> Import
    Import --> CellMatrix["String Cell Matrix"]
    CsvDocument --> Unescape["csvUnescape"]
    Unescape --> OriginalValue["Original Formula-like Value"]
    Columns["CsvColumn Definitions"] --> Export
```

## Public API

### `CSV_CONTENT_TYPE`

`CSV_CONTENT_TYPE` is the content type constant for generated CSV responses:

```typescript
const CSV_CONTENT_TYPE = 'text/csv;charset=utf-8;'
```

The value includes the UTF-8 charset parameter and can be supplied to a download response or a client-side export flow.

### `CsvColumn<TRow>`

`CsvColumn` defines how one output column is represented for a row:

```typescript
interface CsvColumn<TRow> {
  header: string
  value: (row: TRow) => unknown
}
```

- `header` is the column heading. It is escaped using the same rules as a regular cell.
- `value` receives one input row and returns the value to serialize.
- The generic `TRow` lets callers retain their domain row type while defining projections into CSV columns.

Columns are ordered exactly as supplied. Rows are also emitted in their input order.

### `csvEscape(value)`

`csvEscape` converts an arbitrary value into one CSV cell.

Behavior:

1. `null` and `undefined` become an empty cell.
2. Other values are converted with `String(value)`.
3. Values beginning with `=`, `+`, `-`, or `@` are prefixed with an apostrophe unless they are plain numeric literals.
4. Cells containing a comma, double quote, LF, or CR are enclosed in double quotes.
5. Double quotes inside a quoted cell are doubled, as required by CSV escaping.

Formula neutralization protects spreadsheet users from CSV injection. For example, a value beginning with `=HYPERLINK(...)` is exported with a leading apostrophe rather than as an executable spreadsheet formula. Numeric values such as `-12.5` remain numeric-looking and are not neutralized.

The numeric-literal pattern accepts optional signs, decimal forms such as `12`, `12.`, `.5`, and scientific notation such as `1.2e-3`.

### `toCsv<TRow>(rows, columns)`

'toCsv` serializes rows into one document:

- The first line is the escaped header row.
- Each subsequent line contains one input row.
- Cells within a row are comma-separated.
- Lines are joined with LF (`\n`).
- An empty `rows` array still produces the header line.

```typescript
const columns: CsvColumn<DeviceRow>[] = [
  { header: 'Name', value: row => row.name },
  { header: 'Serial Number', value: row => row.serialNumber },
]

const csv = toCsv(devices, columns)
```

The function is generic over the row type but returns a plain string. It does not append a trailing newline.

### `csvUnescape(cell)`

`csvUnescape` reverses the formula-neutralization marker for a cell written by this module:

- Leading and trailing whitespace is removed with `trim()`.
- One leading apostrophe is removed only when it is immediately followed by `=`, `+`, `-`, or `@`.

This makes a module-generated value such as `'@example` read back as `@example` after parsing and unescaping. `parseCsv` itself does not call `csvUnescape`; callers that need round-trip restoration must apply it to parsed cells.

Because `csvUnescape` trims the input, callers should use it only when trimming is part of their import contract.

### `parseCsv(csv)`

`parseCsv` converts CSV text into `string[][]`.

The parser supports:

- Comma-separated cells.
- Double-quoted cells.
- Commas inside quoted cells.
- Doubled double quotes inside quoted cells.
- LF and CRLF row endings.
- Line breaks inside quoted cells.
- Whitespace trimming for every completed cell.

Empty input returns no rows. A final non-empty cell or partially populated row is emitted even when the input does not end in a newline.

The parser is deliberately a cell parser rather than an object mapper. A caller must decide which row is the header, how columns map to fields, whether row widths are valid, and how to handle malformed or incomplete data.

## Export Flow

The export path applies column projection, safety normalization, and CSV quoting in that order.

```mermaid
flowchart TD
    Rows["Typed Rows"] --> Project["Read Each CsvColumn Value"]
    Definitions["Ordered CsvColumn Definitions"] --> Project
    Project --> Normalize["Convert Nullish and Other Values"]
    Normalize --> Formula["Neutralize Spreadsheet Formula Prefixes"]
    Formula --> Quote["Quote Commas Quotes and Line Breaks"]
    Quote --> JoinCells["Join Cells With Commas"]
    JoinCells --> JoinRows["Join Header and Rows With LF"]
    JoinRows --> Document["CSV Document"]
```

For each row, `toCsv` evaluates every column callback exactly as part of the row projection. The header is projected from the column definitions and uses the same escaping path as row values, so headers containing commas, quotes, or line breaks remain valid CSV cells.

## Import Flow

The import path scans the input one character at a time and maintains the current row, cell, and quoted-state flag.

```mermaid
flowchart TD
    Input["CSV Text"] --> Scan["Scan Characters"]
    Scan --> Quoted{{"Inside Quoted Cell?"}}
    Quoted -->|"Yes"| QuotedRules["Collect Text or Decode Doubled Quote"]
    Quoted -->|"No"| Delimiter{{"Comma or Row Ending?"}}
    Delimiter -->|"Comma"| Cell["Trim and Append Cell"]
    Delimiter -->|"Row Ending"| Row["Trim and Append Cell, Then Append Row"]
    Delimiter -->|"Other Text"| Text["Append Character"]
    QuotedRules --> Scan
    Cell --> Scan
    Row --> Scan
    Text --> Scan
    Scan --> Result["String Cell Matrix"]
```

A quote encountered outside a quoted cell starts quoted mode. A quote encountered inside a quoted cell ends quoted mode unless the next character is another quote, in which case the pair becomes one literal double quote. Commas and row endings are structural only outside quoted mode.

## Safety Model

Spreadsheet applications may interpret cells beginning with `=`, `+`, `-`, or `@` as formulas. Utils Csv treats those prefixes as potentially unsafe during export.

The protection rule is:

```text
If a cell starts with =, +, - or @ and is not a plain numeric literal, prefix it with an apostrophe.
```

This behavior preserves ordinary signed numbers while preventing common formula-like values from being interpreted as formulas when a user opens the exported file in a spreadsheet application. The apostrophe is part of the serialized CSV cell, and `csvUnescape` can remove it during a controlled import round trip.

The safety behavior is not a substitute for domain validation. Callers should still validate imported values, restrict accepted fields, and treat CSV data as untrusted input.

## Data Contracts and Invariants

The following invariants are important when integrating the module:

- Column order is defined by the `columns` array, not by the row object's property order.
- Every exported document begins with one header row, including when there are no data rows.
- `null` and `undefined` export as empty cells.
- Every cell returned by `parseCsv` is a string.
- Parsed cells are trimmed, including cells that were quoted in the source.
- `parseCsv` returns rows as encountered and does not enforce equal row lengths.
- `parseCsv` does not remove the apostrophe added for formula neutralization.
- `csvUnescape` is explicitly required for restoring formula-like values written by this module.
- `toCsv` uses LF between rows and does not add a final newline.

## Example: Exporting and Reading Back Rows

```typescript
type DeviceRow = {
  name: string
  serialNumber: string
  notes: string
}

const columns: CsvColumn<DeviceRow>[] = [
  { header: 'Device Name', value: row => row.name },
  { header: 'Serial Number', value: row => row.serialNumber },
  { header: 'Notes', value: row => row.notes },
]

const csv = toCsv(
  [
    {
      name: 'Front Desk, West',
      serialNumber: '=HYPERLINK("https://example.invalid", "Open")',
      notes: 'Installed\nNeeds review',
    },
  ],
  columns,
)

const parsedRows = parseCsv(csv)
const restoredRows = parsedRows.map(row => row.map(csvUnescape))
```

The generated document contains quoted cells where required. The formula-like serial number is neutralized in the document and restored only when the caller explicitly applies `csvUnescape`.

## Integration Guidance

Use Utils Csv when a feature needs a consistent CSV export or import contract across the frontend library. Keep feature-specific concerns outside the utility:

- Define domain-specific `CsvColumn` arrays next to the export feature.
- Validate required headers and row widths after calling `parseCsv`.
- Convert string cells into domain types in a dedicated mapping step.
- Apply `csvUnescape` only when importing data that follows this module's neutralization convention.
- Set the response content type from `CSV_CONTENT_TYPE` for HTTP or download responses.
- Avoid treating a parsed cell matrix as trusted domain data without validation.

## Error Handling and Edge Cases

The implementation does not throw specialized CSV syntax errors. In particular, callers should account for these behaviors:

- An unterminated quoted cell remains in quoted mode until the input ends, and the accumulated text is returned as the cell content.
- Unequal row lengths are returned as-is.
- Empty lines produce a row containing one empty cell when encountered as a row ending after an empty current cell.
- Whitespace around cells is removed, including whitespace surrounding quoted content after parsing.
- A quote inside an unquoted cell starts quoted mode according to the scanner's state machine; callers requiring strict CSV validation should add a validation layer.

## Testing Considerations

Tests for consumers of Utils Csv should cover both normal and adversarial data:

- Empty, nullish, numeric, and string values.
- Commas, quotes, LF, and CRLF in values.
- Formula-like prefixes and signed numeric literals.
- Header escaping.
- Empty row collections and documents without a final newline.
- Quoted commas, doubled quotes, and embedded line breaks during parsing.
- Round trips that use `csvUnescape` after `parseCsv`.
- Unequal row widths and validation behavior owned by the caller.

## Module Boundaries

Utils Csv is a format utility, not a complete import/export feature. It deliberately leaves the following to its callers:

- File selection and download behavior.
- HTTP response creation.
- Domain object construction.
- Header recognition and schema validation.
- Authorization and access control.
- User-facing error presentation.
- Handling of duplicate, missing, or unexpected columns.

Keeping these concerns outside Utils Csv allows the same implementation to serve frontend downloads, uploads, tests, and other library integrations without coupling it to a particular screen or domain model.
