# Commands And Prompts

The Commands And Prompts sub-module defines portable wire validation and deterministic text contracts for slash commands, record discussions, and post-approval continuation.

## Contracts

`WireCommandOverride` accepts only bounded `entityIdFilter` and `retrievalQueryOverride` fields. It deliberately excludes client-supplied prompt addenda. `CommandOverride` is the broader server-built dispatch result and may include retrieval scope, entity lookup, browse scope, and presentation hints.

`CommandArgument` distinguishes `words`, quoted `find`, and `display` forms. `formatSingularLookupInvocation` and `readCommandArgument` share the quoting convention, with backslashes escaped before quotes.

`buildDiscussPrompt` uses a usable title or `this item`; transports without structured entity filtering can append the type and ID. `buildAutoContinuationDirective` emits a shared hidden prefix and forces a tool-free prose turn after approval, branching for ticket creation, closure, or ordinary update.

```mermaid
flowchart TD
    action["Chat Action"] --> parse["Parse and Validate"]
    parse --> discuss["Discuss Prompt"]
    parse --> wire["Wire Override"]
    wire --> retrieval["Privacy-Filtered Retrieval"]
    action --> approval["Approved Write"]
    approval --> directive["Tool-Free Continuation Directive"]
```

## Security Properties

Table IDs, record IDs, and retrieval queries are length- and character-bounded. Titles collapse control characters. Trusted server values, not arbitrary wire prompt text, construct the Discuss addendum. Exact-row retrieval still applies the table privacy filter.

## Related Generated Reference

See [Commands And Prompts Reference](../../commands_and_prompts.md).
