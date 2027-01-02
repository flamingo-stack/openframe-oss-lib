# Utils Demo Clock

The Utils Demo Clock module provides deterministic, human-readable timestamps for scripted product-demo conversations and example cards. It turns a string seed into a sequence of believable times of day, while keeping the result stable across server rendering, browser rendering, and repeated visits.

The module is a small utility layer in the frontend core package. It has no external service dependency and exposes one configuration interface plus two functions: one for formatting a minute offset and one for generating the timestamps for a conversation.

## Purpose And Scope

Utils Demo Clock addresses a presentation problem rather than a real-time scheduling problem. Demo content often needs timestamps that look natural, but timestamps based on the current clock can change between renders and create hydration or visual consistency problems. This module instead provides:

- Seed-based determinism: the same seed and options produce the same output.
- Conversation continuity: each later turn occurs at or after the preceding turn.
- Believable defaults: the first turn is placed between 8:00 AM and 6:00 PM, with gaps of up to three minutes.
- Locale-independent display: output always uses a 12-hour clock with an `AM` or `PM` suffix.
- Lightweight execution: generation uses local arithmetic and a small seeded pseudo-random generator.

It does not represent actual event timestamps, persist state, account for time zones, or validate business schedules.

## Architecture Overview

The module contains three layers: seed normalization, deterministic number generation, and public clock operations. The private generator supplies values to the public conversation-time function, while the formatter normalizes and renders minute values.

```mermaid
flowchart TD
    Caller["Demo caller"] --> Clock["demoClockTimes"]
    Clock --> Seeded["seededRandom"]
    Seeded --> Hash["hashSeed"]
    Clock --> Formatter["formatDemoClock"]
    Formatter --> Display["Formatted time strings"]
    Clock --> Display
```

### Component Responsibilities

| Component | Visibility | Responsibility |
|---|---|---|
| `DemoClockOptions` | Public interface | Describes the number of turns, starting-hour range, and maximum inter-turn gap. |
| `hashSeed` | Private function | Converts a string seed into an unsigned 32-bit FNV-1a hash. |
| `seededRandom` | Private function | Creates a stateful Mulberry32-style generator that returns deterministic numbers in the range `[0, 1)`. |
| `formatDemoClock` | Public function | Converts minutes of the day into a normalized `h:mm AM/PM` string. |
| `demoClockTimes` | Public function | Builds an ordered timestamp sequence from a seed and optional generation settings. |

## Public API

### `DemoClockOptions`

`DemoClockOptions` configures `demoClockTimes`:

| Property | Type | Default | Meaning |
|---|---:|---:|---|
| `count` | `number` | `2` | Number of turns to generate. Negative values produce no turns. |
| `fromHour` | `number` | `8` | Inclusive starting hour for the first turn, expressed using a 24-hour clock. |
| `toHour` | `number` | `18` | Exclusive upper boundary used to calculate the starting range. |
| `maxGapMinutes` | `number` | `3` | Maximum random gap added between consecutive turns. A zero-minute gap is allowed. |

The interface is optional-property based, so callers can override only the characteristics they need:

```typescript
const times = demoClockTimes('device-onboarding', {
  count: 4,
  fromHour: 9,
  toHour: 17,
  maxGapMinutes: 5,
});
```

### `formatDemoClock`

```typescript
formatDemoClock(minutesOfDay: number): string
```

This function formats an integer minute position as a 12-hour clock value. Its behavior is:

1. The input is floored to whole minutes.
2. The value is normalized into the range from `0` through `1439` using modulo arithmetic.
3. The 24-hour value is converted to a 12-hour value.
4. Minutes are padded to two digits.
5. The suffix is `AM` before noon and `PM` from noon onward.

Examples:

```typescript
formatDemoClock(0);       // "12:00 AM"
formatDemoClock(727);     // "12:07 PM"
formatDemoClock(1439);    // "11:59 PM"
formatDemoClock(1440);    // "12:00 AM"
formatDemoClock(-1);      // "11:59 PM"
```

The modulo normalization means that values beyond one day wrap around to the corresponding time on the next or previous day. This is useful when accumulated gaps cross midnight, although the displayed value does not include a date.

### `demoClockTimes`

```typescript
demoClockTimes(seed: string, options?: DemoClockOptions): string[]
```

The function returns one formatted time for each requested turn. The sequence is deterministic for a given seed and option set.

With defaults, the function generates two timestamps. The first timestamp is selected from the interval beginning at 8:00 AM and ending before 6:00 PM. Each following timestamp adds a random whole-minute gap from zero through three minutes.

```typescript
const times = demoClockTimes('remote-support-demo');
// Example shape: ["10:42 AM", "10:45 AM"]
```

The exact example output above is illustrative; callers should treat the seed and options as the source of truth rather than hard-code a particular time unless they have verified it in their runtime.

## Generation Flow

The generation algorithm consumes the seeded random stream in a predictable order. The first random value selects the initial minute, and each later turn consumes one additional value for its gap.

```mermaid
flowchart TD
    Start["Receive seed and options"] --> Defaults["Apply option defaults"]
    Defaults --> Random["Create seeded random generator"]
    Random --> Span["Calculate starting span"]
    Span --> First["Select first minute"]
    First --> More{{"More turns?"}}
    More -->|"Yes"| Gap["Select whole-minute gap"]
    Gap --> Advance["Advance accumulated minutes"]
    Advance --> More
    More -->|"No"| Format["Format each minute"]
    Format --> Result["Return ordered string array"]
```

