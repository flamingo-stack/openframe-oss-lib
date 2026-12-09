# Utils Demo Clock

The Utils Demo Clock module provides deterministic, human-readable timestamps for scripted conversations, product demonstrations, and example cards. It converts a caller-provided seed into a repeatable sequence of plausible times, allowing server-rendered and browser-rendered content to display the same conversation timeline without storing timestamps.

The module is part of the frontend utility surface in `openframe-frontend-core`, published as part of `@flamingo-stack/openframe-frontend-core`. Its implementation is contained in `openframe-frontend-core/src/utils/demo-clock.ts` and exposes one configuration interface and two functions.

## Purpose and Scope

A scripted conversation often needs timestamps that look realistic without representing real events. Utils Demo Clock addresses that need by:

- Deriving a pseudorandom generator state from a string seed.
- Selecting the first timestamp within a caller-defined hour range.
- Advancing later turns by short, non-negative gaps.
- Formatting minutes of the day using a 12-hour clock with an AM or PM suffix.
- Producing identical output for identical inputs, regardless of render environment or visit.

The module does not read the system clock, persist state, access a locale, or create dates. It is therefore suitable for deterministic UI content and predictable tests, but it should not be used for event timestamps, scheduling, elapsed-time measurement, or security-sensitive randomness.

## Architecture Overview

Utils Demo Clock is a small, self-contained pipeline. The public sequence function coordinates seed hashing, seeded random-number generation, range selection, turn progression, and display formatting.

```mermaid
flowchart TD
    Caller["UI component or scripted card"] --> DemoClockTimes["demoClockTimes(seed, options)"]
    DemoClockTimes --> SeededRandom["seededRandom(seed)"]
    SeededRandom --> HashSeed["hashSeed(seed)"]
    DemoClockTimes --> FirstTurn["Select first turn in hour range"]
    DemoClockTimes --> GapLoop["Add a bounded gap for later turns"]
    FirstTurn --> Formatter["formatDemoClock(minutesOfDay)"]
    GapLoop --> Formatter
    Formatter --> Output["Array of formatted timestamps"]
```

### Component Responsibilities

| Component | Responsibility | Visibility |
| --- | --- | --- |
| `DemoClockOptions` | Describes optional count, hour bounds, and maximum gap settings. | Public type |
| `hashSeed` | Computes a 32-bit FNV-1a hash from the seed string. | Internal helper |
| `seededRandom` | Creates a Mulberry32-style generator returning values in the interval `[0, 1)`. | Internal helper |
| `formatDemoClock` | Converts a minutes-of-day value into a string such as `2:47 PM`. | Public function |
| `demoClockTimes` | Generates the ordered timestamp sequence for a seeded conversation. | Public function |

## Public API

### `DemoClockOptions`

`DemoClockOptions` is an optional configuration object accepted by `demoClockTimes`.

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `count` | `number` | `2` | Number of turn timestamps to produce. Negative values produce an empty array. Fractional values are effectively rounded up by the loop condition, so callers should provide integers. |
| `fromHour` | `number` | `8` | Inclusive starting hour for the first turn, expressed in 24-hour time. |
| `toHour` | `number` | `18` | Exclusive upper hour boundary for the first-turn selection. |
| `maxGapMinutes` | `number` | `3` | Maximum gap added between later turns. A generated gap can be zero. |

The interface does not enforce runtime validation. Consumers should provide finite, sensible values, especially for hour and gap settings.

### `formatDemoClock(minutesOfDay)`

Formats a numeric minute value as a 12-hour time string.

```typescript
formatDemoClock(0);       // "12:00 AM"
formatDemoClock(12 * 60); // "12:00 PM"
formatDemoClock(14 * 60 + 7); // "2:07 PM"
formatDemoClock(1440);    // "12:00 AM"
```

The function applies these transformations:

