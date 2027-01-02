# Types Demo Conversation

The Types Demo Conversation module defines the server-safe data contracts used to describe a scripted AI-agent conversation. A conversation contains an optional greeting, a request and first reply, an ordered playbook run, optional findings, a single approval point, an outcome, and optional follow-up exchanges.

The module is part of the `@flamingo-stack/openframe-frontend-core` package. It contains TypeScript type declarations and one result vocabulary; it does not render the conversation or execute a playbook. A separate conversation renderer or demo runner can consume these contracts to present the flow through the product's chat experience.

Source: [demo-conversation.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/demo-conversation.ts)

## Module Scope

The module models four related concepts:

- `DemoConversationData` is the aggregate conversation contract.
- `DemoConversationPerson` describes the person whose messages are displayed and their role in the scenario.
- `DemoConversationStep` describes one ordered agent action and whether it requires approval.
- `DemoConversationFollowUp` describes a question and answer after the main run.

The source comment describes the intended lifecycle: an agent receives one request, answers, runs its steps in order, asks a person once when a step requires consent, and states how the run ended. The types preserve that narrative without coupling it to a particular UI implementation.

## Architecture Overview

The module is a leaf-level type definition under the frontend core package. Its data is consumed by presentation and demo orchestration code rather than by a data store or network client.

```mermaid
flowchart LR
    ScenarioAuthor["Scenario Author"] --> Contract["Demo Conversation Contracts"]
    Contract --> Runner["Conversation Runner"]
    Contract --> Chat["Product Chat Presentation"]
    Contract --> Test["Demo Conversation Tests"]
    Runner --> Chat
    Runner --> Outcome["Outcome Presentation"]
```

The package publishes these declarations as part of `@flamingo-stack/openframe-frontend-core`, which the ecosystem facts identify as an npm artifact at version `0.0.108`. The module itself has no external runtime dependency and does not introduce a new transport, persistence format, or API endpoint.

## Data Model

`DemoConversationData` is the root object. Its fields are intentionally divided into four phases:

1. **Opening**: `greeting`, `request`, and `reply` establish the scenario.
2. **Execution**: `run` and `findings` describe the playbook and checks.
3. **Consent**: `approval` represents the one possible approval interaction.
4. **Closure**: `outcome`, `scheduled`, and `followUps` describe what happened next.

```mermaid
erDiagram
    DEMO_CONVERSATION_DATA ||--o| DEMO_RUN : contains
    DEMO_RUN ||--o{ DEMO_CONVERSATION_STEP : orders
    DEMO_CONVERSATION_DATA ||--o| DEMO_APPROVAL : contains
    DEMO_CONVERSATION_DATA ||--o{ DEMO_CONVERSATION_FOLLOW_UP : appends
    DEMO_APPROVAL {
        string question
        string approvedBy
        string approved
    }
    DEMO_RUN {
        string title
    }
    DEMO_CONVERSATION_STEP {
        string text
        boolean waitsForOk
    }
    DEMO_CONVERSATION_FOLLOW_UP {
        string request
        string reply
    }
```

The diagram shows relationships rather than a database schema. `DEMO_APPROVAL` is an inline object in the TypeScript contract, and `DEMO_RUN` is also an inline object; neither is exported as a separate interface.

## Core Contracts

### Demo Conversation Data

`DemoConversationData` has the following shape:

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Stable identifier for the demo conversation. |
| `greeting` | `string \| null` | No | Agent text shown before the person asks anything. |
| `request` | `string \| null` | Yes | The person's request. `null` means the agent discovered the issue itself. |
| `reply` | `string \| null` | Yes | The agent's first answer. |
| `run` | `{ title: string; steps: readonly DemoConversationStep[] } \| null` | Yes | The named playbook and its ordered steps. `null` means no steps are shown. |
| `findings` | `string \| null` | No | Results from checks, shown before approval or after the final step when no approval is needed. |
| `approval` | `{ question: string; approvedBy: string \| null; approved?: string \| null } \| null` | Yes | The optional, single approval interaction. |
| `outcome` | `string \| null` | Yes | The agent's final statement. |
| `followUps` | `readonly DemoConversationFollowUp[]` | No | Additional request-and-reply pairs after the main run. |
| `scheduled` | `boolean` | No | Indicates that an approved change remains scheduled for later. |

