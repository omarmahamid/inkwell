# Overload policy

Status: design, nothing built yet.

## 1. The problem

When a stripe of the ring is full, the calling thread spins briefly and then parks until the drainer frees space (**checked**: `Ring.claim`, `SpaceWaiters.awaitCleanPast`). There is no other behaviour and no limit on the wait.

That is the right default: no line is lost. But it ties the application's latency to the sink. If the disk or the pipe behind standard output stalls for ten seconds, every thread that logs stalls for ten seconds, and a request-serving application stops answering.

How fast that happens (**calculated**, not measured): a stripe is 1 MiB. At 120 bytes per line it holds about 8,700 lines. A thread that logs 10,000 lines per second fills its stripe in under one second of stall.

Other backends offer a way out. Log4j2's asynchronous loggers can discard events at or below a chosen level when their queue is full, and Logback's `AsyncAppender` can discard `TRACE`, `DEBUG` and `INFO` when its queue is nearly full, or never block at all (**recalled**).

## 2. Goals

1. **Let the operator bound how long a log call can wait for space.**
2. **Let the operator choose which levels may be dropped** and which always wait.
3. **Never drop silently.** Every drop is counted, and the count is written to the log and readable from code.
4. **Zero added cost while the ring has space.**
5. **Blocking stays the default.** An application that sets nothing behaves as in 0.1.0.

## 3. Non-goals

- Dropping before the ring is full. A threshold such as "80% full" drops lines that would have fitted.
- Sampling or rate limiting of noisy loggers. That is a different feature.
- Spilling to disk when the ring is full. The mapped ring already is a file.

## 4. The idea in one paragraph

The decision is made in the one place that is already slow: the branch of `Ring.claim` that found the stripe full. Today that branch waits. With a policy set, it first asks whether this line may wait at all, and for how long. A line that may not wait, or whose wait ran out, is not written: a counter in the stripe's header goes up by one and the call returns. The drainer sees the counter move and writes one summary line in place of the dropped lines. The path taken while the stripe has space is unchanged, down to the instruction.

## 5. Architecture

```mermaid
flowchart TD
    A[log call] --> B{space in the stripe?}
    B -->|yes| C[claim, write, commit]
    B -->|no| D{level at or above keepLevel?}
    D -->|yes| E{waitMillis set?}
    D -->|no| F{policy}
    F -->|block| W[wait for space]
    F -->|drop| G[count the drop, return]
    E -->|no| W
    E -->|yes| T[wait up to waitMillis]
    T -->|space freed| C
    T -->|time is up| G
    W --> C
    G -.-> H[Drainer writes one summary line]
```

## 6. The policy

Three settings decide what a full stripe does to a call:

| Setting | Values | Default |
|---|---|---|
| `overload` | `block`, `drop` | `block` |
| `overload.keepLevel` | a level | `WARN` |
| `overload.waitMillis` | a number, or none | none |

- **`block`:** every line waits, as today. If `waitMillis` is set, the wait is limited and a line whose wait runs out is dropped, whatever its level.
- **`drop`:** a line below `keepLevel` is dropped at once. A line at or above `keepLevel` waits, limited by `waitMillis` if it is set.

The four useful combinations:

| Wanted behaviour | Settings |
|---|---|
| Never lose a line, accept any stall | nothing (0.1.0 behaviour) |
| Never stall on `INFO` and below, never lose `WARN` and `ERROR` | `overload=drop` |
| Never stall more than 50 ms, lose whatever does not fit | `overload=block`, `overload.waitMillis=50` |
| Never stall on `INFO` and below, stall at most 50 ms on the rest | `overload=drop`, `overload.waitMillis=50` |

## 7. Counting and reporting

### 7.1 The counter

Each stripe header gets one 64-bit drop counter. A caller that drops a line adds one to the counter of its own stripe with a single atomic add. Because the counter lives in the ring, it survives a crash with the mapped ring, like the lines themselves.

### 7.2 The summary line

On each cycle the drainer compares every stripe's counter with the value it last reported. When any moved, and at most once per second, it writes one line through the normal layout:

