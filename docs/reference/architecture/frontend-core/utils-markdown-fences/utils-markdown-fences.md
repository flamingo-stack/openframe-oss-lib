# Utils Markdown Fences

The Utils Markdown Fences module provides the shared, server-safe state machine used to determine whether Markdown source is inside a CommonMark fenced-code block. Its single public component, `FenceTracker`, classifies raw source lines while preserving the delimiter character and length required to validate closing fences.

The module is intentionally independent of React and the DOM. It is shared by Markdown heading scanning and streaming Markdown block splitting, while the heading-ID utility re-exports the fence-related names to preserve the existing public utility surface.

## Purpose and Scope

Utils Markdown Fences centralizes the rules that define whether a line belongs to fenced code:

- Recognize backtick and tilde fences with three or more markers.
- Accept at most three leading spaces for a fence delimiter.
- Preserve carriage returns when processing CRLF input.
- Require a closing fence to use the opener's marker character and at least its run length.
- Reject non-space information strings on closing delimiters.
- Treat only spaces, tabs, and an optional carriage return as a CommonMark blank line.
- Classify every source line as an opener, closer, fenced content, or ordinary text.

The tracker operates on one raw line at a time. It does not parse Markdown inline syntax, render HTML, normalize line endings, or mutate the source text.

## Architecture Overview

Utils Markdown Fences is a small foundational utility in the frontend-core package. Consumers own iteration and rendering behavior; the tracker owns only fence recognition and state transitions.

```mermaid
flowchart TD
    SourceLines["Raw Markdown Lines"] --> Tracker["FenceTracker State Machine"]
    Tracker --> Roles["FenceLineRole Classification"]
    Roles --> HeadingScanner["Markdown Heading Scanner"]
    Roles --> StreamingSplitter["Streaming Markdown Block Splitter"]
    Tracker --> FenceMetadata["Open Marker and Run Length"]
    FenceMetadata --> ClosingValidation["Closing Fence Validation"]
    HeadingScanner --> HeadingOutput["Heading Candidates"]
    StreamingSplitter --> MarkdownBlocks["Streaming Markdown Blocks"]
```

### Design Boundaries

| Concern | Responsibility | Not Handled Here |
| --- | --- | --- |
| Fence recognition | Detect delimiter runs and validate open or close behavior | Full CommonMark parsing |
| State | Track the active marker character and required length | Persisting state between documents |
| Line classification | Return `open`, `close`, `inside`, or `text` | Rendering or sanitizing content |
| Whitespace | Identify CommonMark blank lines using spaces and tabs | Unicode whitespace normalization |
| Integration | Provide a shared primitive for Markdown consumers | Deciding how each consumer uses non-`text` lines |

## Core Components

### `FenceTracker`

`FenceTracker` is the public interface for the mutable fence state machine.

| Member | Type | Description |
| --- | --- | --- |
| `push` | `(line: string) => FenceLineRole` | Advances the tracker over one raw source line and classifies it. |
| `openChar` | `() => string \| null` | Returns the active marker character, either backtick, tilde, or `null`. |
| `openLength` | `() => number` | Returns the active opener length, or `0` when no fence is open. |

A tracker is created with `createFenceTracker()`. Each invocation returns an independent state machine, so separate documents or streams must use separate tracker instances.

### `FenceLineRole`

`FenceLineRole` is the classification union returned by `push`:

- `open`: the line starts a fenced-code block.
- `close`: the line closes the currently open fenced-code block.
- `inside`: the line is fenced content, including delimiter-like lines that do not satisfy the closer rules.
- `text`: the line is outside a fenced-code block and is not an opener.

Current consumers primarily distinguish `text` from the three fenced roles. The more precise union is retained so future fence-aware processing does not need to duplicate the state-machine logic.

### `isBlankLine`

`isBlankLine(line)` returns `true` only when the line contains spaces, tabs, and optionally a carriage return. It deliberately does not use JavaScript `trim()` because `trim()` recognizes Unicode whitespace that CommonMark does not treat as a blank line.

This distinction matters when deciding whether a delimiter has an empty information string. For example, a closing fence followed by a non-breaking space remains fenced content rather than closing the block.

## Fence Recognition Rules

The tracker uses one regular expression for delimiter recognition:

