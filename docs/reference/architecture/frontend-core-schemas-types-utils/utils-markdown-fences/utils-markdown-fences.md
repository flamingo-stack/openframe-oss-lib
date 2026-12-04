# Utils Markdown Fences

## Overview

The Utils Markdown Fences module provides the shared, server-safe definition of fenced-code state for Markdown processing. Its central component, `FenceTracker`, classifies raw source lines as fence openers, fence closers, fence contents, or ordinary Markdown text while preserving the exact source offsets required by downstream sanitization.

The module is intentionally independent of React and the DOM. It is used by both heading-oriented Markdown analysis and streaming Markdown block splitting, so those consumers apply one consistent CommonMark fence model to backtick and tilde fences, indentation, carriage returns, and closer validation.

The implementation is defined in [`markdown-fences.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/markdown-fences.ts).

## Module Responsibilities

Utils Markdown Fences has four responsibilities:

1. Recognize CommonMark fenced-code delimiters with up to three leading spaces.
2. Track the marker character and opening run length for the current fence.
3. Classify each raw line without normalizing or changing the source text.
4. Provide CommonMark blank-line detection for fence closer validation and other Markdown range processing.

It does not parse Markdown ASTs, render HTML, sanitize markup, or interpret a fence info string as a programming language. Those concerns remain with its callers.

## Architecture Overview

`FenceTracker` is a small mutable state machine surrounded by pure constants and a shared blank-line predicate. Consumers create an independent tracker for each Markdown stream or scan, then feed it the original source one line at a time.

```mermaid
flowchart LR
    Source["Raw Markdown Lines"] --> Tracker["FenceTracker"]
    Tracker --> Classification["FenceLineRole"]
    Tracker --> State["Open Marker State"]
    Classification --> Heading["Heading Scanner"]
    Classification --> Streaming["Streaming Block Splitter"]
    State --> Sanitizer["Length-Preserving Sanitizer Mask"]
    Blank["isBlankLine"] --> Tracker
```

The source is deliberately passed in its raw, line-split form. In particular, callers must not use `trimStart()` before calling `push`, because four or more leading spaces change the meaning of backticks or tildes under CommonMark.

## Core Component

### FenceTracker

`FenceTracker` is the public interface for the state machine.

| Member | Type | Purpose |
| --- | --- | --- |
| `push(line)` | `(line: string) => FenceLineRole` | Advances the tracker across one raw line and returns its classification. |
| `openChar()` | `() => string \| null` | Returns the active marker character, either backtick, tilde, or `null`. |
| `openLength()` | `() => number` | Returns the active opening run length, or `0` when no fence is open. |

The tracker is mutable, but each instance is independent. A caller that processes multiple documents concurrently should create one tracker per document or stream.

### FenceLineRole

Each call to `push` returns one of four roles:

- `open`: the line opens a new fenced block.
- `close`: the line closes the currently open fenced block.
- `inside`: the line belongs to an open fenced block, including delimiter-like lines that do not satisfy the closer rules.
- `text`: the line is outside a fenced block and is not a delimiter.

The distinction between `open`, `close`, and `inside` allows consumers to perform specialized work. Existing consumers commonly use the simpler rule that every role other than `text` is protected Markdown content.

## Delimiter Recognition

The module uses one delimiter expression:

```typescript
const FENCE_RE = /^ {0,3}(`{3,}|~{3,})([^\n]*?)\r?$/
```

The expression captures three important facts:

- A delimiter may have zero through three leading spaces.
- The marker is either a run of at least three backticks or a run of at least three tildes.
- The remainder of the line is retained as the possible info string or closer suffix, with an optional carriage return accepted at the end.

The expression is applied to the raw line. A line with four leading spaces does not open or close a fenced block through this module; it is treated as ordinary content or, when already inside a fence, as fenced content.

### Opening Rules

When no fence is open, any recognized run of three or more backticks or tildes opens a fence. The tracker stores:

- The first character of the run as `fenceChar`.
- The full run length as `fenceLength`.

An opener may have trailing text because the captured suffix can represent a Markdown fence info string, such as `js` or `typescript`.

### Closing Rules

When a fence is open, a delimiter-like line closes it only when all of the following are true:

1. The marker character matches the opener.
2. The closing run is at least as long as the opening run.
3. The suffix contains only spaces, tabs, or an optional carriage return.

A wrong marker, a shorter run, or a non-blank suffix is classified as `inside`, not `close`. This prevents code samples that merely resemble delimiters from prematurely ending a protected region.

```mermaid
flowchart TD
    Line["Raw Source Line"] --> Match{{"Matches Fence Pattern?"}}
    Match -->|"No"| Outside{{"Fence Is Open?"}}
    Outside -->|"No"| Text["Return text"]
    Outside -->|"Yes"| Inside["Return inside"]
    Match -->|"Yes"| Active{{"Fence Is Open?"}}
    Active -->|"No"| Open["Store Marker and Length, Return open"]
    Active -->|"Yes"| Same{{"Same Marker, Long Enough, Blank Suffix?"}}
    Same -->|"Yes"| Close["Clear State, Return close"]
    Same -->|"No"| Content["Keep State, Return inside"]
```

## CommonMark Blank Lines

`isBlankLine` is the shared predicate for determining whether a line is blank in the CommonMark sense:

```typescript
export function isBlankLine(line: string): boolean {
  return BLANK_LINE_RE.test(line)
}
```

Its expression accepts spaces, tabs, and carriage returns only:

```typescript
const BLANK_LINE_RE = /^[ \t\r]*$/
```

This is intentionally narrower than JavaScript `String.prototype.trim()`. Unicode whitespace such as non-breaking space, vertical tab, form feed, line separator, paragraph separator, or byte-order mark must not turn a non-blank CommonMark line into a blank one. Using `trim()` here could close a fence too early and expose content to downstream Markdown or HTML processing.

The carriage-return allowance is important for documents split on `\n`. A CRLF blank line arrives as `"\r"`, and the tracker must recognize it without removing the character from the original source.

## State Model

The state machine has two effective states:

- **Closed**: `fenceChar` is `null` and `fenceLength` is `0`.
- **Open**: `fenceChar` identifies the active marker and `fenceLength` records the opening run.

```mermaid
stateDiagram-v2
    [*] --> Closed
    Closed --> Open: Recognized delimiter
    Open --> Open: Content or invalid closer
    Open --> Closed: Matching valid closer
    Closed --> Closed: Ordinary text
```

The active state is observable through `openChar()` and `openLength()`. These accessors are useful to consumers that build masks or need to inspect whether subsequent content remains protected.

## Processing Flow

A typical consumer splits a source document on line-feed boundaries and pushes each raw line into a fresh tracker. The returned role determines whether the line is ordinary Markdown or fenced content.

```mermaid
sequenceDiagram
    participant Consumer as "Markdown Consumer"
    participant Tracker as "FenceTracker"
    participant Matcher as "Fence Matcher"
    participant Result as "Consumer Result"
    Consumer->>Tracker: Create tracker
    Consumer->>Tracker: push raw line
    Tracker->>Matcher: Match delimiter without normalization
    Matcher-->>Tracker: Marker, suffix, or no match
    Tracker-->>Consumer: FenceLineRole
    Consumer->>Tracker: Read openChar and openLength when needed
    Consumer->>Result: Preserve or process line according to role
```

The tracker does not remove carriage returns, rewrite indentation, or allocate a normalized copy of the source. This makes it safe for consumers whose indexes refer to the original string.

## Integration With Markdown Consumers

### Heading Scanning

The heading scanner uses the tracker to avoid interpreting headings inside fenced code as real document headings. A line classified as anything other than `text` is protected from heading extraction while the fence is open.

This prevents examples such as the following from producing a false heading identifier:

````markdown
```markdown
# This Is Code
```
````

### Streaming Block Splitting

The streaming Markdown block splitter uses the same state machine while content is arriving incrementally. Sharing the implementation ensures that streamed content and complete-document scans agree about backtick and tilde fences.

The separation also prevents a streaming renderer from depending on a module whose name implies heading slug generation. Utils Markdown Fences is the neutral boundary for the shared behavior.

### Sanitization And Protected Ranges

Sanitization logic can use `open` and `close` roles to construct a length-preserving mask for fenced regions. Preserving every character, including `\r`, is essential because offsets in the mask must continue to refer to positions in the original source.

A fenced code sample containing text that resembles an HTML closer must remain inert. If CRLF handling or closer validation were incorrect, the sample could be omitted from the protected range and influence whether nearby prose is treated as live markup.

## Behavior Matrix

| Input condition | Tracker state before line | Result | State after line |
| --- | --- | --- | --- |
| Three backticks outside a fence | Closed | `open` | Open with backtick length 3 |
| Four tildes outside a fence | Closed | `open` | Open with tilde length 4 |
| Ordinary text outside a fence | Closed | `text` | Closed |
| Matching marker with equal length and blank suffix | Open | `close` | Closed |
| Matching marker shorter than opener | Open | `inside` | Open |
| Different marker character | Open | `inside` | Open |
| Matching marker followed by non-blank suffix | Open | `inside` | Open |
| Four-space-indented delimiter-like line | Closed | `text` | Closed |
| Delimiter-like line inside a fence with invalid closer rules | Open | `inside` | Open |
| CRLF delimiter line | Either | Same role as LF equivalent | Same logical state |

## Examples

### Basic Fence Lifecycle

```typescript
import { createFenceTracker } from './markdown-fences'

const tracker = createFenceTracker()

tracker.push('```typescript') // 'open'
tracker.openChar()             // '`'
tracker.openLength()           // 3
tracker.push('const answer = 42') // 'inside'
tracker.push('```')            // 'close'
tracker.push('paragraph text')  // 'text'
```

### A Shorter Closer Does Not Close

```typescript
const tracker = createFenceTracker()

tracker.push('````') // 'open'
tracker.push('```')  // 'inside'
tracker.openLength() // 4
tracker.push('````') // 'close'
```

### A Non-Blank Closer Suffix Does Not Close

```typescript
const tracker = createFenceTracker()

tracker.push('~~~')      // 'open'
tracker.push('~~~ still code') // 'inside'
tracker.push('~~~')      // 'close'
```

### CRLF Input Remains Offset-Safe

```typescript
const tracker = createFenceTracker()

tracker.push('```js\r')       // 'open'
tracker.push('const a = 1\r')  // 'inside'
tracker.push('```\r')         // 'close'
```

The carriage returns remain part of the input strings. The tracker recognizes them without normalizing the source, so a caller can continue to use original-string offsets.

## API Usage Guidance

- Create a new tracker for every independent Markdown document or stream.
- Pass raw lines to `push`; do not call `trim`, `trimStart`, or whitespace normalization first.
- Treat every role except `text` as protected fenced content unless the consumer specifically needs opener or closer distinctions.
- Use `openChar()` and `openLength()` only as observations of the current state; do not mutate or cache them as replacement state.
- Use `isBlankLine` when implementing related CommonMark range logic instead of JavaScript `trim()`.
- Keep source text length-preserving when building masks or offset maps around the tracker.

## Error And Edge-Case Considerations

The component does not throw for malformed or incomplete Markdown fences. An unmatched opener leaves the tracker open through the end of the input, which is the safe classification for consumers that must shelter code from heading extraction or HTML interpretation.

Delimiter-like content remains inside the active fence when it uses the wrong marker, is shorter than the opener, or has a non-blank suffix. This fail-closed behavior is preferable to exposing content that CommonMark still considers fenced.

The module also deliberately distinguishes Unicode whitespace from CommonMark blank-line whitespace. This detail is security-relevant for consumers that protect HTML blocks, inline-code shelters, or embedded content from interpretation.

## Testing Recommendations

Tests for consumers of Utils Markdown Fences should cover both the tracker contract and the integration behavior:

1. Backtick and tilde openers.
2. Opening runs of three, four, and more markers.
3. Matching and mismatching closer characters.
4. Shorter closers and closers with info text.
5. Zero through three leading spaces and four leading spaces.
6. LF and CRLF input.
7. Spaces and tabs as blank suffixes.
8. Non-breaking space and other Unicode whitespace as non-blank suffixes.
9. Unclosed fences at end of input.
10. Lines that contain delimiter-like text while already inside a fence.

Integration tests should verify that headings, streaming blocks, and sanitizer masks all agree for the same source fixture. In particular, CRLF fixtures should preserve offsets and keep HTML-looking text inside fenced regions.

## Design Rationale

The implementation is centralized because duplicated fence logic is likely to drift. A single tracker prevents one consumer from supporting tildes, CRLF, or closer-length rules differently from another. The public interface remains small while retaining the richer four-role classification for future fence-aware processing.

The module is server-safe by design. It has no browser globals, React dependencies, or rendering responsibilities, allowing it to run in server-side document processing, client-side streaming, and test environments alike.

## Summary

Utils Markdown Fences is the shared CommonMark fence state machine for OpenFrame Markdown processing. `createFenceTracker` provides isolated mutable state, `FenceTracker` exposes classification and active-fence metadata, and `isBlankLine` supplies the exact blank-line semantics needed for safe closer validation. Together they keep heading extraction, streaming rendering, and sanitization consistent across marker styles, indentation, Unicode whitespace, and CRLF input.
