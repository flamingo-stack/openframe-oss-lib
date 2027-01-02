# Commands And Prompts

Commands And Prompts is the shared chat utility module in `openframe-frontend-core`. It defines the portable contracts and deterministic text builders used when chat surfaces interpret slash-command arguments, discuss a specific record, or continue a conversation after a ticket action is approved.

The module contains six documented core component types:

- `CommandOverride` and `WireCommandOverride`, which model server-side command dispatch and the restricted request-body form.
- `CommandArgument`, which represents the normalized meaning of text written after a command.
- `BuildDiscussPromptOptions` and `DiscussPromptRef`, which describe the inputs for an inline-record discussion prompt.
- `BuildAutoContinuationOptions`, which describes the context needed to build a post-approval continuation directive.

The same files also export the parsing, validation, formatting, and directive-building functions that operate on these types.

## Module Location And Scope

Commands And Prompts is located under the chat utility layer of `openframe-frontend-core`:

```text
openframe-frontend-core
└── src/components/chat/utils/commands_and_prompts
    ├── slash-dispatch-utils.ts
    ├── command-argument.ts
    ├── discuss-ref-prompt.ts
    └── auto-continuation-directive.ts
```

The implementation deliberately keeps transport-neutral behavior in the library while leaving server-specific slash-command parsing and deployment-specific command unions to the host application. It is therefore a contract and formatting layer, not a complete command dispatcher.

## Responsibilities

Commands And Prompts has four closely related responsibilities:

1. **Validate command override data at the wire boundary.** Only an entity identifier filter and a retrieval-query override can be accepted from a client request.
2. **Normalize command arguments.** The utility distinguishes ordinary full-text words, quoted singular lookups, and the explicit `display` action.
3. **Compose record discussion prompts.** A common prompt is used by multiple chat transports, with an optional type-and-id reference for transports that lack structured entity filtering.
4. **Coordinate post-approval continuation.** A hidden, server-recognized directive instructs the model to ask follow-up questions or acknowledge a ticket change without invoking another tool.

The module does not own the server parser, the retrieval implementation, the ticket tool protocol, or the rendering of hidden messages. Those responsibilities remain with the consuming host and chat surfaces.

## Architecture Overview

```mermaid
flowchart LR
    ChatSurface["Chat Surface"] --> ArgumentUtils["Command Argument Utilities"]
    ChatSurface --> DiscussUtils["Discuss Prompt Utilities"]
    ChatSurface --> ContinuationUtils["Auto Continuation Utilities"]
    ArgumentUtils --> SlashUtils["Slash Dispatch Utilities"]
    DiscussUtils --> SlashUtils
    SlashUtils --> WireBoundary["Wire Validation Boundary"]
    WireBoundary --> ChatRoute["Chat Route"]
    ChatRoute --> Retrieval["Retrieval Layer"]
    ContinuationUtils --> RawQueryRoute["Raw Query Route Decision"]
    RawQueryRoute --> Model["Language Model Turn"]
```

### Boundary Between Library And Host

`slash-dispatch-utils.ts` documents an intentional split. The host owns the full server-side parser and dispatcher because those pieces depend on host-only configuration such as slash-command definitions, document-source configuration, administrative types, and retrieval-table configuration. Commands And Prompts contributes the portable wire contract, validators, text helpers, and server-built result type.

The library keeps `CommandOverride.presentation` as `string`. A host can narrow that property to its own presentation union without forcing the library to depend on host-specific types.

## Command Override Contracts

### `WireCommandOverride`

`WireCommandOverride` is the client-supplied subset allowed in a chat request body:

- `entityIdFilter`, containing a `tableId` and a primary-key `id`.
- `retrievalQueryOverride`, containing a replacement retrieval query.

It intentionally excludes `systemPromptAddendum`. Accepting prompt prose directly from the wire would create a prompt-injection and policy-bypass vector. Server-side prompt addenda must be synthesized from trusted values after validation and record resolution.