```typescript
const FENCE_RE = /^ {0,3}(`{3,}|~{3,})([^\n]*?)\r?$/;
```

The expression captures the delimiter run and the remaining text on the line. Its behavior is intentional:

1. **Indentation is limited to three spaces.** A delimiter preceded by four or more spaces is treated as indented code content, not a fence transition.
2. **Both marker types are supported.** Backticks and tildes are valid fence characters.
3. **The opening run must contain at least three markers.**
4. **The raw line is matched.** Leading whitespace is not removed before matching, so indented literal content cannot accidentally toggle tracker state.
5. **A final carriage return is accepted.** CRLF documents can be processed after splitting on line feed without shifting source offsets.

### Opening A Fence

When no fence is open and a delimiter matches, the tracker records:

- The first marker character as `fenceChar`.
- The delimiter run length as `fenceLength`.

The line is returned as `open`.

The opener may carry an info string, such as `js` in a JavaScript code fence. The tracker does not interpret or validate that info string because it is relevant to rendering, not to state transition.

### Closing A Fence

When a fence is already open, a delimiter-like line closes it only if all of these conditions hold:

1. The marker character matches the opener.
2. The closing run is at least as long as the opener.
3. The remaining text is a CommonMark blank line, meaning spaces, tabs, and optionally `\r` only.

If any condition fails, the line is returned as `inside` and the existing fence state is preserved.

```mermaid
flowchart TD
    Line["Receive Raw Line"] --> Match{"Matches Fence Pattern?"}
    Match -->|"No"| Active{"Fence Is Open?"}
    Active -->|"No"| Text["Return text"]
    Active -->|"Yes"| Inside["Return inside"]
    Match -->|"Yes"| Existing{"Fence Is Open?"}
    Existing -->|"No"| Open["Record Marker and Length, Return open"]
    Existing -->|"Yes"| Marker{"Same Marker and Long Enough?"}
    Marker -->|"No"| KeepInside["Return inside"]
    Marker -->|"Yes"| Info{"Remainder Is Blank?"}
    Info -->|"No"| KeepInside
    Info -->|"Yes"| Close["Clear State, Return close"]
```

## State Model

The implementation has two mutable state values:

- `fenceChar`: `null`, backtick, or tilde.
- `fenceLength`: the number of markers in the active opener.

The state transitions are deterministic and local to `push`.

```mermaid
stateDiagram-v2
    [*] --> Outside
    Outside --> Inside: Valid opener
    Outside --> Outside: Ordinary text
    Inside --> Inside: Non-closing line
    Inside --> Outside: Matching blank closer
    Outside --> [*]
    Inside --> [*]
```

The public metadata methods expose the current state without allowing callers to mutate it directly. After a valid close, `openChar()` returns `null` and `openLength()` returns `0`.

## Processing Flow

A typical consumer creates one tracker, pushes each raw line in source order, and uses the returned role to make its own decision.

```mermaid
sequenceDiagram
    participant Consumer as Markdown Consumer
    participant Tracker as FenceTracker
    Consumer->>Tracker: createFenceTracker()
    Consumer->>Tracker: push(opener line)
    Tracker-->>Consumer: open
    Consumer->>Tracker: push(content line)
    Tracker-->>Consumer: inside
    Consumer->>Tracker: push(closer line)
    Tracker-->>Consumer: close
    Consumer->>Tracker: push(prose line)
    Tracker-->>Consumer: text
```

This flow supports both batch and streaming processing. A streaming consumer can retain the tracker between chunks as long as it continues to provide complete raw lines in order.

## Consumer Integration

### Markdown Heading Scanning

The heading scanner uses fence classification to avoid interpreting Markdown heading syntax inside code blocks. A heading-looking line is eligible for heading processing only when the tracker reports `text`.

This prevents examples such as the following from producing document heading IDs:

```markdown
```text
# Not a heading
```
```

The tracker does not generate heading IDs itself. It only supplies the fence-aware boundary required by the heading scanner.

### Streaming Markdown Block Splitting

The streaming Markdown splitter uses the same tracker to keep partial output and code blocks aligned while content arrives incrementally. Shared state prevents the splitter from disagreeing with the heading scanner about whether a line is fenced.

The module was separated from the heading-ID implementation specifically to avoid importing a fence state machine from a module named for heading slugs. The heading-ID utility remains compatible by re-exporting the relevant names.

### Sanitizer-Related Fence Masking

Fence roles can also support consumers that build a length-preserving mask of fenced regions. The `open` and `close` roles identify boundaries without changing source offsets. This is important when later operations use indexes into the original Markdown string.

The tracker itself does not sanitize HTML or create the mask; it supplies the reliable fence boundaries those operations require.

## Line Ending and Whitespace Behavior

### CRLF Input

The tracker is tolerant of CRLF input when the document has been split on `\n`. The optional `\r` in the fence expression and the accepted `\r` in `isBlankLine` allow delimiter and blank lines to retain their original length.

Length preservation is significant for consumers that maintain source offsets. Removing carriage returns before tracking would make indexes refer to a different string than the one being sanitized or rendered.

### CommonMark Blank Lines

A CommonMark blank line is narrower than JavaScript's general whitespace definition. The accepted characters are:

- Space
- Horizontal tab
- Carriage return at the end of a CRLF-derived line

The following characters are intentionally not accepted as blank-line content by `isBlankLine`:

- Non-breaking space
- Vertical tab
- Form feed
- Unicode line separators
- Byte-order mark

Consequently, a delimiter with one of those characters after it does not close an active fence.

## Examples

### Backtick Fence With An Info String

```typescript
const tracker = createFenceTracker();