The contract permits `null` for narrative fields because a scenario can intentionally omit a phase. Optional fields add backwards-compatible detail when a scenario needs it. Consumers should distinguish an absent optional property from an explicit `null` when that distinction affects presentation or serialization.

### Demo Conversation Person

`DemoConversationPerson` describes a participant identity:

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `name` | `string` | Yes | Display name used to sign messages. |
| `role` | `string \| null` | No | Job role, such as an office manager. |
| `business` | `string \| null` | No | Generic business type, such as a winery; it is not the business name. |
| `avatarUrl` | `string \| null` | No | Optional avatar asset URL. |
| `staff` | `boolean` | No | Whether the person manages computers, such as an administrator or technician. |

This type is presentation metadata. It identifies how a message should appear without defining authentication, account identity, or authorization.

### Demo Conversation Step

`DemoConversationStep` is the atomic playbook action:

| Field | Type | Meaning |
| --- | --- | --- |
| `text` | `string` | Human-readable description of the action. |
| `waitsForOk` | `boolean` | Whether the agent asks for approval before performing this step. |

The `readonly DemoConversationStep[]` collection in `run.steps` communicates that step order is part of the scenario and that consumers should not mutate the source sequence while playing it.

### Demo Conversation Follow-Up

`DemoConversationFollowUp` is a post-run exchange:

| Field | Type | Meaning |
| --- | --- | --- |
| `request` | `string` | The person's later question or request. |
| `reply` | `string` | The agent's answer. |

Follow-ups are separate from the initial `request` and `reply`, allowing a renderer to present the main resolution and subsequent questions as distinct phases.

### Demo Conversation Results

The source exports `DEMO_CONVERSATION_RESULTS` and derives `DemoConversationResult` from it:

```typescript
export const DEMO_CONVERSATION_RESULTS = ['fixed', 'not_affected', 'scheduled'] as const;
export type DemoConversationResult = (typeof DEMO_CONVERSATION_RESULTS)[number];
```

The allowed result vocabulary is:

- `fixed`: the agent resolved the issue.
- `not_affected`: checks found that the scenario did not require a change.
- `scheduled`: the change or action is planned for later.

`DemoConversationData.outcome` remains a free-form `string | null` because it stores the agent's displayed final wording. The result union is appropriate for internal classification, selection, or branching logic; it should not be assumed to replace the narrative outcome.

## Conversation Flow

The data model supports a deterministic playback sequence. The approval branch is optional, and the step that waits is the point at which the participant is asked.

```mermaid
flowchart TD
    Start["Load Demo Conversation"] --> Greeting["Show Optional Greeting"]
    Greeting --> Request["Show Request or Agent Discovery"]
    Request --> Reply["Show First Reply"]
    Reply --> HasRun{{"Run Present?"}}
    HasRun -->|"No"| Findings["Show Optional Findings"]
    HasRun -->|"Yes"| Step["Play Ordered Step"]
    Step --> Waits{{"Step Waits for Approval?"}}
    Waits -->|"No"| MoreSteps{{"More Steps?"}}
    Waits -->|"Yes"| Approval["Ask Person Once"]
    Approval --> Approved{{"Approved?"}}
    Approved -->|"Yes"| MoreSteps
    Approved -->|"No"| Outcome["Show Outcome"]
    MoreSteps -->|"Yes"| Step
    MoreSteps -->|"No"| Findings
    Findings --> Outcome
    Outcome --> FollowUps{{"Follow-Ups Present?"}}
    FollowUps -->|"Yes"| FollowUp["Show Request and Reply Pairs"]
    FollowUps -->|"No"| End["Conversation Complete"]
    FollowUp --> End
```

The types do not encode an approval decision value or a step execution status. Those are runtime concerns for the runner. `approvedBy` records who approved the action when the scenario includes that information; it can be `null` when the approval has not been attributed or the scripted scenario does not name the approver.

## Component Interaction