### `CommandOverride`

`CommandOverride` is the broader dispatch result passed to chat context construction. It can carry:

- `retrievalScope`, a list of permitted retrieval scopes.
- `systemPromptAddendum`, produced by trusted server logic.
- `retrievalQueryOverride`, for replacing the normal search query.
- `entityLookup`, for a singular lookup against a named table and match fields.
- `entityIdFilter`, for retrieving one row by table and primary key.
- `browseScope`, for bare slash commands that list recent rows rather than performing full-text search.
- `presentation`, a host-defined presentation hint.

The retrieval precedence described by the contract is important: an exact `entityIdFilter` has higher precedence than `entityLookup` and a retrieval-query override. The retrieval layer must still apply the table's privacy `searchFilter`.

```mermaid
flowchart TD
    Request["Chat Request"] --> Parse["parseWireCommandOverride"]
    Parse --> Valid{{"Valid field present?"}}
    Valid -->|"No"| Reject["Return null"]
    Valid -->|"Yes"| Override["Validated WireCommandOverride"]
    Override --> Trusted["Server resolves trusted row values"]
    Trusted --> Addendum["buildDiscussAddendum"]
    Addendum --> Context["CommandOverride in Chat Context"]
    Override --> Context
```

### Wire Validation Rules

`parseWireCommandOverride` is intentionally conservative:

- The root value must be a non-null object.
- `tableId` must be non-empty, no longer than 60 characters, and match `^[a-z][a-z0-9-]*$`.
- An entity `id` must be non-empty, no longer than 200 characters, and match `^[A-Za-z0-9._:/-]+$`.
- A retrieval query must be a non-empty string no longer than 2,000 characters.
- Invalid fields are discarded independently. If no valid field remains, the function returns `null`.
- Unknown fields are ignored.

This behavior lets a request containing one valid override field remain usable while preventing malformed fields from entering retrieval or prompt construction.

### Supporting Helpers

`extractEntityIdFilter` narrows a broader `CommandOverride` to a validated-looking `{ tableId, id }` pair. It returns `null` when the override is absent, either value is empty, or an optional expected table does not match. The helper is useful at route boundaries that need to ensure a command targets a particular retrieval table.

`sanitizeTitleForChat` converts carriage returns, line feeds, and tabs to single spaces and trims the result. It protects visible prompts from titles that would otherwise create misleading line breaks or carry formatting artifacts from imported records.

`formatSingularLookupInvocation` creates a pasteable invocation in the form `/command "value"`. It sanitizes the title, escapes backslashes before double quotes, and omits the quoted value when it is empty. Escaping backslashes first is required so a trailing backslash cannot change how the closing quote is interpreted.

`buildDiscussAddendum` is server-only prompt text generated from a trusted table and record id. It instructs the model to focus on one record, obey privacy-filter outcomes, open with the record link and id tag, show the record card first, and surface every non-empty retrieved field without inventing absent values. Long ids are shortened only in the visible id tag; the actual lookup id remains intact in the instruction.

## Command Argument Interpretation

`command-argument.ts` defines the normalized argument model:

```typescript
interface CommandArgument {
  query: string;
  form: 'words' | 'find' | 'display';
}
```

The forms have distinct meanings:

| Form | Example | Meaning |
| --- | --- | --- |
| `words` | `/blogs incident response` | Full-text search using the words after the command. |
| `find` | `/blogs "incident response"` | Singular lookup for one value. |
| `display` | `/blogs display "incident response"` | Show one record in its stored form. |

`readCommandArgument` first trims the input, recognizes `display` only when the command advertises that action, and then removes one outer quoted form for a singular lookup. The returned `query` never includes the command form itself. `shownArgument` exposes the explicit `display <value>` portion when a caller needs to inspect it separately.

`writeCommandArgument` is the inverse presentation helper. It writes the selected form consistently, delegating quoted forms to `formatSingularLookupInvocation` so parsing and writing share the same escaping convention. Empty find and display values remain explicit as `""` rather than being silently changed to a different form.