tracker.push('```typescript'); // 'open'
tracker.push('const answer = 42;'); // 'inside'
tracker.push('```'); // 'close'
tracker.push('Paragraph text'); // 'text'
```

### Tilde Fence

```typescript
const tracker = createFenceTracker();

tracker.push('~~~'); // 'open'
tracker.push('```'); // 'inside', wrong marker character
tracker.push('~~~'); // 'close'
```

### Short Closing Fence

```typescript
const tracker = createFenceTracker();

tracker.push('````'); // 'open'
tracker.push('```'); // 'inside', shorter than the opener
tracker.push('````'); // 'close'
```

### Closing Fence With An Info String

```typescript
const tracker = createFenceTracker();

tracker.push('```'); // 'open'
tracker.push('```javascript'); // 'inside', not a valid closer
tracker.push('```'); // 'close'
```

### Four-Space Indentation

```typescript
const tracker = createFenceTracker();

tracker.push('    ```'); // 'text'
tracker.push('    const value = 1;'); // 'text'
```

Four leading spaces prevent the line from matching the fence expression. The backticks are therefore ordinary indented-code content from the tracker's perspective.

### CRLF-Derived Lines

```typescript
const tracker = createFenceTracker();

tracker.push('```js\r'); // 'open'
tracker.push('const value = 1;\r'); // 'inside'
tracker.push('```\r'); // 'close'
tracker.push('after\r'); // 'text'
```

## Invariants And Edge Cases

- A tracker never has an active marker without a positive active length.
- A close operation clears both marker and length before returning `close`.
- A delimiter with the wrong marker character cannot close the active fence.
- A delimiter shorter than the opener cannot close the active fence.
- A delimiter with a non-blank suffix remains `inside`.
- A non-delimiter line is `inside` while a fence is active and `text` otherwise.
- A line with four or more leading spaces cannot open or close a fence through this tracker.
- Backtick and tilde fences are independent marker families.
- Each `createFenceTracker()` call creates isolated state.

## Operational Guidance

### Use Raw Lines

Pass the original line, including leading spaces and a possible trailing carriage return. Do not call `trimStart()`, `trim()`, or another normalization function before `push`.

### Preserve Tracker Lifetime

Use one tracker for one ordered Markdown document or stream. Recreating the tracker for every line loses the active fence state and causes fenced content to be classified as ordinary text.

### Do Not Reimplement Fence Logic

Consumers should use `createFenceTracker()` rather than copying the regular expression or state transitions. The shared implementation keeps the heading scanner, streaming splitter, and other fence-aware processing consistent, including tilde fences, CRLF input, and CommonMark whitespace behavior.

## Testing Considerations

Tests for consumers of Utils Markdown Fences should cover both the returned role and the exposed state metadata. High-value cases include:

- Backtick and tilde openers.
- Three-marker and longer-marker openers.
- Matching and mismatching closers.
- Short closers.
- Closing lines with info strings.
- Four-space indentation.
- CRLF-derived lines.
- Spaces and tabs after a closer.
- Unicode whitespace after a closer.
- Ordinary text before, inside, and after a fence.

Consumer tests should also verify that heading extraction and streaming block splitting produce equivalent fence boundaries for the same source input.

## Summary

Utils Markdown Fences is the canonical fence classifier for frontend Markdown processing. `FenceTracker` provides a compact, server-safe state machine that preserves raw source semantics, validates CommonMark-style delimiter rules, and gives multiple consumers a consistent answer to the question: “Is this line inside a fenced code block?”
