# Limits and open work

Inkwell is a prototype. This page lists what it does not do and what is known to be wrong.

## Open bugs

| Bug | Effect | Status |
|---|---|---|
| A line larger than one stripe (1 MiB by default) can never be claimed | The calling thread loops forever in `Ring.claim` | Found by reading the code, not fixed |
| A sink that throws `IOException` stops the drainer | Callers block once their stripe fills | Not fixed |

## Not verified

- **Linux.** No run at all. Crash recovery is shown on macOS only.
- **Machine crash or power loss.** The ring is not forced to disk, so only process death is covered.
- **The kill test** ran 20 times with 8 threads. That is a small sample for a durability claim.
- **Worst-case delay.** Inkwell's p99.9 against the schedule is in milliseconds where Log4j2's is in microseconds at 1 to 16 threads. A control run shows the gap also exists with logging off, so the cause is outside the log call. It has not been found.
- **Inside a framework.** Not tested with Spring Boot or any application server.
- **Virtual threads.** Each thread that logs holds a 1 KiB buffer and a line cache. A million virtual threads would hold about 1 GiB (calculated, not measured).

## Missing features

| Feature | Notes |
|---|---|
| File rotation | `Sinks.file` appends to one file forever |
| Per-logger levels | One threshold for all loggers |
| Reconfiguration at runtime | Configuration is read once, at first use |
| JSON output | Text lines only |
| More pattern words | See the [supported list](configuration.md#pattern) |
| Markers | Accepted and ignored |
| A drop policy | Inkwell always blocks when full |
| Checksums on records | A corrupted ring file is not detected |
| A shutdown hook | You must call `stop()` yourself |
| Counters | No metrics on backlog, waits or recovered lines beyond `recoveredRecords()` |
| A release on Maven Central | Build from source |

## Behaviour to know about

- **The timestamp is when the line entered the ring.** A caller that waited for space prints the later time.
- **Timestamps follow `System.nanoTime()` from a start-up anchor.** They do not follow later corrections of the wall clock.
- **After a crash a line can appear twice.**
- **Recovered lines are ordered per thread, not across threads.**
- **Lines from different threads can be out of timestamp order** when a thread is descheduled for longer than the ordering window. Measured share: at most 0.002%.
- **An idle Inkwell is not fully idle.** The drainer wakes up to 10,000 times a second.
- **The ring takes memory up front:** stripes x stripe size, 32 MiB at the defaults on a 10-core machine.

## Planned next

1. Find the cause of the p99.9 gap to Log4j2.
2. Fix the oversized-line hang.
3. Measure against a tuned Log4j2 and against Chronicle Logger.
4. Run everything on a quiet Linux machine.
5. Measure one stripe against many, to show what stripes alone are worth.
