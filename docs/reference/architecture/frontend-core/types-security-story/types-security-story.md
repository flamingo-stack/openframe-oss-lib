# Types Security Story

The Types Security Story module defines the server-safe, public data contract for security-advisory content across OpenFrame surfaces. It describes story summaries and full story pages, evidence and editorial metadata, remediation playbooks, business impact, and the CVE detail pages that connect vulnerabilities to published stories.

The module is implemented in [`openframe-frontend-core/src/types/security-story.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/security-story.ts). It contains TypeScript types and constants only. It does not fetch data, validate external records, render UI, or execute remediation actions.

## Purpose And Scope

Types Security Story provides one shared shape for content that can be consumed by:

- Story listing and detail pages.
- API responses for story lists and individual stories.
- RSS, MCP, chat, and embedded story hosts.
- Backoffice editors that create or revise story data.
- CVE pages that combine public vulnerability records, exploited-flaw lists, and related stories.

The contract deliberately separates portable story data from host-specific behavior. A host supplies its own routes, presentation, and integration behavior while these types describe the content exchanged between those layers.

## Architectural Role

The module sits at the boundary between editorial content, security intelligence, and consuming applications. Its dependencies are narrow:

- `TagAssoc` from the blog types provides story tag associations.
- Demo conversation types provide the shape of Mingo remediation examples.
- `DisruptionLevel` and `FixDisruption` describe expected remediation disruption.

```mermaid
flowchart LR
    Editor["Backoffice Editor"] --> Story["Security Story Contract"]
    Intelligence["CVE And Threat Sources"] --> Cve["CVE Detail Contract"]
    Story --> Lists["Story List Surfaces"]
    Story --> Detail["Story Detail Surfaces"]
    Story --> Feed["RSS, MCP, And Embeds"]
    Cve --> CvePage["CVE Detail Page"]
    Demo["Mingo Demo Conversation Types"] --> Story
    Tags["Blog Tag Types"] --> Story
    Disruption["Fix Disruption Types"] --> Story
```

## Type Relationships

`SecurityStorySummary` is the compact, list-oriented base. `SecurityStory` extends it with the narrative, remediation, evidence, impact, and editorial fields needed for a detail page. CVE types are a related but separate model: a CVE page contains `SecurityStorySummary` entries rather than embedding full story documents.

```mermaid
flowchart TD
    Summary["Security Story Summary"] --> Story["Security Story"]
    Story --> Impact["Security Story Impact"]
    Story --> Evidence["Security Story Evidence"]
    Story --> Script["Security Story Script"]
    Story --> Software["Security Story Software"]
    Story --> Editor["Security Story Editor"]
    Story --> Change["Security Story Change"]
    Story --> CveIds["CVE Identifiers"]
    Cve["Security Story CVE"] --> Words["CVE Page Words"]
    Cve --> Listing["CVE List Entries"]
    Cve --> Record["Public CVE Record"]
    Record --> Cvss["CVSS Scores"]
    Record --> Affected["Affected Products"]
    Cve --> Summary
```

## Controlled Vocabulary

The module uses literal unions and exported arrays to keep public values consistent.

| Constant | Allowed Values | Purpose |
| --- | --- | --- |
| `SECURITY_STORY_URGENCIES` | `act_today`, `this_week`, `watch` | How soon a reader should act. |
| `SECURITY_STORY_KINDS` | `weakness`, `ransomware`, `supplier_breach`, `malicious_update`, `scam` | The primary threat category. |
| `SECURITY_STORY_POST_ROLES` | `announcement`, `independent_check`, `how_to_check`, `news` | The role of an evidence post. |
| `SECURITY_STORY_CVSS_VERSIONS` | `4.0`, `3.1`, `3.0`, `2.0` | Supported CVSS versions, newest first. |
| `SECURITY_STORY_DOCUMENT_TYPE` | `security_advisory` | Registry and routing identity for a story document. |
| `SECURITY_STORIES_PAGE_SIZE` | `12` | Default number of story cards on a list page. |
| `SECURITY_STORY_CVE_STORIES_LIMIT` | `8` | Maximum related stories shown on a CVE page. |

The arrays are declared with `as const`, so their values can be used both at runtime and as the source of compile-time union types. Consumers should use these exported values rather than duplicating strings.

## Story Summary

`SecurityStorySummary` is intended for cards, grids, filters, feeds, and related-story lists. It includes:

- Identity and navigation: `id`, `slug`, absolute `url`, `title`, optional `shortTitle`, and `subtitle`.
- Classification: `urgency` and `kind`.
- Reader guidance: `fixLine`, `forYou`, and `highlights`.
- Timing: `firstReportedAt`, `publishedAt`, and `checkedAt`.
- Software and vulnerability references: `softwareNames`, `softwareLogo`, and `cveIds`.
- Remediation preview: `disruptionLevel`.
- Attribution: `voices`, `sources`, optional `sourceCount`, `postCount`, and `linkCount`.
- Lifecycle state: `noLongerUpdated` and `withdrawn`.
- Editorial review: optional `checkers`.
- Optional compatibility fields: `threatName`, `shortTitle`, `sourceCount`, and `checkers` may be absent on older records or on hosts that do not provide the corresponding data.

A summary should be sufficient to render a meaningful list card without loading the full evidence or narrative. `coverUrl`, `softwareLogo`, and `disruptionLevel` may be `null` while content enrichment is incomplete.

### Highlights And Sources

`SecurityStoryHighlight` contains display text and one-based evidence positions in `refs`. `voices` contains distinct people who discuss the incident, limited to four in the documented contract. `sources` contains distinct people or publishers with optional avatars, limited to five. These are presentation-oriented summaries; the authoritative source details live in `evidence` on the full story.

## Full Story Model

`SecurityStory` extends the summary with the content needed to render a complete advisory.

| Area | Fields | Meaning |
| --- | --- | --- |
| Scope | `whoAffected`, `notAffected` | Who may be affected and who is explicitly outside the impact. |
| Narrative | `whatHappened`, `howToFind` | Incident explanation and the reader's discovery method. |
| Remediation | `steps`, `providerMessage`, `script`, `fixDisruption` | Human steps, provider handoff, optional Mingo playbook, and disruption details. |
| Business impact | `impact` | Money, time, data, law, note, and revenue-band figures. |
| Software | `software` | Directory identity and optional directory URL for each affected product. |
| Evidence | `evidence`, `officialEvidence` | Ordered source records and one designated official source. |
| Statistics | `stats` | Counts of distinct voices and outlets. |
| Technical detail | `itDetails` | Label/value facts suitable for a technical detail panel. |
| Editorial history | `changes`, `checkedBy` | Revision notes and the stated checking attribution. |
| Taxonomy and corrections | `tags`, `correctionNote`, `correctedAt` | Optional tags and correction disclosure. |

Nullable values distinguish “not applicable” or “not available” from an empty collection. For example, an absent `script` means no Mingo playbook is supplied, while an empty `steps` array means the story currently has no manual steps.

## Business Impact

`SecurityStoryImpact` models the “what it could cost a company like yours” section:

- `money`, `time`, `data`, and `law` represent the primary impact tiles.
- `note` adds one supporting figure below the tiles.
- `revenueBands` provides selectable company-revenue scenarios.

A `SecurityStoryFigure` always has a display `value` and `label`. Its `study` is either a `SecurityStoryStudy` containing a name and URL or `null` when the figure comes from the story itself. `SecurityStoryRevenueBand` associates a stable `key` and display `label` with one figure.

The `money` field may be `null` when the selected revenue-band figure is the intended monetary value. The `data` tile uses a smaller `{ value, label }` shape because it does not carry a study reference in this contract.

## Evidence And Editorial Attribution

`SecurityStoryEvidence` is an ordered source record. `position` is the stable one-based identifier used by highlights. Evidence can be a `post`, `official` entry, or general `link` and may include title, author, publisher, avatar, role, publication time, extracted text, and an `isSummary` flag.

The `isSummary` flag is important for transparency: it indicates that the source page could only be summarized rather than fully represented. `officialEvidence` provides a compact designated official source with a label, optional date, and URL.

`SecurityStoryEditor` represents a person who worked on the story. `editor` distinguishes the person who edited and approved the published story from fact checkers. `href` and `slug` support hosts with different author-page routing strategies. `changes` records dated editorial notes without prescribing a revision workflow.

## Remediation And Mingo Integration

`SecurityStoryStep` is intentionally compact: each step contains an `action` and the `who` responsible for it. `providerMessage` is a ready-to-send message for an IT provider and may contain the `{link}` placeholder for the host to replace with the story URL.

`SecurityStoryScript` describes an optional Mingo playbook:

- `command` is the host-built command a reader sends.
- `prompt` is the playbook prompt.
- `asksFor` describes the requested action or approval.
- `steps` reuses `DemoConversationStep` for the playbook sequence.
- `example` contains optional example text.

`SecurityStoryFixExample` provides a safe, fictional demonstration. It records the company context, requesting and approving people, elapsed minutes, result, and a complete `DemoConversationData` conversation. Its documentation explicitly prevents examples from naming real companies, people, or computers.

```mermaid
sequenceDiagram
    participant Reader
    participant Host
    participant Mingo
    participant StoryData
    Reader->>Host: Open story and read provider guidance
    Host->>StoryData: Load optional SecurityStoryScript
    Reader->>Mingo: Send command
    Mingo->>Mingo: Execute playbook steps
    Mingo-->>Reader: Return result and approval state
    Host-->>Reader: Show fix example or remediation outcome
```

## CVE Domain Model

The CVE portion supports a vulnerability page only when at least one published story cites the CVE. `SecurityStoryCve` combines five sources of information:

1. `words`: editorially prepared page copy and search metadata.
2. `listings`: exploited-flaw list entries from maintainers such as CISA or VulnCheck.
3. `stories`: related published story summaries, capped by the host using `SECURITY_STORY_CVE_STORIES_LIMIT`.
4. `record`: the public CVE record, when available.
5. `epss` and `nvd`: probabilistic exploitation and NVD analysis data, when available.

`storyCount` can exceed the number of entries in `stories` because the latter is page-limited. `inRecap` identifies stories included in the next recap when the host supports recaps.

### Exploited-Flaw Listings

`SecurityStoryCveListing` preserves list history. `status` is either `listed` or `removed`; removed entries are retained rather than deleted, with `removedAt` recording when removal was observed. CISA-specific data includes `dueDate`; ransomware applicability is represented as `true`, `false`, or `null` when the source does not say.

### Public CVE Record

`SecurityStoryCveRecord` mirrors the public record's state, publication and update times, assigner, description, CVSS scores, SSVC decision points, weaknesses, affected products, and references. A record can be `published` or `rejected`.

- `SecurityStoryCvss` preserves version, score, severity, vector, source, and whether the assigner supplied the score.
- `SecurityStoryCveSsvc` carries exploitation, automation, and technical-impact decision points.
- `SecurityStoryCveAffected` expresses affected products through version ranges and individually listed versions.
- `SecurityStoryCveReference` marks vendor advisories so consumers can prioritize them.
- `SecurityStoryCveNvd` stores NVD analysis status, modification time, NVD-owned scores, and NVD weaknesses.
- `SecurityStoryCveEpss` stores the FIRST EPSS score, percentile, and scoring date.

`SecurityStoryCveWords` is the finished editorial layer for page title, description, heading, lead, affected software, remediation, fixed versions, advisories, and checking date. It prevents presentation code from having to derive reader-facing copy from raw CVE records.

## List Response Contract

`SecurityStoryListResponse` contains:

- `data`: an array of `SecurityStorySummary` records.
- `count`: the total count represented by the query.
- Optional `urgencyCounts`: counts for the three urgency filters.
- Optional `tags`: tags recognized for the query.
- Optional `searchedFor`: normalized search words used when the requested spelling matched no story.

Consumers should treat optional response fields as capability-dependent. A missing `urgencyCounts` or `tags` does not necessarily mean there are no counts or tags; it may mean the host does not calculate or expose them.

## Data Flow And Rendering Guidance

```mermaid
flowchart TD
    Request["List Or Detail Request"] --> Response["Story Or CVE Response"]
    Response --> SummaryView["Summary Card Or Related Story"]
    Response --> DetailView["Full Story View"]
    DetailView --> Narrative["Narrative And Scope"]
    DetailView --> EvidenceView["Evidence And Highlights"]
    DetailView --> ImpactView["Business Impact"]
    DetailView --> FixView["Manual Or Mingo Remediation"]
    Response --> CveView["CVE View"]
    CveView --> ListingView["Exploited-Flaw Listings"]
    CveView --> RecordView["CVE, NVD, And EPSS Data"]
    CveView --> RelatedView["Related Story Summaries"]
```

Recommended rendering behavior:

1. Use `SecurityStorySummary` for list surfaces and avoid assuming full-story fields are present.
2. Preserve evidence positions exactly because highlights reference them by number.
3. Display source and editorial attribution only when supplied; nullable avatars should fall back to initials.
4. Treat `withdrawn` differently from `noLongerUpdated`: withdrawal indicates the story was considered wrong, while archival indicates it is no longer being updated.
5. Keep optional fields compatible with older hosts and records.
6. Do not execute a `SecurityStoryScript` merely because it exists. It is a description of a playbook and its user-facing contract; execution belongs to the host and Mingo integration.
7. For CVE pages, distinguish missing external intelligence (`record`, `nvd`, or `epss` is `null`) from an empty list of related stories.

## Compatibility And Invariants

The following invariants are encoded by the types and comments:

- Urgency has exactly three supported levels.
- A figure has a source unless it is explicitly sourced from the story itself through `study: null`.
- Evidence positions are one-based and stable within a story.
- A CVE listing is retained when removed from its source list.
- CVSS versions are ordered newest first in the exported version array.
- Story cards use a default page size of twelve; CVE-related stories use a limit of eight.
- A CVE page's related stories are summaries, not full story documents.
- Host-specific site names and routes are not embedded in this shared type contract.

## Consumer Checklist

When adding or changing a consumer, verify that it:

- Handles `null` and optional fields without converting unavailable data into misleading claims.
- Uses exported constants for filtering, document identity, and pagination defaults.
- Keeps story evidence references one-based.
- Renders correction and withdrawal states clearly.
- Separates editorial wording from raw CVE intelligence.
- Treats external URLs as data and does not invent replacement routes.
- Keeps remediation examples fictional and requires the host's approval flow for real actions.

## Source Reference

The authoritative implementation is [`security-story.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/security-story.ts) in the OpenFrame frontend core package. The module is published as part of the `@flamingo-stack/openframe-frontend-core` library.