```mermaid
flowchart TD
    Typed["Typed Argument"] --> DisplayCheck["Command supports display?"]
    DisplayCheck -->|"Yes"| DisplayParse["Read display value"]
    DisplayCheck -->|"No"| TextParse["Use complete text"]
    DisplayParse --> QuoteCheck["Outer quoted value?"]
    TextParse --> QuoteCheck
    QuoteCheck -->|"Yes"| FindForm["form = find"]
    QuoteCheck -->|"No"| WordsForm["form = words"]
    FindForm --> Normalized["CommandArgument"]
    WordsForm --> Normalized
    DisplayParse --> DisplayForm["form = display"]
    DisplayForm --> Normalized
```

### Quoting Convention

The outer double-quote pair is a command form, not part of the searched value. Internal double quotes are escaped when the command is written. This makes a generated command safe to paste back into the chat parser and keeps the parser and writer aligned around singular lookup behavior.

## Discuss Prompts For Inline Records

`DiscussPromptRef` represents a record reference with a document `type`, primary-key `id`, and optional display `title`. `buildDiscussPrompt` produces the shared user-visible text:

- With a usable title: `Tell me more about <title>`.
- Without a usable title: `Tell me more about this item`.
- With `includeReference: true` and a non-empty id: append `(<type> <id>)`.

A title equal to the id is treated as unusable. This prevents synthetic references from producing prompts such as `Tell me more about 86ad3qvv5`. Titles are sanitized before insertion into the prompt.

The optional reference exists because transports have different retrieval capabilities:

- **SSE or guide transport:** sends a structured `entityIdFilter`, so the prompt can remain natural and omit the reference.
- **Mingo or NATS transport:** lacks entity-id-filtered retrieval for these content types, so the type and id are included in the prompt to identify the exact row textually.

The prose is intentionally shared even though the transport payload differs. If structured filtering becomes available to the second transport, callers can remove `includeReference` without changing the user experience.

```mermaid
sequenceDiagram
    participant Card as Inline Entity Card
    participant Prompt as Prompt Builder
    participant SSE as SSE Guide
    participant Mingo as Mingo NATS
    participant Agent as Chat Backend
    Card->>Prompt: Build prompt from type, id, and title
    Prompt-->>SSE: Natural prompt
    SSE->>Agent: Prompt plus entityIdFilter
    Prompt-->>Mingo: Prompt plus optional type and id
    Mingo->>Agent: Text prompt with reference
    Agent-->>Card: Discussion response
```

## Post-Approval Auto-Continuation

`auto-continuation-directive.ts` defines the cross-process constant `AUTO_CONTINUATION_DIRECTIVE_PREFIX` and the builder `buildAutoContinuationDirective`. The client emits the resulting text as a hidden synthetic user message after a successful approval. The server route matches the exact prefix on the raw query, before rewriting, and disables tools for that turn.

This is a coordination contract, not ordinary user-facing prompt composition. Both client continuation logic and server route selection must import the same prefix. Changing the literal in only one process would cause the server to route the hidden message as a normal request and could allow the model to repeat the approved tool call.

### Directive Branches

| Tool and state | Generated behavior |
| --- | --- |
| `create_ticket` | Ask two to four short, issue-specific diagnostic questions, then later propose an update containing a clean question-and-answer digest. No tool call is allowed in the directive turn. |
| `update_ticket` with status `CLOSED` | Ask one short, kind resolution question and later propose an update with a `[Resolution]` content addendum. |
| Any other update path | Acknowledge the change in one short sentence and ask about anything else needing attention. No tool call is allowed. |

A ticket id is included as a human-readable reference when provided. The close branch compares the status case-insensitively by uppercasing it, while tool names are compared by exact string value. `toolName` remains a general `string` so host deployments can pass sharper tool-name types without coupling this library to a particular union.