The contracts fit into a small set of responsibilities:

```mermaid
sequenceDiagram
    participant Author as Scenario Data
    participant Runner as Demo Runner
    participant Chat as Chat Surface
    participant Person as Person
    Author->>Runner: Provide DemoConversationData
    Runner->>Chat: Render greeting, request, and reply
    loop Ordered run steps
        Runner->>Chat: Render DemoConversationStep
        alt Step waits for approval
            Runner->>Person: Present approval question
            Person-->>Runner: Scripted approval response
            Runner->>Chat: Render approval acknowledgement
        else Step does not wait
            Runner->>Chat: Continue playback
        end
    end
    Runner->>Chat: Render findings and outcome
    opt Follow-ups exist
        Runner->>Chat: Render DemoConversationFollowUp pairs
    end
```

`DemoConversationPerson` can be supplied by the surrounding scenario when the chat surface needs a named speaker. It is deliberately independent of `DemoConversationData`, so the same conversation contract can be presented with different people or identities.

## Invariants and Consumer Guidance

The interfaces are structurally permissive, so scenario authors and consumers should preserve the following semantic rules:

- Treat `id` as the scenario identity and keep it stable when the same demo is updated.
- Preserve `run.steps` order; the source describes the run as sequential.
- Treat `waitsForOk` as a playback boundary, not merely a visual flag.
- Ask for consent at most once for the scripted conversation, even if multiple steps are present.
- Display `findings` before the approval question when a waiting step exists; otherwise display it after the last step.
- Use `scheduled: true` when an approved change remains to be performed later and the final message communicates its timing.
- Do not infer that `approval` is required from the presence of a run. A run may contain no waiting step and `approval` may be `null`.
- Do not infer that `request` is always authored by a person; `null` explicitly represents agent-discovered work.
- Keep `followUps` after the main outcome rather than treating them as additional playbook steps.
- Handle omitted optional fields and explicit `null` values without assuming a non-empty string.

## Validation and Testing

The code graph identifies `openframe-frontend-core/src/components/chat/__tests__/demo-conversation.test.tsx` as a test file importing `DemoConversationData`. This indicates that the contract is exercised at the chat presentation boundary. The available graph snapshot does not report callers for the four interfaces, and its coverage is partial; that absence is not evidence that no other repository or package uses them.

The module contains no runtime validation function. If demo data comes from a serialized source, a caller should validate required fields, result values, and the relationship between `run`, `steps`, `waitsForOk`, and `approval` before playback.

## Packaging and Compatibility

The module is exported through the frontend core package:

- **Package**: `@flamingo-stack/openframe-frontend-core`
- **Published version in repository ecosystem facts**: `0.0.108`
- **Language**: TypeScript
- **Runtime behavior**: none; the module defines types and a constant tuple
- **Mutation model**: step and follow-up arrays are readonly at the contract boundary

Because the interfaces are public package symbols, changing a required field, narrowing a nullable field, or replacing the result tuple can affect downstream consumers. Additive optional fields are generally less disruptive, but consumers should still be checked before changing the public contract.

## Design Considerations

`DemoConversationStep` currently declares `text` and `waitsForOk` directly. The code graph records an informational finding that this shape re-types the element structure of `SecurityStoryScript.steps` instead of deriving it. This is not a runtime defect, but it is a maintenance consideration: if the two models are intended to remain equivalent, future changes should either keep them synchronized deliberately or introduce a shared source type. Any such change should account for the public package surface and its downstream consumers.

The module's separation of data from drawing is intentional. A renderer can decide how to animate, stream, style, or localize each message while the scenario remains a compact, server-safe description. Conversely, the type definitions do not promise execution, authorization, network delivery, persistence, or a particular chat component hierarchy.

## Summary

Types Demo Conversation provides the stable vocabulary for scripted AI-agent demos in the frontend core package. `DemoConversationData` composes optional narrative phases, ordered steps, one approval point, an outcome, and follow-ups. The supporting person, step, and follow-up interfaces keep presentation metadata and playback units explicit, while the result tuple supplies a narrow classification vocabulary for fixed, unaffected, and scheduled scenarios.