1. Floors fractional input to whole minutes.
2. Wraps the value into the inclusive range from `0` through `1439` using modulo arithmetic.
3. Converts the 24-hour value to a 12-hour value.
4. Pads the minute component to two digits.
5. Appends `AM` for hours before noon and `PM` otherwise.

Because the value is normalized modulo one day, values outside the normal day range wrap across midnight. Negative values also normalize correctly.

### `demoClockTimes(seed, options)`

Generates timestamp strings in conversation order.

```typescript
const times = demoClockTimes('device-install-demo', {
  count: 3,
  fromHour: 9,
  toHour: 17,
  maxGapMinutes: 4,
});

// The exact values are deterministic for this seed and configuration.
// Example shape: ["10:23 AM", "10:25 AM", "10:29 AM"]
```

The function returns a new array on each call. The values are deterministic for the same seed and options, but changing any option that affects generation can change the result.

## Generation Algorithm

The generation process has two deterministic stages: initialization and progression.

### Seed Initialization

`hashSeed` initializes its state to the FNV-1a offset basis and processes each UTF-16 code unit in the seed. Each character is XORed into the state, followed by a 32-bit multiplication using `Math.imul`. The unsigned result becomes the initial state for the random generator.

`seededRandom` then applies a Mulberry32-style state transition on every invocation. Each invocation returns a floating-point value from `0` inclusive to `1` exclusive. No platform random source or clock value participates in the result.

```mermaid
flowchart LR
    Seed["String seed"] --> Fnv["FNV-1a 32-bit hash"]
    Fnv --> State["Unsigned generator state"]
    State --> Transition["Mulberry32 state transition"]
    Transition --> RandomValue["Random value in [0, 1)"]
```

### First-Turn Selection

The first timestamp is selected using the configured hour interval:

```text
span = max(1, (toHour - fromHour) * 60)
minutes = fromHour * 60 + floor(random() * span)
```

The `toHour` boundary is exclusive when the interval is valid. For example, the default range from `8` to `18` selects a first turn from `8:00 AM` through `5:59 PM` before formatting.

When `toHour` is less than or equal to `fromHour`, the span is clamped to one minute. The starting minute still uses `fromHour * 60`, which means unusual ranges are accepted rather than rejected.

### Later-Turn Progression

For every turn after the first, the function adds a random integer gap:

```text
gap = floor(random() * (maxGapMinutes + 1))
minutes = minutes + gap
```

With the default maximum gap of three minutes, possible gaps are zero, one, two, or three minutes. A zero gap represents an immediate response within the same minute. Since gaps are never negative for normal non-negative `maxGapMinutes` values, timestamps remain non-decreasing in generation order.

```mermaid
flowchart TD
    Start["Initialize first-turn minutes"] --> HasTurn["More turns remaining?"]
    HasTurn -->|"No"| Return["Return formatted timestamp array"]
    HasTurn -->|"Yes"| NextGap["Generate integer gap"]
    NextGap --> AddGap["Add gap to current minutes"]
    AddGap --> Format["Format current minutes"]
    Format --> HasTurn
```

## Data Flow and Determinism

The seed is the only input used to derive pseudorandom values. Options determine how those values are interpreted, not the underlying random sequence itself.

```mermaid
sequenceDiagram
    participant Consumer
    participant Clock as Utils Demo Clock
    participant Generator as Seeded Generator
    participant Formatter
    Consumer->>Clock: Provide seed and options
    Clock->>Generator: Initialize from seed hash
    Generator-->>Clock: First random value
    Clock->>Formatter: Format first turn
    loop For each later turn
        Clock->>Generator: Request gap random value
        Generator-->>Clock: Gap value
        Clock->>Formatter: Format advanced turn
    end
    Clock-->>Consumer: Ordered timestamp strings
```

For a fixed seed and fixed options, the output is stable across:

- Server-side rendering and browser rendering.
- Repeated page visits.
- Repeated calls within the same process.
- JavaScript runtimes that preserve the specified integer and string operations.

