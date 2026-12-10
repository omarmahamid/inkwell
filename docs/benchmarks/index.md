# Benchmark results

!!! warning "Read this first"
    One machine: a 10-core Apple laptop, macOS, JDK 25, with other applications running (1-minute load 10 to 20). No Linux run. Log4j2 ran at its default settings. These numbers show what happened on this machine. They are not a claim about yours.

Every run goes through `org.slf4j.Logger` with the same call, the same pattern and byte-identical output across backends. A run only counts if every line arrived and every thread's lines are in order. How that is checked is on the [method page](method.md).

## Throughput

Lines per second from the first call until the last line is on the sink. Median of 3 rounds, with the range for Inkwell.

![Lines written per second](../assets/throughput.svg)

| Sink | Threads | Inkwell, mapped ring | Log4j2 2.24.3 async | Logback 1.6.5 async | Logback 1.6.5 sync |
|---|---|---|---|---|---|
| discard | 1 | **16.83M** (16.33 to 18.43) | 5.02M | 4.51M | 3.26M |
| discard | 4 | **16.91M** (14.59 to 17.83) | 4.95M | 5.19M | 2.43M |
| discard | 64 | **11.68M** (9.43 to 14.26) | 5.40M | 4.89M | 2.29M |
| file | 1 | **13.74M** (13.25 to 14.31) | 4.53M | 3.76M | 0.30M |
| file | 4 | **12.80M** (12.64 to 13.77) | 4.79M | 3.57M | 0.19M |
| file | 64 | **15.65M** (13.79 to 16.68) | 5.02M | 3.68M | 0.19M |

- Logback async is set to never drop: `queueSize` 8192, `discardingThreshold` 0, `neverBlock` false, `immediateFlush` false.
- Logback sync is at its defaults, which flush after every line.
- Log4j2 has all loggers asynchronous, default ring size and wait strategy.
- The sync column comes from a separate run on the same machine.
- 53 of 54 runs passed the check. The one failure was Log4j2 losing 1 line of 2,400,000.

## Time inside one call

A fixed arrival rate with a target of about 50,000 calls per second in total (32,000 to 50,000 achieved), file sink. Median of 5 rounds. This is the time from entering `logger.info` to returning from it.

![Time inside one logging call](../assets/call-time.svg)

| Threads | Percentile | Inkwell | Log4j2 async | Logback async |
|---|---|---|---|---|
| 1 | p50 | **84 ns** | 833 ns | 833 ns |
| 1 | p99 | **250 ns** | 3,000 ns | 3,166 ns |
| 1 | p99.9 | **1,958 ns** | 11,917 ns | 11,625 ns |
| 4 | p50 | **458 ns** | 750 ns | 1,875 ns |
| 4 | p99 | **1,458 ns** | 4,667 ns | 8,167 ns |
| 4 | p99.9 | **6,458 ns** | 19,750 ns | 23,625 ns |
| 16 | p50 | **250 ns** | 1,083 ns | 750 ns |
| 16 | p99 | **3,000 ns** | 15,500 ns | 20,875 ns |
| 16 | p99.9 | **14,042 ns** | 72,750 ns | 64,375 ns |
| 64 | p50 | **250 ns** | 2,042 ns | 1,208 ns |
| 64 | p99 | **4,292 ns** | 30,250 ns | 44,292 ns |
| 64 | p99.9 | **18,416 ns** | 384,667 ns | 251,875 ns |

The clock on this machine ticks in steps of about 42 ns, so the small values are multiples of that.

## Where Inkwell loses: delay against the schedule

The table above times the call itself. A second measure times each call from the moment it was scheduled to start. It includes every stall of the calling thread, whoever caused it.

| Threads | Percentile | Inkwell | Log4j2 async | Logback async |
|---|---|---|---|---|
| 1 | p99 | **292 ns** | 3,084 ns | 3,583 ns |
| 1 | p99.9 | 2.32 ms | **0.016 ms** | 2.70 ms |
| 4 | p99.9 | 2.64 ms | **0.57 ms** | 2.60 ms |
| 16 | p99.9 | 3.96 ms | **0.44 ms** | 3.08 ms |
| 64 | p99.9 | 3.09 ms | **2.37 ms** | 8.97 ms |

At p99.9 Inkwell is about 5 to 145 times worse than Log4j2 at 1 to 16 threads.

A control run points away from the log call as the cause. With logging switched off, so that no backend does any work, the p99.9 at 1 thread was still 2.05 ms in the Inkwell process and 1.73 ms in the logback process, against 0.0025 ms in the Log4j2 process. Something about a process running Log4j2's async context changes how the benchmark's calling thread is scheduled. What that is has not been found.

## Allocation

![Memory allocated by the caller per call](../assets/allocation.svg)

| | Inkwell | Log4j2 async | Logback async |
|---|---|---|---|
| Bytes allocated by the caller per call | 24 | 80 | 369 to 376 |

The benchmark passes a `long` to an `Object` parameter, which boxes it: that is the 24 bytes, and every backend pays it. Inkwell adds nothing to it.

## Order across threads

| | Inkwell | Log4j2 async | Logback async |
|---|---|---|---|
| Lines with a timestamp earlier than the line before | at most 0.002% | | up to 1.2% at 64 threads |
| Largest backward step at 64 threads | 37 to 77 ms | 11 to 20 ms | |

