# Benchmark method

A logging benchmark is easy to get wrong. A backend that drops lines looks fast. A backend that is given less work looks fast. This page is the list of things done so that the numbers mean what they say.

## The rules

1. **One backend per JVM.** SLF4J picks the backend from the classpath, so each run has exactly one provider on it.
2. **The same call for everyone.** `logger.info("order {} placed by {}", sequence, tag)` through `org.slf4j.Logger`, with two MDC keys and the pattern `%d{ISO8601} [%thread] %-5level %logger %X - %msg%n`.
3. **The same output for everyone.** `bench/check-text.sh` proves that all backends write byte-identical lines apart from the timestamp.
4. **Nothing may drop.** Every backend is configured to block when it is full.
5. **Every run is checked.** A run that fails the check is reported as failed and kept out of the medians.
6. **Competitors alternate.** Rounds interleave the backends, so a busy minute on the machine hits all of them.
7. **Median and range, not a best run.**

## The correctness check

`bench/src/bench/LineChecker.java` reads everything the backend wrote. A run passes only if:

- every line parses and has a well-formed timestamp,
- the number of lines on the sink equals the number of calls made,
- every thread's sequence numbers arrive in order, with no gap and no duplicate.

The check is itself checked. `bench/src/bench/GateControl.java` feeds it a missing line, a swapped pair, a duplicate, a garbled line and a zeroed timestamp. Each one must fail.

This check found real bugs during the work, in Inkwell and in the harness. One example: a completely full stripe made Inkwell write a stale line and then hang. The fix is the free slot described in [Claiming space](../how-it-works/ring.md#claiming-space).

## The two sinks

| Sink | What it is | Why |
|---|---|---|
| `file` | A file on the local SSD, read back and checked after the run | The realistic case |
| `discard` | An in-memory stream that parses every line as it arrives | Takes the disk out of the picture while the check still runs |

On the discard sink, the checker's cost lands on the background thread of every backend alike.

## Throughput runs

- 400,000 warm-up lines, then a wait until the sink has them.
- 2,000,000 timed lines split evenly across the threads.
- The clock stops when the backend's stop call returns with every line on the sink. Lines still in a queue do not count as done.

## Latency runs

- A fixed arrival rate per thread, driven by a schedule.
- Two times are recorded for each call: the time inside the call, and the time from the call's scheduled start to its return.
- The second one matters. If a call is slow, the next call starts late, and a benchmark that only times the call itself hides that delay. This is known as coordinated omission.
- A late wake-up of the benchmark's own timer shifts the schedule and is not charged to the logger.

## Allocation and CPU

- Allocation: `ThreadMXBean.getCurrentThreadAllocatedBytes` around the timed loop of each calling thread.
- CPU: process CPU time over the timed region, all threads included, per million lines.

## Profiling

Java Flight Recorder only. No native profiling agent was loaded.

## The machine

- Apple M-series laptop, 10 cores (4 fast, 6 slow), macOS, JDK 25.0.4.
- `-Xms2g -Xmx2g -XX:+UseG1GC`.
- Other applications were running. Every result row records the 1-minute load, which was 10 to 45 across the work.
- No hardware performance counters. Explanations that mention cache misses or starvation are inferred from A/B results and profiles.

## Deciding whether a change helped

Each change was measured as two builds, before and after, alternating run by run for 5 rounds. `bench/ab.py` prints both medians, both ranges and an exact two-sided rank-sum p-value. A change inside the noise was reverted unless it fixed a bug.

## Run it yourself

```
bench/fetch-libs.sh
bench/build.sh
bench/check-text.sh
bench/suite.sh 3 throughput bench/results/my-run.txt "1 4 64" "discard file" \
    "logback:async-blocking-buffered log4j2:async inkwell:mapped" \
    -Dbench.warm=400000 -Dbench.lines=2000000
python3 bench/summarize.py bench/results/my-run.txt
```

| Script | Does |
|---|---|
| `bench/fetch-libs.sh` | Downloads logback, Log4j2 and the Disruptor into `bench/lib` |
| `bench/build.sh` | Compiles Inkwell and the harness with `javac` |
| `bench/check-text.sh` | Proves the backends write identical text |
| `bench/suite.sh` | Runs rounds, alternating the backends |
| `bench/summarize.py` | Medians and ranges per cell |
| `bench/ab.py` | Before-and-after comparison with a p-value |
| `bench/kill-test.sh` | The crash-recovery test |
| `bench/profile.sh` | A run under Java Flight Recorder |
| `bench/charts.py` | Regenerates the charts in `docs/assets` |
| `bench/service/run.sh` | The Spring Boot service under HTTP load |
| `bench/jmh.sh` | The JMH benchmark, `inkwell/src/test/java/inkwell/LoggingBenchmark.java` |

## What this method does not cover

- Linux, and any machine other than this one.
- Log4j2 beyond its defaults: wait strategy, ring size, garbage-free appenders.
- Other fast backends, such as Chronicle Logger.
- Virtual threads, exceptions, markers, more than two arguments, non-ASCII text and very long messages. They work, and they are not benchmarked.
- A production service. One small Spring Boot service was [measured under HTTP load](../spring-boot.md#measured-under-http-load). Every other number is a logging microbenchmark.