```mermaid
flowchart TD
    Approval["Successful Approval"] --> BuildDirective["buildAutoContinuationDirective"]
    BuildDirective --> Prefix["Hidden message with shared prefix"]
    Prefix --> RawRoute["Server checks raw query"]
    RawRoute --> ToolOff["Disable tools"]
    ToolOff --> Branch{{"Approved operation?"}}
    Branch -->|"create_ticket"| Questions["Ask diagnostic questions"]
    Branch -->|"Closed update_ticket"| Resolution["Ask resolution question"]
    Branch -->|"Other update"| Acknowledge["Acknowledge and ask if needed"]
    Questions --> FollowUp["Later update ticket with Q&A"]
    Resolution --> FollowUp
    Acknowledge --> EndTurn["Complete prose-only turn"]
```

## End-To-End Interaction

The following flow shows how the module's contracts cooperate during a typical inline-record discussion followed by an approved ticket action:

```mermaid
flowchart LR
    User["User"] --> Slash["Slash or Card Action"]
    Slash --> ParseArgs["readCommandArgument"]
    ParseArgs --> BuildPrompt["buildDiscussPrompt"]
    BuildPrompt --> Transport{{"Transport"}}
    Transport -->|"Structured filter"| Wire["parseWireCommandOverride"]
    Transport -->|"Text reference"| AgentPrompt["Prompt with type and id"]
    Wire --> SecureAddendum["buildDiscussAddendum"]
    SecureAddendum --> Retrieve["Privacy-filtered retrieval"]
    AgentPrompt --> Retrieve
    Retrieve --> Response["Chat response"]
    Response --> Approval["User approves ticket action"]
    Approval --> Directive["buildAutoContinuationDirective"]
    Directive --> Prose["Tool-free follow-up turn"]
```

## Security And Correctness Properties

- **Prompt addendum isolation:** `systemPromptAddendum` cannot be supplied by the client wire type or accepted by the wire parser.
- **Identifier validation:** table ids and record ids are bounded and character-restricted before they become retrieval inputs.
- **Privacy preservation:** exact-row discussion still relies on the retrieval table's privacy filter; an id match does not bypass that filter.
- **Text safety:** imported titles are normalized, and generated singular lookup commands escape backslashes before quotes.
- **Transport consistency:** all inline-card transports use the same discussion prompt builder.
- **Directive safety:** the shared prefix and tool-free instruction prevent an approval continuation from duplicating the approved write operation.
- **No invented record content:** the discuss addendum explicitly requires the model to report only fields present in the retrieved record.

## Testing And Maintenance Guidance

When changing this module, test the contract boundaries rather than only the happy path:

1. Pass primitives, arrays, null, and empty objects to `parseWireCommandOverride`.
2. Test boundary lengths and invalid characters for table ids, record ids, and retrieval queries.
3. Verify that one invalid override field does not invalidate a separate valid field.
4. Round-trip command arguments containing spaces, quotes, backslashes, empty values, and `display` actions.
5. Verify title sanitization for carriage returns, line feeds, tabs, empty titles, and titles equal to the record id.
6. Confirm that `includeReference` changes only the prompt text and does not alter the record identity.
7. Exercise all continuation branches, including a closed update with and without a ticket id.
8. Keep the auto-continuation prefix synchronized between client and server route logic.
9. Preserve the distinction between client-wire data and server-trusted prompt text.

## Source Files

The implementation documented here is in the following verified repository files:

- [`slash-dispatch-utils.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/slash-dispatch-utils.ts)
- [`command-argument.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/command-argument.ts)
- [`discuss-ref-prompt.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/discuss-ref-prompt.ts)
- [`auto-continuation-directive.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/auto-continuation-directive.ts)

Commands And Prompts is part of the frontend library published as `@flamingo-stack/openframe-frontend-core`. No links to neighboring generated module documents are included because their documentation files were not provided or verified in this run.
