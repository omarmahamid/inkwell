# Limits and open work

Inkwell is a prototype. This page lists what it does not do and what is known to be wrong.

## Open bugs

None known. Two hangs listed here earlier are fixed and covered by tests:

| Was | Now |
|---|---|
| A line larger than one stripe made its caller loop forever | A line longer than half a stripe is cut to that length |
| A sink that threw `IOException` left callers blocked once their stripe filled | The error is printed once, and lines logged from then on are discarded |

## Not verified

- **Linux.** No run at all. Crash recovery is shown on macOS only.
- **Machine crash or power loss.** The ring is not forced to disk, so only process death is covered.
- **The kill test** ran 20 times with 8 threads. That is a small sample for a durability claim.
- **Worst-case delay.** Inkwell's p99.9 against the schedule is in milliseconds where Log4j2's is in microseconds at 1 to 16 threads. A control run shows the gap also exists with logging off, so the cause is outside the log call. It has not been found.
- **Inside a framework.** Run with Spring Boot 4.1.1 on embedded Tomcat only. See [Spring Boot](spring-boot.md).
- **Virtual threads.** Each thread that logs holds a 1 KiB buffer and a line cache. A million virtual threads would hold about 1 GiB (calculated, not measured).

## Missing features

| Feature | Notes |
|---|---|
| A second write attempt after a full disk | A full disk stops the output. [Designed](design/file-rotation.md), not built |
| Finished log files on another volume | A roll renames the file, and there is no copy fallback. See [Rolling files](configuration.md#rolling-files) |
| Reconfiguration at runtime | Levels change at runtime, see [Changing levels](configuration.md#changing-levels-while-the-process-runs). The ring, the sink and the pattern are read once, at first use |
| Other `logging.*` properties in Spring Boot | `inkwell-spring-boot` applies `logging.level.*` and `logging.group.*`. `logging.config` and `logging.file.*` are reported at startup and not used; `logging.pattern.*` and `logging.structured.*` are not used. See [Spring Boot](spring-boot.md) |
| Fields in text lines | In text lines, fields go through SLF4J's own event builder, which writes `key=value` in front of the message and boxes numbers. No pattern word places them. See [what is left](design/structured-output.md#what-is-left) |
| More pattern words | See the [supported list](configuration.md#pattern) |
| Markers | Accepted and ignored |
| A drop policy | Inkwell always blocks when full. [Designed](design/overload-policy.md), not built |
| Checksums on records | A corrupted ring file is not detected |
| Counters | No metrics on backlog, waits or recovered lines beyond `recoveredRecords()` |

## Behaviour to know about

- **The timestamp is when the line entered the ring.** A caller that waited for space prints the later time.
- **Timestamps follow `System.nanoTime()` from a start-up anchor.** They do not follow later corrections of the wall clock.
- **A line longer than half a stripe is cut.** That is 512 KiB at the default. The cut can fall inside a multi-byte character.
- **Lines logged after `stop()` are discarded.**
- **After a crash a line can appear twice.**
- **Recovered lines are ordered per thread, not across threads.**
- **Lines from different threads can be out of timestamp order** when a thread is descheduled for longer than the ordering window. Measured share: at most 0.002%.
- **An idle Inkwell is not fully idle.** The drainer wakes up to 10,000 times a second.
- **The ring takes memory up front:** stripes x stripe size, 32 MiB at the defaults on a 10-core machine.

## Planned next

Built in 0.2.0: [rolling files](configuration.md#rolling-files) and [JSON lines](configuration.md#json-lines).

Built on `main` for 0.3.0: [level changes at runtime](configuration.md#changing-levels-while-the-process-runs) and [`inkwell-spring-boot`](spring-boot.md).

Designed, not built, with a [design](design/index.md):

1. An overload policy: drop or bounded wait when the ring is full.

Measurement work:

1. Find the cause of the p99.9 gap to Log4j2.
2. Measure against a tuned Log4j2 and against Chronicle Logger.
3. Run everything on a quiet Linux machine.
4. Measure one stripe against many, to show what stripes alone are worth.