Lines of one thread were in order in every passing run, for every backend. An empty cell means the value was not collected for this table.

## JMH

The same comparison as a JMH benchmark: one class, `inkwell/src/test/java/inkwell/LoggingBenchmark.java`, with the backend as a parameter. JMH starts a fresh JVM for each backend, and the setup fails the run if SLF4J bound to anything else. All three write the same pattern through a file appender to `/dev/null`.

Calls per second, 2 forks x 5 iterations of 2 seconds, with JMH's 99.9% error:

| Benchmark | Threads | Inkwell | Log4j2 async | Logback async |
|---|---|---|---|---|
| `infoWithTwoArguments` | 1 | **13.83M** ± 1.42M | 4.99M ± 0.35M | 5.38M ± 0.60M |
| `infoWithTwoArguments` | 4 | **14.17M** ± 1.70M | 4.40M ± 0.57M | 5.03M ± 0.40M |
| `infoWithNoArguments` | 1 | **17.73M** ± 1.70M | 4.92M ± 0.73M | 5.99M ± 0.45M |
| `debugBelowTheLevel` | 1 | **1,614M** ± 177M | 839M ± 31M | 1,015M ± 42M |

Bytes allocated per call by the whole JVM, calling and background threads together (JMH's `gc` profiler, 1 thread):

| Benchmark | Inkwell | Log4j2 async | Logback async |
|---|---|---|---|
| `infoWithTwoArguments` | **24** | 160 | 1,198 |
| `infoWithNoArguments` | **0** | 136 | 910 |
| `debugBelowTheLevel` | 0 | 0 | 0 |

How to read it:

- **It agrees with the harness above.** JMH gives 13.8M against about 5M at 1 thread. The harness gave 13.74M against 4.53M and 3.76M to a file.
- **With no arguments Inkwell allocates nothing at all,** in any thread. The 24 bytes with two arguments are the boxed `Long`.
- **These allocation figures are higher than the ones in the Allocation section** because they count the background thread too, not only the caller.
- **`debugBelowTheLevel` is a call that does nothing.** At over a billion calls a second the JIT has removed most of it, so only the order of magnitude means something: a disabled call costs about a nanosecond in all three.
- **JMH does not count lines.** Output goes to `/dev/null`, so this run cannot prove that nothing was dropped. All three are configured to block when full. The harness above is the one that checks every line.

```
bench/jmh.sh -t 1 -prof gc
bench/jmh.sh infoWithTwoArguments -t 4
```

## Inside a Spring Boot service

The same service built with Inkwell and with logback, under HTTP load. Requests per second, median of 3 rounds.

![A Spring Boot service under HTTP load](../assets/service.svg)

| Log lines per request | Inkwell | Logback async | Logback sync |
|---|---|---|---|
| 0, the control | 58,505 | 72,256 | 58,422 |
| 10 | **56,758** | 28,668 | 17,947 |
| 50 | **49,906** | 6,363 | 4,044 |

The control row shows the noise of this test: about 25%. All 27 runs wrote exactly the expected number of lines. The ranges, the p99 values, the setup and the limits of this test are on the [Spring Boot page](../spring-boot.md#measured-under-http-load).

## Crash recovery

20 of 20 kill tests passed on macOS. See [how it was tested](../how-it-works/crash-recovery.md#how-it-was-tested).

## What each change was worth

Changes were measured one at a time, as two builds alternating run by run.

| Change | Measured effect | Kept |
|---|---|---|
| Callers format the whole line, drainer only copies | +58% to +67% at 4 to 16 threads, -17% at 1 thread | yes |
| Waiting callers park after 16 spins | 3.6x at 64 threads | yes |
| Drainer wakes waiting callers | 2.10M to 4.73M at 64 threads, not statistically proven (p = 0.095) | yes |
| 1 MiB stripes, not 4 MiB | +39% and +141% at 64 threads | yes |
| Message templates compiled once | 28% less caller CPU | yes |
| Ordering window 1 ms to 0.25 ms | +36% and +60% at 1 thread | yes |
| Per-thread cache of the line's fixed parts | +43% and +54% at 1 thread | yes |
| 128 stripes of 1 MiB | worse at 64 threads | no |
| 64 stripes | inside the noise | no |
| Drainer sleeps sooner when idle | inside the noise | no |
| Digits written two at a time | inside the noise | no |
| Date text cached per millisecond | inside the noise | no |

Every change, with its before and after and the reason it helped or did not, is in the [lab notebook](lab-notebook.md).

## How often each result was run

| Result | Runs |
|---|---|
| Throughput table, all columns | Run twice: the original run and an independent rerun (`verify2-throughput.txt`, `verify-sync.txt`). The table shows the rerun. |
| Call time, allocation, order, kill test, per-change effects | Run once, recorded in `bench/results/` |
| Spring Boot service | 3 rounds after one probe round, `service.txt` and `service-probe.txt` |
| JMH | 2 forks x 5 iterations after a short smoke run, `jmh-1-thread.txt` and `jmh-4-threads.txt` |

## Raw data

Every run's raw line is in `bench/results/`. Summaries are produced with `bench/summarize.py`, and the charts on this page with `bench/charts.py`.