```
2026-12-07 03:15:02,118 [inkwell-drainer] WARN  inkwell - dropped 18,204 lines in the last 1.0 s because the ring was full
```

The line is written by the drainer itself, not through the ring, so it cannot be dropped and cannot wait.

### 7.3 From code

`InkwellLoggerFactory.droppedLines()` returns the total since the process started. An application can export it as a metric.

## 8. What the caller pays

- **Ring has space:** nothing new. The policy is read only inside the full branch (**design**: the benchmark of section 11 must show no change).
- **Ring full, line dropped:** the checks that found the stripe full, one comparison of the level, one atomic add. No park, no system call.
- **Ring full, line waits with a limit:** a timed park in place of an untimed one.

The level has to reach `Ring.claim`. `RecordWriter.write` already has it as an argument (**checked**), so it is passed along as one more parameter.

## 9. Order and recovery

- Order is unchanged. Dropped lines leave no gap marker in the stripe; the summary line carries the count.
- Recovery after a crash writes the lines that were committed. It also reports drops that were counted but not yet summarised, as one line at the start.

## 10. Configuration

```properties
inkwell.overload=drop
inkwell.overload.keepLevel=WARN
inkwell.overload.waitMillis=50
```

In code: `InkwellConfig.builder().overload(Overload.drop().keep(Level.WARN).waitAtMost(Duration.ofMillis(50)))`.

## 11. Hazards and how each is handled

| Hazard | Handling |
|---|---|
| An operator turns on `drop` and loses the lines that explain an incident | The summary line states how many were dropped and when. The default stays `block` |
| `ERROR` lines still stall the application during an error storm | That is what `waitMillis` is for. The documentation says so next to `keepLevel` |
| One thread fills its own stripe while 31 others are empty, and drops | Known limit of one stripe per thread. See the open question on spilling |
| The summary line itself floods the log | At most one per second |
| A timed park wakes late | The limit is a lower bound on the wait, not a deadline. To be measured |

## 12. Proving it

Tests, with a sink that can be made to block:

- With `block` and no limit, no line is lost while the sink is blocked. 0.1.0 has no such test; it is added first.
- With `drop`, lines below `keepLevel` return at once while the sink is blocked, and lines at or above it wait.
- With `waitMillis`, a call returns within the limit plus a tolerance.
- Lines written plus lines counted as dropped equals lines logged.
- The summary line appears, once per second at most, and its numbers add up.
- After a kill with the mapped ring, the next start reports the drops that were not yet summarised.

Benchmark: the three JMH benchmarks and the throughput suite, with each policy and a sink that never blocks. The goal is no difference from 0.1.0 within noise.

Latency test: a sink that stalls for 5 seconds, 64 threads logging at `INFO`. With `drop`, the 99.9th percentile of the call time must stay in microseconds through the stall.

## 13. Alternatives considered

| Alternative | Why not |
|---|---|
| Drop when the ring is 80% full | Drops lines that would have fitted, and needs a fullness check on every call |
| Overwrite the oldest lines | The drainer and the callers would both move the head. The ring has one consumer by design |
| Drop on the drainer | By then the line is already in the ring and the caller already waited |
| A marker record in the stripe for each drop | Needs space in a stripe that has none |

## 14. What is decided and what is open

Decided:

- The decision is taken only in the full branch of the claim.
- Every drop is counted in the ring and reported by the drainer.
- `block` with no limit stays the default.

Open:

- **Spilling to another stripe** before dropping or waiting. It would use the 31 idle stripes when one thread is busy. Order across stripes is by timestamp, so order within a thread would rest on the clock alone. To be decided after measuring how often a single stripe fills while the ring as a whole is not full.
- Whether the summary line should break the count down by level.
- Whether `keepLevel` should default to `WARN` or to `ERROR`.

## 15. Build order

1. The drop counter in the stripe header and `droppedLines()`.
2. `overload=drop` with `keepLevel`, and the summary line.
3. `waitMillis`.
4. The stall test and the benchmark, then the documentation.