The random generator is created inside `demoClockTimes`, so separate calls do not share mutable generator state. This prevents one component's call from changing another component's output.

## Boundary Behavior

### Count Handling

The loop runs while `i < Math.max(0, count)`. Consequently:

- `count: 0` returns an empty array.
- A negative count returns an empty array.
- The default count is two.
- Fractional counts can result in a ceiling-like number of iterations. For predictable API usage, pass a non-negative integer.

### Hour Handling

`fromHour` and `toHour` are used as numeric values without clamping to `0` through `23`. Standard usage should therefore provide valid 24-hour clock bounds. The first timestamp can be outside the usual day if callers deliberately provide unusual values; `formatDemoClock` then wraps the result to a day.

### Gap Handling

For a normal non-negative integer `maxGapMinutes`, every gap is an integer from zero through the configured maximum. Negative or non-finite gap values are not validated by the module and may produce surprising results. Callers that accept external configuration should validate the option before calling the function.

### Midnight Wraparound

Conversation minutes are allowed to exceed one day as later gaps accumulate. Formatting wraps each value independently, so a sequence can cross midnight while retaining the correct order in its underlying minute values.

## Usage Guidance

Use Utils Demo Clock when a UI needs stable example metadata, such as:

- Message timestamps in a product walkthrough.
- Times displayed on a static example card.
- Repeatable fixtures for visual regression tests.
- Server-rendered marketing content that must match client hydration.

Avoid using it for:

- Audit records or user activity history.
- Notifications that must reflect actual delivery time.
- Calendar appointments or timezone-aware scheduling.
- Security tokens, randomized identifiers, or fairness-sensitive selection.
- Measuring elapsed time or ordering real events.

A practical integration pattern is to derive the seed from stable content identity, such as a demo slug or conversation identifier. Do not derive it from array position alone if cards can be reordered, because reordering would change which card receives each timeline.

## Testing Considerations

Tests should emphasize invariants rather than asserting arbitrary example timestamps unless the exact sequence is part of the intended contract.

Recommended checks include:

1. The same seed and options return deeply equal arrays.
2. Different seeds can produce different sequences without requiring every seed to differ.
3. The default call returns two formatted values.
4. Every result matches the `h:mm AM` or `h:mm PM` display shape.
5. Later underlying times never decrease when non-negative gaps are configured.
6. `formatDemoClock` handles midnight, noon, fractional minutes, negative values, and values larger than one day.
7. A zero maximum gap permits repeated display times.
8. A negative count returns no values.

Example invariant-oriented test setup:

```typescript
const options = {
  count: 5,
  fromHour: 8,
  toHour: 18,
  maxGapMinutes: 3,
};

const first = demoClockTimes('stable-demo', options);
const second = demoClockTimes('stable-demo', options);

expect(first).toEqual(second);
expect(first).toHaveLength(5);
expect(first.every((value) => /^(1[0-2]|[1-9]):[0-5][0-9] (AM|PM)$/.test(value))).toBe(true);
```

## Performance and State

The implementation is linear in the requested number of turns and linear in the seed length during initialization. It allocates the result array and one generator closure per call. It does not maintain module-level mutable state, perform I/O, or require asynchronous execution.

For typical demo conversations, the cost is negligible. Very large counts should still be avoided because the function creates one formatted string per turn and performs one pseudorandom step for each later turn.

## Maintenance Notes

The observable contract is concentrated in three areas:

- Seed hashing must remain stable if existing demo content is expected to keep its timestamps.
- The random transition and call order determine the exact sequence for each seed.
- Formatting rules define the string representation consumed by UI components.

Changing the hash algorithm, generator algorithm, random-call order, default options, or formatting convention can alter previously rendered demo timestamps. Such changes should be treated as a presentation compatibility change and covered with snapshot or fixture review where stable visual output matters.

The module intentionally has no dependency on the browser clock or timezone APIs. Preserve that property when extending it so server and browser output remain consistent.