### Seed Initialization

`hashSeed` starts with the FNV-1a offset basis and processes each UTF-16 code unit in the seed. Each iteration XORs the current hash with the code unit and multiplies using `Math.imul`. The final unsigned conversion keeps the state within the 32-bit range.

`seededRandom` then uses that hash as the initial state. Its returned closure owns the mutable state, so calls made during one conversation advance the same deterministic sequence without affecting other calls.

### First-Turn Selection

The starting span is calculated as:

```text
max(1, (toHour - fromHour) * 60)
```

The first minute is then calculated from `fromHour * 60` plus a whole-minute offset selected within that span. The lower bound of one minute prevents a zero-width span from eliminating the random selection entirely.

### Subsequent Turns

For every turn after the first, the algorithm adds:

```text
floor(random() * (maxGapMinutes + 1))
```

With the default maximum gap of three, this produces an integer gap from zero through three minutes. Because gaps are added to the accumulated minute value, generated turns are non-decreasing and preserve the order of the scripted conversation.

## Data Flow And State

The module does not retain state between calls. State exists only inside the generator closure created for a single invocation of `demoClockTimes`.

```mermaid
sequenceDiagram
    participant Caller as Demo caller
    participant Clock as demoClockTimes
    participant Generator as seededRandom
    participant Formatter as formatDemoClock

    Caller->>Clock: Provide seed and options
    Clock->>Generator: Initialize generator from seed
    Generator-->>Clock: Return deterministic random function
    Clock->>Generator: Request initial value
    Generator-->>Clock: Starting offset
    loop For each requested turn
        Clock->>Formatter: Format accumulated minute value
        Formatter-->>Clock: Display string
        Clock->>Generator: Request gap for next turn
        Generator-->>Clock: Gap value
    end
    Clock-->>Caller: Ordered timestamp array
```

The formatter itself is stateless. It receives a numeric minute value and returns a new string, so it can also be used independently when another demo utility already has a minute offset.

## Behavioral Guarantees

### Determinism

For the same seed and equivalent options, the sequence of random values and the resulting timestamps are the same. This makes the utility suitable for server-rendered demo cards, client hydration, snapshots, and visual regression tests.

Changing any of the following can change the result:

- The seed string.
- The turn count.
- The starting-hour range.
- The maximum gap.
- The implementation of the hashing or pseudo-random algorithm.

The output should therefore be treated as deterministic behavior of the current implementation, not as a cross-language or cryptographic random-number contract.

### Ordering

The initial time is selected once. Later times only add a whole-minute gap, so the returned array is ordered from earliest to latest within the generated conversation. Equal adjacent times are valid because a zero-minute gap is explicitly supported.

### Normalization

`formatDemoClock` wraps values at 24 hours. If a configured starting range or accumulated gaps produce a value outside the ordinary day range, the displayed clock time remains valid. The date boundary is intentionally discarded.

### Count Handling

The loop runs while the index is less than `Math.max(0, count)`. Consequently:

- A count of `0` returns an empty array.
- A negative count returns an empty array.
- A fractional count results in iterations for integer indexes below that fractional value.
- The function does not coerce or reject non-finite numeric values explicitly.

Callers should provide ordinary finite, non-negative integer counts when the output represents a known number of conversation turns.

## Integration Pattern

Utils Demo Clock is best used at the boundary where demo data is assembled. A fixture or card builder can generate the times once and pass the resulting strings to presentation components.

```typescript
const conversationTimes = demoClockTimes('acme-support-card', {
  count: 3,
  fromHour: 10,
  toHour: 16,
  maxGapMinutes: 4,
});

const turns = messages.map((message, index) => ({
  ...message,
  time: conversationTimes[index],
}));
```

This pattern keeps timestamp generation separate from rendering. It also ensures that the same seed can be reused when a demo fixture is reconstructed during server rendering or client navigation.

## Testing Considerations

Tests for consumers of Utils Demo Clock should focus on properties rather than a large set of incidental timestamp literals:

- Repeated calls with the same seed and options return equal arrays.
- Different seeds can produce different sequences.
- The default call returns two strings.
- A zero or negative count returns an empty array.
- Every result matches the `h:mm AM/PM` display shape.
- Adjacent generated times never move backward in minute space before display wrapping.
- Zero-minute gaps are accepted.
- Formatter values at midnight, noon, the end of the day, and negative or over-day inputs normalize correctly.

Snapshot tests may use a fixed seed when the exact presentation is important. Such tests should be updated deliberately if the hash or pseudo-random implementation changes, because those implementation details define the generated sequence.

## Operational And Maintenance Notes

- The generator is deterministic but not suitable for security, identifiers, sampling, or secrets.
- The displayed value has no time-zone metadata and should not be interpreted as a user-local or server-local timestamp.
- The utility does not validate that `fromHour` and `toHour` are within `0` through `24`.
- A negative `maxGapMinutes` can produce unexpected gap behavior; callers should use a non-negative value.
- The utility is intentionally presentation-oriented and should not replace an event-time or scheduling library for real operational data.

## Summary

Utils Demo Clock supplies stable clock labels for scripted frontend demonstrations. `DemoClockOptions` controls the shape of the sequence, `demoClockTimes` creates the deterministic conversation timeline, and `formatDemoClock` provides reusable 12-hour formatting with day wrapping. Its design isolates pseudo-random state to one generation call, allowing demo content to remain visually believable without sacrificing render consistency.
