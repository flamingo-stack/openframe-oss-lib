# Citations and Record Links

## Purpose

The Citations and Record Links sub-module provides stable record identity and safe rendering helpers for sources, citations, record cards, and markdown links.

## Record Identity

A record uses `record://<type>/<id>`, with the id encoded by `recordHref`. `normalizeRecordUri` and `normalizeSourceId` ensure encoded and unencoded forms become one key. Collection URIs such as `record://device` identify a source collection but do not become a record chip or card.

Links are parsed from a CommonMark and GFM syntax tree. This prevents record-looking text inside code spans, code blocks, or unrelated markdown from being treated as a link. `unlinkUnknownRecords` replaces links not offered by the server with their original label source.

## Citation Rendering

`ChatCitation` stores a source and optional UTF-16 offsets into a text part. `citationNumbers` assigns one-based numbers by reading order and source identity. `textWithCitationChips` creates ordinary fragment links and places chips outside protected markdown structures such as code, links, tables, fences, raw HTML blocks, lists, and block quotes.

```mermaid
flowchart TD
    Source["Source Part"] --> Citation["Citation Offset"]
    Citation --> Number["Reading Order Number"]
    Number --> Chip["Markdown Citation Chip"]
    Chip --> Target["Citation Detail"]
    Record["record URI"] --> Link["Record Markdown Link"]
    Link --> RecordChip["Record Chip"]
```

Citations are not duplicated into a separate message-level collection. Stored text keeps offsets and source information, while chip numbers and render-only markdown are derived each time.
