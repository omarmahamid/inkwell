# Inkwell prototype: speed against logback 1.6.5 and Log4j2 2.24.3

Labels: **measured** (a number from a run in this folder), **calculated** (arithmetic on measured numbers), **inferred** (a conclusion the runs support but do not prove directly).

## Verdict

**Round two, measured: the crash-safe Inkwell (memory-mapped ring) writes 2.83x to 3.12x more lines per second than the best competitor in all 8 throughput cells (1, 4, 16 and 64 threads; discard and file sinks), and in every cell every Inkwell run is faster than every competitor run.** The competitors are Log4j2 2.24.3 async loggers and logback 1.6.5 `AsyncAppender` (default and tuned); the best of them is tuned logback on the discard sink and Log4j2 async on the file sink. The ratios are calculated from 5-round medians, for example 1 thread file 14.57M (14.20-15.07M) against Log4j2's 4.80M (3.92-4.97M), and 64 threads discard 14.92M (8.51-17.28M) against tuned logback's 4.97M (4.72-5.14M), at a 1-minute load of 11 to 25 on 10 cores. Limiters: Inkwell's calling thread's CPU at 1 thread (measured: about 61 ns of CPU per call against 63 ns of wall time) and the machine's CPU at 64 threads (measured: 9.6 of 10 cores busy); each competitor's single consumer thread (inferred from throughput that stays flat from 1 to 64 threads). Inkwell's p50 and p99 latency at 50,000 lines per second are the lowest in every cell.

Where it still loses or ties (measured):

- **p99.9 response time at 1, 4 and 16 threads: Log4j2 async wins**, but the INFO-off control shows the same gap with logging disabled (2.05 ms in Inkwell's process against 0.0025 ms in Log4j2's at 1 thread), so it is not the cost of a log call; the cause was not found. Numbers are in the final latency table.
- **Largest backward timestamp step at 16 and 64 threads: Log4j2 wins** (3 to 11 ms against Inkwell's 9 to 106 ms). Inkwell's backward share is the lowest or tied lowest in every cell (at most 0.002%).
- **CPU per line at 64 threads with the mapped ring: a tie with tuned logback** (ranges overlap); lower everywhere else.
- Log4j2 async lost lines in 14 of 128 throughput runs at its default ring (0 of 80 fixed-rate latency runs, where its ring does not fill); those runs are excluded from its medians. Inkwell lost none. Kill test on the final build: 20 of 20 passed (8 threads, SIGKILL after 241 to 1,422 ms).

Round two changed the design in measured steps: the drainer wakes parked callers (lever 8), stripes are 1 MiB (lever 9), the drain is a time-ordered merge and callers read the clock after they claim space (task 2: max backward step at 64 threads 289 to 24 ms), message templates are compiled once (lever 10), the ordering window is 0.25 ms (lever 11: +36% and +60% at 1 thread), and each thread caches the fixed parts of its lines (lever 14: +43% and +54% at 1 thread). Two bugs were fixed (a crash on patterns that repeat `%msg`, and a gate that accepted lines without a valid timestamp). Details are in "Round two" below. The machine was busy throughout, so ranges are wide and every comparison alternated competitors round by round.

### Round one verdict (superseded by round two)

**Measured: the crash-safe Inkwell (memory-mapped ring, file sink) writes 1.4x to 4.8x more lines per second than the best logback asynchronous configuration at 1 to 64 threads, and 1.5x to 2.7x more on the discard sink at 1 to 16 threads. It loses at 64 threads on the discard sink: 3.62M against 5.04M lines/s (0.72x), at about 2.7x logback's CPU per line.** The caller allocates 24 bytes per call against logback's 369 to 400, and its own p99 service time is 3x to 7x lower. The mapped ring costs no difference above the noise against a heap ring. The kill test passed 20 of 20 iterations.

What the round-one verdict rests on, and what it does not:

- **Calculated** ratios use medians of 5 rounds. "Best logback async" means whichever is faster per cell: `AsyncAppender` queue 8192 never-drop with the default flush per line (`async-blocking`), or the same with `immediateFlush=false` (`async-blocking-buffered`, the tuned one). Against logback as configured by default for a file (flush per line), the crash-safe Inkwell writes 17x to 50x more lines per second (calculated). That gap is mostly logback's write syscall per line, not Inkwell, so the tuned comparison is the one to quote.
- The current Inkwell is not the design document's shape. **Measured**: formatting the text on the calling thread and keeping timestamped text in the ring (lever 7) beat binary records formatted by the drainer by 58% to 67% at 4 to 16 threads. It lost at 1 thread (8.27M against 10.01M, inside the noise) and costs more CPU per line at 1 thread (0.24 against 0.15 s per million, outside the noise). The binary build is kept in every table as `inkwell binary heap`.
- The machine was busy throughout (1-minute load 14 to 45 from other applications). Ranges are wide. Every comparison alternated competitors.

## Setup

- JDK 25.0.4, Apple M-series laptop, 10 cores (4 fast, 6 slow), macOS. No hardware counters. Every run records the 1-minute load; it was 13 to 45 during this work because other applications (a browser, a trading app, a virtual machine, Spotlight indexing) kept the machine busy. Every comparison alternates its competitors round by round so drift hits all of them.
- One JVM per run, `-Xms2g -Xmx2g -XX:+UseG1GC`. SLF4J 2.0.20 picks the backend by classpath, so each run has exactly one provider on it.
- Built with plain `javac` (`bench/build.sh`), not Maven.
- Workload, the same for every backend: `logger.info("order {} placed by {}", sequenceAsLong, threadTag)`, an MDC with two keys set once per thread, pattern `%d{ISO8601} [%thread] %-5level %logger %X - %msg%n`. `bench/check-text.sh` proves every backend writes byte-identical lines apart from the timestamp (the lossy configuration writes a subset).
- Sinks: `file` (a file on the local SSD, checked after the run by reading it back) and `discard` (an in-memory stream that parses every line as it arrives, so the gate still runs; its cost lands on the sink thread of every backend alike).
- Throughput runs: 400,000 warm-up lines, wait until the sink has them, then 2,000,000 timed lines split across the threads, timed until the backend's stop returns with every line on the sink.
- Latency runs: a fixed arrival rate per thread, schedule-based. A call that starts late because the previous call was slow is measured from its scheduled time, so stalls are not hidden (no coordinated omission). A late wake-up of the harness itself shifts the schedule instead of being charged to the logger. `System.nanoTime` ticks in about 42 ns steps on this machine, so p50 values are quantised to that step.
- Allocation: caller bytes per call from `ThreadMXBean.getCurrentThreadAllocatedBytes` around the timed loop; process bytes per line from `getTotalThreadAllocatedBytes`. 24 bytes per call is the `Long` that SLF4J's `Object` parameters force the benchmark to box; it is the same for every backend.
- CPU: process CPU time over the timed region (all threads: callers, sink thread, GC, JIT), per million lines.

## Correctness gate (every run)

`bench/src/bench/LineChecker.java`: every line must parse, every thread's sequence numbers must arrive in order with no duplicates, and lines on the sink must equal calls made. For the lossy configuration gaps are allowed, but the missing sequence numbers must add up exactly to calls minus lines, which is how its drops are reported (logback exposes no drop counter). `bench/src/bench/GateControl.java` seeds a missing, a swapped, a duplicated and a garbled line; each one fails the gate. A run that fails or hangs is reported as FAIL or TIMEOUT and kept out of the medians.

## Throughput, final (measured)

5 rounds per cell, all 280 runs passed the gate. Cells are median (min-max). Columns: end-to-end lines per second (timed until the backend's stop returns with every line on the sink); caller calls per second (timed until the last calling thread returns); CPU seconds per million lines, all threads; caller bytes per call; process bytes per line; run count; 1-minute load range. `inkwell heap` and `inkwell mapped` are the final build (text records). `inkwell binary heap` is the build before lever 7. For `async-lossy` the first column counts calls, and the written rate and drop share are given at the end of the row.

| mode | sink | threads | competitor | lines/s | caller calls/s | CPU s per M lines | caller B/call | process B/line | runs | load |
|---|---|---|---|---|---|---|---|---|---|---|
| throughput | discard | 1 | inkwell binary heap | 9.98M (3.64M-11.07M) | 10.32M (3.67M-11.35M) | 0.15 (0.14-0.20) | 24 (24-24) | 24 (24-24) | n=5 | 17.5-21.4 |
| throughput | discard | 1 | inkwell heap | 8.54M (6.68M-8.90M) | 8.56M (6.69M-8.92M) | 0.23 (0.22-0.27) | 24 (24-24) | 24 (24-24) | n=5 | 17.5-21.4 |
| throughput | discard | 1 | inkwell mapped | 7.97M (7.16M-9.19M) | 8.34M (7.68M-9.69M) | 0.25 (0.22-0.26) | 24 (24-24) | 24 (24-24) | n=5 | 17.5-21.4 |
| throughput | discard | 1 | logback async-blocking | 4.48M (3.97M-5.44M) | 4.50M (4.00M-5.48M) | 0.33 (0.30-0.40) | 376 (376-400) | 1078 (1078-1102) | n=5 | 17.3-20.8 |
| throughput | discard | 1 | logback async-blocking-buffered | 5.32M (4.87M-5.76M) | 5.37M (4.92M-5.82M) | 0.33 (0.28-0.37) | 376 (376-376) | 1078 (1078-1078) | n=5 | 17.5-21.4 |
| throughput | discard | 1 | logback async-lossy | 8.95M (6.70M-10.54M) | 8.98M (6.72M-10.57M) | 0.23 (0.20-0.23) | 264 (230-269) | 590 (440-608) | n=5 written 4.19M (2.00M-4.43M)/s, dropped 57 (54-71)% of calls | 17.5-21.4 |
| throughput | discard | 1 | logback sync | 3.25M (2.89M-3.53M) | 3.26M (2.89M-3.53M) | 0.31 (0.29-0.33) | 1064 (1064-1064) | 1064 (1064-1064) | n=5 | 17.5-20.8 |
| throughput | discard | 4 | inkwell binary heap | 8.04M (7.25M-9.91M) | 8.12M (7.33M-10.04M) | 0.24 (0.21-0.35) | 24 (24-24) | 30 (30-30) | n=5 | 16.2-20.4 |
| throughput | discard | 4 | inkwell heap | 14.20M (12.50M-15.93M) | 14.25M (12.56M-15.98M) | 0.35 (0.31-0.38) | 24 (24-24) | 30 (29-32) | n=5 | 17.3-20.4 |
| throughput | discard | 4 | inkwell mapped | 13.59M (12.06M-14.71M) | 14.94M (13.25M-15.93M) | 0.34 (0.30-0.37) | 24 (24-24) | 31 (30-31) | n=5 | 17.3-20.4 |
| throughput | discard | 4 | logback async-blocking | 5.01M (3.74M-5.48M) | 5.04M (3.77M-5.52M) | 0.53 (0.45-0.55) | 377 (377-401) | 1080 (1079-1103) | n=5 | 16.2-20.4 |
| throughput | discard | 4 | logback async-blocking-buffered | 5.02M (3.49M-5.38M) | 5.06M (3.50M-5.45M) | 0.51 (0.47-0.64) | 377 (377-377) | 1080 (1079-1080) | n=5 | 17.3-20.4 |
| throughput | discard | 4 | logback async-lossy | 6.93M (4.94M-7.50M) | 6.95M (4.95M-7.52M) | 0.39 (0.34-0.51) | 283 (259-398) | 670 (564-910) | n=5 written 3.66M (2.71M-4.14M)/s, dropped 52 (37-60)% of calls | 17.3-20.4 |
| throughput | discard | 4 | logback sync | 2.65M (2.18M-2.82M) | 2.66M (2.18M-2.82M) | 0.72 (0.67-0.77) | 1090 (1067-1091) | 1090 (1067-1091) | n=5 | 16.2-21.4 |
| throughput | discard | 16 | inkwell binary heap | 6.90M (5.28M-7.91M) | 6.96M (5.34M-7.98M) | 0.55 (0.49-0.62) | 24 (24-24) | 30 (30-30) | n=5 | 15.9-23.9 |
| throughput | discard | 16 | inkwell heap | 12.56M (11.30M-12.85M) | 12.64M (11.33M-12.89M) | 0.45 (0.42-0.49) | 24 (24-24) | 28 (28-29) | n=5 | 16.2-25.5 |
| throughput | discard | 16 | inkwell mapped | 10.48M (5.93M-12.16M) | 11.11M (6.14M-13.04M) | 0.48 (0.41-1.14) | 24 (24-24) | 28 (28-29) | n=5 | 16.2-25.5 |
| throughput | discard | 16 | logback async-blocking | 4.94M (3.76M-5.43M) | 4.97M (3.78M-5.47M) | 0.52 (0.48-0.59) | 378 (377-401) | 1073 (1072-1095) | n=5 | 15.9-25.5 |
| throughput | discard | 16 | logback async-blocking-buffered | 5.29M (4.73M-5.51M) | 5.33M (4.77M-5.56M) | 0.49 (0.47-0.54) | 377 (377-401) | 1071 (1071-1095) | n=5 | 16.2-25.5 |
| throughput | discard | 16 | logback async-lossy | 7.89M (7.05M-8.04M) | 7.90M (7.07M-8.07M) | 0.36 (0.30-0.42) | 250 (227-278) | 524 (423-615) | n=5 written 3.06M (2.26M-3.53M)/s, dropped 65 (58-75)% of calls | 16.2-25.5 |
| throughput | discard | 16 | logback sync | 2.66M (2.36M-2.76M) | 2.67M (2.36M-2.76M) | 0.74 (0.70-0.77) | 1057 (1056-1104) | 1057 (1056-1104) | n=5 | 15.9-25.5 |
| throughput | discard | 64 | inkwell binary heap | 2.87M (1.73M-3.17M) | 2.89M (1.73M-3.19M) | 1.92 (1.75-2.58) | 24 (24-24) | 30 (29-31) | n=5 | 15.2-26.5 |
| throughput | discard | 64 | inkwell heap | 3.92M (3.57M-5.96M) | 3.93M (3.58M-5.98M) | 1.57 (0.94-1.76) | 24 (24-24) | 28 (28-30) | n=5 | 15.2-22.9 |
| throughput | discard | 64 | inkwell mapped | 3.62M (2.34M-4.34M) | 3.70M (2.38M-4.45M) | 1.60 (1.59-2.57) | 24 (24-24) | 28 (27-30) | n=5 | 15.2-26.5 |
| throughput | discard | 64 | logback async-blocking | 5.04M (3.20M-5.53M) | 5.05M (3.20M-5.58M) | 0.59 (0.52-0.75) | 400 (376-400) | 1094 (1069-1095) | n=5 | 15.2-26.5 |
| throughput | discard | 64 | logback async-blocking-buffered | 3.42M (2.28M-5.34M) | 3.44M (2.33M-5.38M) | 0.60 (0.52-0.65) | 376 (376-376) | 1069 (1067-1070) | n=5 | 15.9-25.1 |
| throughput | discard | 64 | logback async-lossy | 9.65M (8.33M-10.83M) | 9.68M (8.39M-10.87M) | 0.24 (0.20-0.31) | 182 (180-204) | 227 (217-323) | n=5 written 0.61M (0.43M-1.65M)/s, dropped 92 (84-94)% of calls | 15.9-25.1 |
| throughput | discard | 64 | logback sync | 2.73M (2.25M-2.87M) | 2.74M (2.25M-2.87M) | 0.76 (0.74-0.81) | 1050 (1050-1071) | 1050 (1050-1071) | n=5 | 15.2-26.5 |
| throughput | file | 1 | inkwell binary heap | 11.97M (6.40M-12.46M) | 12.32M (6.65M-12.61M) | 0.13 (0.13-0.19) | 24 (24-24) | 24 (24-24) | n=5 | 14.4-25.1 |
| throughput | file | 1 | inkwell heap | 8.27M (7.71M-8.82M) | 8.36M (7.75M-8.85M) | 0.25 (0.24-0.28) | 24 (24-24) | 24 (24-24) | n=5 | 14.4-25.1 |
| throughput | file | 1 | inkwell mapped | 8.56M (8.42M-8.73M) | 9.03M (8.93M-9.19M) | 0.24 (0.24-0.26) | 24 (24-24) | 24 (24-24) | n=5 | 14.4-25.1 |
| throughput | file | 1 | logback async-blocking | 0.30M (0.29M-0.31M) | 0.30M (0.29M-0.31M) | 3.25 (3.18-3.30) | 400 (376-400) | 1102 (1078-1102) | n=5 | 14.0-25.1 |
| throughput | file | 1 | logback async-blocking-buffered | 3.65M (3.47M-4.22M) | 3.68M (3.49M-4.25M) | 0.38 (0.35-0.41) | 376 (376-376) | 1078 (1078-1078) | n=5 | 15.2-23.5 |
| throughput | file | 1 | logback async-lossy | 15.09M (12.14M-15.81M) | 15.26M (12.32M-16.07M) | 0.17 (0.15-0.18) | 172 (170-172) | 185 (178-185) | n=5 written 0.27M (0.12M-0.29M)/s, dropped 98 (98-99)% of calls | 14.4-23.5 |
| throughput | file | 1 | logback sync | 0.28M (0.23M-0.30M) | 0.28M (0.23M-0.30M) | 3.28 (3.15-3.71) | 1065 (1065-1065) | 1065 (1065-1066) | n=5 | 14.4-25.1 |
| throughput | file | 4 | inkwell binary heap | 10.84M (8.51M-11.60M) | 11.03M (8.62M-11.82M) | 0.23 (0.23-0.23) | 24 (24-24) | 30 (30-30) | n=5 | 13.8-26.7 |
| throughput | file | 4 | inkwell heap | 15.46M (12.60M-16.10M) | 15.54M (12.89M-16.29M) | 0.32 (0.29-0.35) | 24 (24-24) | 29 (28-32) | n=5 | 13.8-23.5 |
| throughput | file | 4 | inkwell mapped | 13.55M (6.64M-14.13M) | 14.81M (7.33M-15.25M) | 0.36 (0.34-0.36) | 24 (24-24) | 29 (28-32) | n=5 | 13.8-23.5 |
| throughput | file | 4 | logback async-blocking | 0.27M (0.26M-0.30M) | 0.27M (0.26M-0.31M) | 3.65 (3.36-3.71) | 377 (377-378) | 1080 (1080-1080) | n=5 | 15.3-27.1 |
| throughput | file | 4 | logback async-blocking-buffered | 2.85M (2.50M-4.17M) | 2.86M (2.51M-4.22M) | 0.63 (0.54-0.68) | 377 (377-377) | 1080 (1079-1080) | n=5 | 13.8-25.7 |
| throughput | file | 4 | logback async-lossy | 11.75M (10.66M-12.59M) | 11.86M (10.95M-12.71M) | 0.30 (0.25-0.32) | 174 (173-174) | 191 (190-192) | n=5 written 0.28M (0.25M-0.32M)/s, dropped 97 (97-97)% of calls | 13.8-25.7 |
| throughput | file | 4 | logback sync | 0.21M (0.19M-0.22M) | 0.21M (0.19M-0.22M) | 5.50 (5.37-6.05) | 1067 (1066-1067) | 1067 (1067-1067) | n=5 | 14.3-26.7 |
| throughput | file | 16 | inkwell binary heap | 7.40M (6.26M-8.72M) | 7.50M (6.32M-8.83M) | 0.55 (0.46-0.70) | 24 (24-24) | 30 (28-31) | n=5 | 14.1-25.7 |
| throughput | file | 16 | inkwell heap | 13.02M (9.08M-14.15M) | 13.07M (9.11M-14.26M) | 0.45 (0.40-0.76) | 24 (24-24) | 28 (28-29) | n=5 | 14.1-25.7 |
| throughput | file | 16 | inkwell mapped | 11.89M (3.67M-13.45M) | 12.74M (3.79M-14.55M) | 0.51 (0.41-0.69) | 24 (24-24) | 28 (28-30) | n=5 | 14.1-25.7 |
| throughput | file | 16 | logback async-blocking | 0.30M (0.25M-0.34M) | 0.31M (0.25M-0.34M) | 3.36 (3.27-3.85) | 377 (377-377) | 1072 (1072-1072) | n=5 | 13.6-22.7 |
| throughput | file | 16 | logback async-blocking-buffered | 3.11M (2.34M-3.84M) | 3.12M (2.36M-3.87M) | 0.63 (0.59-0.70) | 378 (377-401) | 1073 (1071-1096) | n=5 | 14.1-22.0 |
| throughput | file | 16 | logback async-lossy | 11.61M (10.56M-12.44M) | 11.72M (10.66M-12.54M) | 0.28 (0.27-0.29) | 174 (173-174) | 190 (188-191) | n=5 written 0.28M (0.24M-0.30M)/s, dropped 97 (97-98)% of calls | 14.1-21.0 |
| throughput | file | 16 | logback sync | 0.20M (0.19M-0.22M) | 0.20M (0.19M-0.22M) | 5.80 (5.49-6.18) | 1058 (1058-1058) | 1058 (1058-1058) | n=5 | 13.9-25.7 |
| throughput | file | 64 | inkwell binary heap | 3.35M (3.04M-5.92M) | 3.44M (3.08M-5.95M) | 1.45 (0.94-1.52) | 24 (24-24) | 30 (29-30) | n=5 | 15.3-21.0 |
| throughput | file | 64 | inkwell heap | 5.38M (3.71M-5.70M) | 5.39M (3.73M-5.71M) | 1.34 (1.14-1.70) | 24 (24-24) | 29 (28-30) | n=5 | 15.3-21.0 |
| throughput | file | 64 | inkwell mapped | 4.72M (3.17M-5.61M) | 4.91M (3.23M-5.82M) | 1.36 (1.26-1.91) | 24 (24-24) | 30 (29-31) | n=5 | 15.3-21.0 |
| throughput | file | 64 | logback async-blocking | 0.27M (0.22M-0.30M) | 0.27M (0.22M-0.30M) | 3.82 (3.46-4.37) | 376 (376-377) | 1071 (1070-1072) | n=5 | 15.3-20.4 |
| throughput | file | 64 | logback async-blocking-buffered | 3.29M (2.28M-3.58M) | 3.31M (2.30M-3.61M) | 0.66 (0.60-0.74) | 400 (376-401) | 1093 (1069-1095) | n=5 | 14.7-21.1 |
| throughput | file | 64 | logback async-lossy | 11.11M (8.93M-12.05M) | 11.39M (9.01M-12.19M) | 0.27 (0.23-0.35) | 172 (170-173) | 184 (177-190) | n=5 written 0.20M (0.09M-0.27M)/s, dropped 98 (97-99)% of calls | 14.7-19.1 |
| throughput | file | 64 | logback sync | 0.19M (0.15M-0.22M) | 0.19M (0.15M-0.22M) | 6.26 (5.98-7.01) | 1051 (1050-1051) | 1051 (1050-1051) | n=5 | 15.3-21.0 |

Source: `bench/results/final-throughput.txt`. The same suite before any lever (3 rounds, stopped early for time) is in `bench/results/baseline-throughput.txt`.

### Limiter per row (what bounds each headline number)

- **Inkwell, 1 thread: the calling thread (inferred).** With text records the one caller formats every line. Caller calls/s equals lines/s. The binary build, where the drainer formats instead, is faster at 1 thread (9.98M discard, 11.97M file), so the caller is the bound for the text build (measured by the lever 7 A/B). The process used about 2 cores (calculated: 0.23 CPU-s/M x 8.54M/s): one caller plus the drainer.
- **Inkwell, 4 and 16 threads: CPU available to the process on a loaded machine (inferred).** The process used about 5.0 to 5.7 cores (calculated from CPU per line x rate) while other applications kept the 1-minute load at 15 to 25 on 10 cores. On the discard sink the benchmark's own line checker runs on Inkwell's drainer and costs it: 7% to 18% of drainer samples in JFR profiles. File beats discard at both thread counts.
- **Inkwell, 64 threads: back-pressure on shared stripes (measured, cause partly inferred).** 64 threads share 32 stripes. A diagnostic build counted 420k to 742k back-off iterations and 80k to 108k failed tail CASes per run. CPU per line is 1.57 s/M against 0.35 at 4 threads. Lever 6 (park instead of yield) took this from 1.13M to 4.12M lines/s, but it is still the limiter. A thread descheduled between claim and commit holds its stripe's head, and the other threads on that stripe wait (inferred from the stripe-count and stripe-size experiments).
- **logback `AsyncAppender`: one serial stage (inferred from shape).** It stays near 5M lines/s from 1 to 64 threads on discard whatever the caller count, which is the signature of the single worker thread (layout plus write) or the queue lock. Callers allocate about 376 bytes per call, the process about 1,070 bytes per line (measured).
- **logback to a file with the default `immediateFlush=true`: one write syscall per line.** 0.27M to 0.30M lines/s at 3.3 to 3.8 CPU-s per million (calculated: about 3.5 us of CPU per line). With `immediateFlush=false` it reaches 2.85M to 3.65M.
- **logback synchronous: the appender lock (inferred from flat 2.65M to 3.25M on discard across 1 to 64 threads).** To a file, 0.19M to 0.28M lines/s, the write per line again.
- **logback lossy (defaults: queue 256, discard INFO below 20% free): it drops.** 52% to 92% of calls on discard and 97% to 98% on a file. The written rate is 0.2M to 4.2M lines/s.

## Latency at a fixed rate (measured)

50,000 calls per second in total, spread over the threads; file sink; 1 s warm-up, 3 s measured; 5 rounds. Values in microseconds, median (min-max) over rounds. The first three columns are response time from the scheduled start, without coordinated omission. The service-time columns (end minus actual start) were added after this suite, so they are blank here and come from the next table.

| mode | sink | threads | competitor | p50 | p99 | p99.9 | svc p50 | svc p99 | svc p99.9 | caller B/call | achieved rate | runs | load |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| latency | file | 1 | inkwell binary heap | 0.1 (0.1-0.1) | 0.9 (0.4-3.8) | 4841.5 (2645.2-12830.7) | - | - | - | 24 (24-24) | 49k (47k-50k) | n=5 | 16.7-19.4 |
| latency | file | 1 | inkwell heap | 0.1 (0.1-0.1) | 1.6 (0.7-26350.1) | 6241.5 (2282.0-51343.9) | - | - | - | 24 (24-24) | 48k (47k-49k) | n=5 | 16.5-20.2 |
| latency | file | 1 | inkwell mapped | 0.1 (0.1-0.1) | 1.0 (0.5-3.6) | 3569.2 (2177.0-13016.2) | - | - | - | 24 (24-24) | 49k (48k-50k) | n=5 | 16.4-20.2 |
| latency | file | 1 | logback async-blocking | 0.8 (0.7-0.8) | 5.8 (4.4-6.8) | 2822.0 (1638.0-7906.1) | - | - | - | 376 (376-376) | 48k (48k-50k) | n=5 | 17.3-21.7 |
| latency | file | 1 | logback async-lossy | 0.8 (0.7-0.8) | 6.1 (4.0-8.4) | 2877.2 (2154.7-4536.3) | - | - | - | 376 (374-376) | 49k (48k-50k) | n=5 | 16.7-21.2 |
| latency | file | 1 | logback sync | 2.8 (2.8-3.2) | 13944.4 (4360.7-42487.8) | 22495.7 (10459.8-46465.6) | - | - | - | 1066 (1066-1066) | 50k (50k-50k) | n=5 | 17.6-19.4 |
| latency | file | 4 | inkwell binary heap | 0.4 (0.4-0.5) | 3.4 (3.1-4.6) | 3756.8 (2978.6-6674.2) | - | - | - | 24 (24-24) | 46k (43k-47k) | n=5 | 15.7-25.5 |
| latency | file | 4 | inkwell heap | 0.6 (0.5-0.6) | 3.5 (3.3-5.8) | 3243.2 (2233.8-6498.9) | - | - | - | 24 (24-24) | 47k (44k-49k) | n=5 | 16.8-24.1 |
| latency | file | 4 | inkwell mapped | 0.6 (0.5-0.6) | 6.3 (3.2-16456.3) | 4847.7 (2836.7-31044.5) | - | - | - | 24 (24-24) | 43k (34k-47k) | n=5 | 16.8-24.1 |
| latency | file | 4 | logback async-blocking | 0.6 (0.5-0.6) | 15.0 (11.9-1214.9) | 5524.1 (2516.7-34134.3) | - | - | - | 377 (376-377) | 46k (45k-48k) | n=5 | 17.5-20.4 |
| latency | file | 4 | logback async-lossy | 0.6 (0.5-0.7) | 15.8 (12.5-620.2) | 3036.9 (2102.1-8002.8) | - | - | - | 374 (371-377) | 47k (44k-48k) | n=5 | 16.9-23.4 |
| latency | file | 4 | logback sync | 8.1 (7.3-9.2) | 9505.7 (1836.1-109483.5) | 20199.5 (5468.5-128616.5) | - | - | - | 1064 (1064-1066) | 49k (49k-50k) | n=5 | 15.7-20.6 |
| latency | file | 16 | inkwell binary heap | 0.2 (0.2-0.2) | 6.3 (4.2-7.2) | 6231.1 (2749.8-9510.2) | - | - | - | 24 (24-24) | 40k (40k-40k) | n=5 | 18.1-22.3 |
| latency | file | 16 | inkwell heap | 0.2 (0.2-0.3) | 7.3 (6.9-8.7) | 5584.6 (2747.6-11626.2) | - | - | - | 24 (24-24) | 40k (39k-40k) | n=5 | 15.7-23.8 |
| latency | file | 16 | inkwell mapped | 0.2 (0.2-0.3) | 7.0 (5.0-7.7) | 4458.4 (2885.0-5069.7) | - | - | - | 24 (24-24) | 40k (39k-40k) | n=5 | 16.1-24.2 |
| latency | file | 16 | logback async-blocking | 0.4 (0.4-0.5) | 18.0 (14.1-22.2) | 3474.1 (2778.5-5120.2) | - | - | - | 369 (369-369) | 39k (38k-40k) | n=5 | 16.5-25.2 |
| latency | file | 16 | logback async-lossy | 0.4 (0.4-0.5) | 23.3 (17.2-3432.4) | 5793.9 (3706.5-24405.5) | - | - | - | 369 (366-369) | 40k (39k-40k) | n=5 | 16.5-24.0 |
| latency | file | 16 | logback sync | 49.0 (39.6-59.9) | 29028.0 (1500.5-69317.8) | 55241.2 (4624.8-87270.3) | - | - | - | 1073 (1070-1075) | 41k (41k-43k) | n=5 | 16.9-24.5 |
| latency | file | 64 | inkwell binary heap | 0.2 (0.2-0.2) | 7.5 (6.9-7.9) | 6221.0 (3979.2-8623.6) | - | - | - | 24 (24-24) | 43k (42k-43k) | n=5 | 16.7-22.9 |
| latency | file | 64 | inkwell heap | 0.3 (0.3-0.4) | 8.0 (7.5-10.8) | 4815.5 (2430.0-16603.4) | - | - | - | 24 (24-24) | 43k (38k-43k) | n=5 | 14.1-22.5 |
| latency | file | 64 | inkwell mapped | 0.3 (0.3-0.3) | 7.7 (7.3-9.0) | 3090.7 (2390.0-5139.5) | - | - | - | 24 (24-24) | 43k (42k-43k) | n=5 | 17.2-21.1 |
| latency | file | 64 | logback async-blocking | 0.6 (0.5-0.7) | 42.4 (24.1-86.3) | 5627.1 (3624.4-9068.8) | - | - | - | 369 (369-370) | 40k (36k-40k) | n=5 | 15.1-21.7 |
| latency | file | 64 | logback async-lossy | 0.6 (0.5-0.6) | 37.1 (29.1-48.6) | 6551.6 (3153.6-8972.6) | - | - | - | 369 (368-369) | 40k (36k-41k) | n=5 | 14.3-21.1 |
| latency | file | 64 | logback sync | 117.0 (108.4-159.7) | 24366.2 (3940.8-116457.5) | 44595.6 (8239.2-145848.8) | - | - | - | 1074 (1072-1076) | 42k (41k-42k) | n=5 | 15.9-20.8 |

Source: `bench/results/final-latency.txt`.

**The p99.9 column measures the machine, not the loggers.** Control with INFO disabled, so no backend does any work (`bench/results/control-level-off.txt`, 2 rounds): the response-time p99.9 is still 2.2 to 11 ms. At a 1-minute load near 20, a thread preempted for milliseconds while inside the timed call charges every call scheduled behind it. That is correct without coordinated omission, but it is the operating system (inferred from the control).

| mode | sink | threads | competitor (INFO off) | p50 | p99 | p99.9 | svc p50 | svc p99 | svc p99.9 | caller B/call | achieved rate | runs | load |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| latency | file | 1 | inkwell mapped | 0.0 (0.0-0.0) | 0.1 (0.1-0.1) | 2232.5 (2128.8-2336.3) | 0.0 (0.0-0.0) | 0.0 (0.0-0.0) | 0.3 (0.2-0.3) | 8 (8-8) | 50k (50k-50k) | n=2 | 20.2-21.6 |
| latency | file | 1 | logback async-blocking | 0.0 (0.0-0.0) | 0.1 (0.1-0.1) | 4504.9 (3580.5-5429.3) | 0.0 (0.0-0.0) | 0.0 (0.0-0.0) | 0.9 (0.8-0.9) | 8 (8-8) | 49k (49k-50k) | n=2 | 20.0-22.9 |
| latency | file | 64 | inkwell mapped | 0.1 (0.1-0.1) | 1.8 (1.8-1.8) | 2651.5 (2332.9-2970.1) | 0.0 (0.0-0.0) | 0.3 (0.3-0.3) | 7.0 (6.8-7.2) | 9 (8-9) | 43k (43k-43k) | n=2 | 19.1-20.2 |
| latency | file | 64 | logback async-blocking | 0.2 (0.2-0.2) | 8.3 (6.2-10.5) | 11146.2 (10609.5-11683.0) | 0.1 (0.1-0.1) | 1.3 (1.0-1.6) | 16.7 (16.2-17.1) | 7 (7-7) | 35k (33k-37k) | n=2 | 19.9-21.7 |

Service time and response time from the same runs, the two main contenders, 3 rounds (`bench/results/service-time.txt`):

| mode | sink | threads | competitor | p50 | p99 | p99.9 | svc p50 | svc p99 | svc p99.9 | caller B/call | achieved rate | runs | load |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| latency | file | 1 | inkwell mapped | 0.1 (0.1-0.1) | 1.4 (0.5-1.4) | 2088.7 (1955.3-2783.9) | 0.1 (0.1-0.1) | 0.9 (0.4-1.0) | 6.5 (4.9-7.2) | 24 (24-24) | 48k (47k-49k) | n=3 | 18.2-25.7 |
| latency | file | 1 | logback async-blocking | 0.8 (0.7-0.8) | 6.3 (4.7-8.7) | 2388.5 (2291.0-2451.2) | 0.7 (0.7-0.8) | 4.0 (3.7-5.1) | 17.1 (13.8-25.2) | 376 (376-376) | 48k (47k-50k) | n=3 | 19.5-26.6 |
| latency | file | 4 | inkwell mapped | 0.7 (0.7-0.7) | 3.3 (3.2-4.4) | 2696.2 (2144.5-3389.6) | 0.5 (0.5-0.5) | 2.7 (2.5-3.1) | 13.2 (10.5-19.0) | 24 (24-24) | 46k (44k-49k) | n=3 | 17.8-28.4 |
| latency | file | 4 | logback async-blocking | 0.8 (0.8-0.8) | 14.0 (10.1-16.6) | 4664.5 (1952.4-6253.9) | 0.6 (0.6-0.6) | 8.5 (8.3-9.6) | 35.5 (23.7-49.1) | 377 (376-377) | 48k (45k-48k) | n=3 | 18.5-30.2 |
| latency | file | 16 | inkwell mapped | 0.3 (0.3-0.3) | 7.8 (6.9-9.0) | 3924.4 (2714.7-4723.8) | 0.2 (0.2-0.3) | 4.0 (3.5-7.0) | 13.0 (11.8-15.1) | 24 (24-24) | 40k (39k-40k) | n=3 | 22.1-26.3 |
| latency | file | 16 | logback async-blocking | 0.4 (0.4-0.5) | 20.2 (16.9-20.3) | 6857.7 (4869.4-7145.1) | 0.4 (0.3-0.4) | 16.1 (12.9-16.7) | 33.1 (30.3-39.4) | 369 (369-370) | 39k (39k-40k) | n=3 | 21.9-26.3 |
| latency | file | 64 | inkwell mapped | 0.3 (0.3-0.3) | 7.9 (7.8-8.2) | 3392.0 (2713.7-6439.2) | 0.3 (0.2-0.3) | 4.2 (3.9-5.6) | 13.3 (11.8-15.7) | 24 (24-24) | 43k (42k-43k) | n=3 | 20.6-25.8 |
| latency | file | 64 | logback async-blocking | 0.7 (0.6-0.7) | 37.2 (23.8-59.2) | 3932.1 (3226.5-9590.9) | 0.6 (0.5-0.6) | 28.5 (18.1-34.7) | 119.6 (97.7-123.0) | 369 (369-369) | 39k (39k-40k) | n=3 | 20.6-24.5 |

Reading: Inkwell's own call costs 0.1 to 0.5 us at the median and 0.9 to 4.2 us at p99, against logback async's 0.4 to 0.7 and 4.0 to 28.5 us. `System.nanoTime` steps by about 42 ns here, so sub-microsecond medians carry that error. At 16 and 64 threads the threads park between calls and wake late, so the achieved rate falls to 39k to 43k per second. That is the harness's schedule slipping, not dropped work: the gate passed on every run.

## Cost of crash safety: mapped ring against heap ring (measured)

Same build, same runs as the final throughput table. The mapped median is between 17% lower and 3% higher than the heap median across the 8 cells (calculated), and the min-max ranges overlap in all 8. So there is **no difference above the noise of this machine**. The mapped ring does show more low outliers (16 threads file: one run at 3.67M, against a heap minimum of 9.08M). Page-fault or writeback stalls are a plausible cause (inferred, not profiled). CPU per line and allocation are the same. Caller latency is the same within the noise (p50 0.1 to 0.6 us both).

## Kill test (measured)

`bench/kill-test.sh 20 8`: a child JVM with 8 threads logs at full speed into the mapped ring and a file sink. Each thread publishes its last returned sequence number to a separate mapped file. The parent kills the child with SIGKILL after 200 to 1,500 ms (exit 137 every time). A second JVM opens the same ring, recovers into a second file and shuts down cleanly. Pass means every sequence number whose call returned is present in either file, with each file in per-thread order (duplicates across the two files allowed).

**20 of 20 passed.** Returned calls per iteration: 0.35M to 17.6M. Recovered records per iteration: 2,649 to 242,340. The test is not vacuous: in every iteration the first file was short of the returned calls (by 2,639 to 229,269 lines) and recovery supplied them, so without recovery all 20 would have failed (calculated from the counts in `bench/results/kill-test.txt`). macOS only; Linux not tested.

## Every lever tried

One change at a time, A/B as two builds alternating run by run (`bench/suite.sh ... "inkwell-a:heap inkwell-b:heap"`), 5 rounds per side, heap ring, discard sink, 2,000,000 timed lines. Numbers are medians with (min-max) in lines per second unless marked cpu (CPU seconds per million lines). Load 1-minute 18 to 45 during these runs. Full rows in `bench/results/lever*.txt`, decisions in `bench/decisions.tsv`.

| # | Lever | Before | After | Verdict | What limited it |
|---|---|---|---|---|---|
| 1 | Stripe count 32 x 4 MiB to 128 x 1 MiB (same 128 MiB) | 64 thr 1.74M (1.00-3.23M); 4 thr 7.43M | 64 thr 0.82M (0.60-0.93M); 4 thr 7.37M | reverted, worse | Smaller stripes fill sooner behind a stalled claimer (measured by the drop) |
| 2 | Stripe choice: thread id & mask instead of a golden-ratio mix | 64 thr 1.27M (0.86-1.73M); 4 thr 7.90M | 64 thr 1.51M (0.96-1.83M); 4 thr 6.98M | reverted, inside the noise | Not the stripe hash |
| 3 | Stripe size 4 MiB to 256 KiB (ring 8 MiB, cache-sized) | 4 thr 7.87M (6.15-8.78M), cpu 0.33; 64 thr 1.17M | 4 thr 7.16M (6.78-8.03M), cpu 0.43; 64 thr 0.71M | reverted, worse | Caller stores are not bound by cache misses into a big ring (the guess from the profile was wrong) |
| 4 | Drainer copies each record into a heap scratch array once and formats from plain array reads | 1 thr 8.55M (7.21-9.10M) | 1 thr 10.09M (9.61-10.95M); 4 and 64 thr inside the noise | kept, +18% at 1 thread | Before: drainer, about 20% of its samples in MemorySegment bounds and session checks. After: drainer layout dispatch and the template loop |
| 5 | Caller encodes into a per-thread 1 KiB scratch, then claim, one copy, commit | 1 thr cpu 0.19 (0.18-0.25) | 1 thr cpu 0.15 (0.14-0.17); throughput medians up, inside the noise; 64 thr not fixed | kept for CPU, -21% CPU per line at 1 thread | Caller-side MemorySegment checks removed. 64 threads still stalled |
| 6 | Callers waiting on a full stripe spin 16 times then park 50 us (was 64 spins, 64 yields, then park 20 us) | 64 thr 1.13M (0.87-1.66M), cpu 4.77 | 64 thr 4.12M (3.00-4.38M), cpu 1.38 | kept, 3.6x at 64 threads | Before: 420k-742k back-off iterations per run by waiters that stayed runnable, starving the one drainer (counted in a throwaway build; starvation inferred). After: still back-pressure on shared stripes |
| 7 | Callers format the whole line into their scratch; the ring holds timestamped text; the drainer only merges and copies | 16 thr 6.30M (2.87-8.41M); 4 thr file 9.12M (8.56-10.65M); 1 thr 10.01M, cpu 0.15 | 16 thr 10.50M (8.84-11.75M); 4 thr file 14.38M (11.63-15.40M); 1 thr 8.27M, cpu 0.24 | kept, +58 to +67% at 4 to 16 threads, worse at 1 thread | Before: the single drainer formatting every line (63% of samples at 1 thread). After: callers format in parallel; one caller alone is slower than one drainer was |

Stop: after lever 7 the next profile targets (the caller's layout op dispatch) looked smaller than the run-to-run noise at this machine load, and the time budget was spent. Lever 7 replaces the design's binary records with text records; the binary build (levers 4 to 6) stays in the final tables as `inkwell binary heap` so the trade is visible.


## Round two

Same harness, same machine, same 2,000,000 timed lines. New in round two: Log4j2 2.24.3 as a competitor (`bench/setup-log4j2`, async loggers over the LMAX Disruptor 3.4.4, every run prints `path=` and refuses to start if the async context and logger are not active), an ordering metric in the gate (share of lines whose timestamp is earlier than the line before it on the sink, and the largest such backward step in ms), and `bench/ab.py`, which prints per cell the two medians, ranges, ordering and an exact two-sided rank-sum p. A lever is called a win or a loss only at p at most 0.05; with 5 runs a side the smallest possible p is 0.008. Round-two A/B runs use the mapped ring (round one used heap).

### Levers 8 and 9 (measured)

| # | Lever | Before | After | Verdict | What limited it |
|---|---|---|---|---|---|
| 8 | Drainer wakes callers parked on a full stripe (per-stripe lock and condition) instead of 50 us timed parks | 64 thr discard 2.10M (1.56-3.41M), cpu 2.68 s/M | 4.73M (2.28-5.75M), cpu 1.30 s/M | kept, not proven: after beat before in 5 of 5 paired rounds, rank-sum p=0.095 (cpu p=0.056); every other cell inside the noise, none worse | still back-pressure: the drainer drained stripes in index order, so a full stripe waited a whole drainer lap |
| 9 | 1 MiB stripes instead of 4 MiB (32 stripes either way, ring 32 MiB instead of 128 MiB) | 64 thr discard 5.30M (4.14-6.73M), file 5.25M (2.35-9.49M); 1 thr file 7.75M (7.36-8.39M) | 64 thr discard 7.37M (7.05-8.35M), file 12.69M (11.29-14.56M); 1 thr file 6.88M (6.08-6.99M) | depends on thread count: +39% and +141% at 64 threads (p=0.008 both), -11% at 1 thread file (p=0.008); 4 and 16 threads inside the noise | 1 thread: the 1 ms ordering window. At about 8M lines/s, 1 ms of records is about 8,000 records of 128 bytes, the whole 1 MiB stripe, so the caller waits for its records to age. Measured: the same 1 MiB build at 1 thread does 6.81M (6.21-7.18M) with the 1 ms window and 8.63M (7.98-9.06M) with 0.25 ms, 5 of 5 pairs |

Sources: `bench/results/r2-lever8-wake-waiters.txt`, `bench/results/r2-lever9-stripe-1mib.txt` (80 of 80 runs passed the gate, 1-minute load 17 to 29). The interrupted first attempt at lever 9 is kept as `r2-lever9-stripe-1mib-interrupted.txt` and not used.

On the final ordering design (task 2 below) the stripe size was measured again at 1 and 64 threads (`bench/results/r2-lever9b-stripe-size-after-merge.txt`, 5 rounds): at 1 thread 1, 2 and 4 MiB are inside the noise of each other (file 7.02M, 6.79M, 6.69M); at 64 threads 1 MiB beats 4 MiB (discard 8.96M against 2.84M, file 9.37M against 5.40M, p=0.008 both) and 2 MiB sits between. So 1 MiB is kept, and the 1-thread cost of small stripes was then removed at its cause by lever 11 (a shorter ordering window) instead of by bigger stripes. Why 4 MiB stripes lose at 64 threads even with the merge is not established (not profiled).

Why round one's lever 1 (128 stripes of 1 MiB) lost and lever 9 won (inferred): round one ran before callers parked (lever 6) and before the drainer woke them (lever 8), so waiters on full stripes spun and yielded and starved the drainer, and 128 stripes meant 128 small stripes each able to fill behind one stalled claimer. Lever 9 keeps 32 stripes and only shortens the drainer's lap: one drainer cycle takes up to 65,536 records, about 8 MiB, so a 128 MiB ring needed about 16 cycles to come back to a stripe and a 32 MiB ring about 4.

### Task 2: ordering under backlog (measured)

The ordering metric is computed by the gate on every run: backward share = lines whose printed millisecond is earlier than the line before them on the sink, over all lines; max step = the largest such backward jump in ms. All rows: mapped ring, 1 MiB stripes, 5 alternating rounds, p from `bench/ab.py`.

| Step | 64 thr discard: share / max step | 64 thr file: share / max step | Throughput | Verdict |
|---|---|---|---|---|
| Before: drain walks stripes in index order, sorts up to 65,536 records per cycle (`b`) | 0.0022% / 289 ms | 0.0025% / 169 ms | | baseline |
| Merge: k-way merge on stripe-head timestamps, binary heap over stripes (`d`) | 0.0130% / 161 ms | 0.0142% / 106 ms | inside the noise in 15 of 16 cells | share **worse** 4x to 6x (p=0.008 at 16 and 64 thr), max step better only with 4 MiB stripes (437 to 293 ms, p=0.032) |
| Merge plus wait for room before the timestamp (`f`) | 0.0068% / 82 ms | 0.0089% / 104 ms | noise | share halved against `d` (p=0.008 at 64 thr discard); superseded |
| Merge plus restamp after every failed claim (`h`) | 0.0063% / 72 ms | 0.0073% / 119 ms | 16 thr file 14.22M to 8.40M (p=0.008) | reverted, slower |
| **Merge plus stamp after the claim (`i`, kept)** | **0.0014% / 24 ms** | **0.0012% / 39 ms** | inside the noise against `b` in all 8 cells | against `b`: max step -92% (p=0.008) and -77% (p=0.016); share -36% (p=0.056) and -52% (p=0.008); at 16 thr share -68% (p=0.008) |

Sources: `bench/results/r2-task2-merge.txt`, `r2-task2-stamp-after-room.txt`, `r2-task2-sort-vs-merge-with-room.txt`, `r2-task2-stamp-after-last-wait.txt`, `r2-task2-stamp-after-claim.txt`, `r2-task2-64stripes-diag.txt`. Every run passed the gate.

What the merge alone showed, and why (measured unless marked):

- **The merge cannot reorder a record that is not in the ring yet.** A throwaway build (`bench/work/diag-merge`) timed every record from its timestamp to its commit. At 64 threads the largest delay of a record whose caller had waited for space on a full stripe equalled the run's max backward step (187/187, 157/158, 284/285 ms in 3 runs). The caller took its timestamp, then waited behind back-pressure. About 700 such records per run, plus 250 to 800 records late by over 1 ms that never waited (descheduled between timestamp and commit; max 69 to 119 ms).
- **The merge's extra backward lines came from two threads sharing a stripe.** Thread X stamps, thread Y stamps later but claims first; the stripe holds Y then X, and a merge must emit a stripe in order. The old drain's 65,536-record sort hid these by re-sorting inside each batch, at the price of a full drainer lap between batches. With 128 stripes (about one thread each) the merge's share fell to 0.0002% against the sort's 0.0014%, max step 13 against 341 ms (p=0.008 both).
- **The fix at the cause: stamp after the claim.** The caller formats the line with a blank date (the date is fixed width, so the size does not depend on it), claims, reads the clock, writes the date into the blank, copies and commits. Claim order inside a stripe is then stamp order, and no caller holds a stamp while it waits. `Ring.claim` stays the blocking claim; the wait-for-room and retry variants were deleted. `PatternLayout.stamp` finds the date positions from the op list (checked on three patterns, including a date after two messages, `scratchpad StampCheck`).
- What is left (inferred from the diag build): callers descheduled in the few instructions between the clock read and the commit, at a 1-minute load of 17 to 30 on 10 cores. No backend can order those without waiting for in-flight records.
- Latent bug removed with the old drain: its sort key packed `(timestamp - start) << 16`, which overflows after 2^47 ns, about 39 hours of uptime (calculated, not demonstrated).

### Levers 10 and 11 (measured)

| # | Lever | Before | After | Verdict | What limited it |
|---|---|---|---|---|---|
| 10 | Message templates compiled once (split at `{}` into UTF-8 parts), cached by hash in a 256-slot table, identity then equals; messages without arguments keep the plain copy | 1 thr caller CPU 0.130 s/M (0.114-0.151); 64 thr discard 7.97M; 16 thr file 7.46M | 0.094 s/M (0.085-0.101); 9.77M; 14.88M | kept: caller CPU -28% (p=0.008, both sinks); those two cells faster (p=0.016); 1-thread lines/s inside the noise | before: about 15% of caller samples on scanning and searching the template each call. After: 1-thread lines/s did not move because the caller now waited about a third of the time on its full stripe (94 ns CPU against about 140 ns wall per call) |
| 11 | Ordering window 1 ms to 0.25 ms | 1 thr discard 7.21M (6.04-7.44M), file 6.55M (4.37-7.27M) | 9.82M (7.44-11.25M), 10.46M (9.60-11.05M) | kept: +36% and +60% (p=0.008 both); 64 thr file flagged -18% (p=0.032) but 8 more rounds gave +5% (p=0.96), 13 rounds together -8% (p=0.17), so noise; 4 thr share 0.0001% to 0.0002-0.0003% (p at most 0.032) | before: 1 ms of records at 7M lines/s is about the whole 1 MiB stripe, so the caller waited for its own records to age. Stamping after the claim leaves only a copy between stamp and commit, so a shorter window loses little order. After: the caller's own CPU (87 ns per call against 92 ns wall, JFR run) |

Sources: `bench/results/r2-lever10-template-cache.txt` (plus a 14-case differential check of rendered messages, byte-identical before and after), `bench/results/r2-lever11-window-250us.txt`, `r2-lever11-window-250us-64file-recheck.txt`.

### Levers 12 to 17 (measured)

The first stop after lever 11 was made on a wrong reading of the clock (logged and superseded in `bench/decisions.tsv`); the loop resumed and stopped when levers 15, 16 and 17 were inside the noise on speed, three in a row. Mapped ring, 5 alternating rounds, all runs passed the gate.

| # | Lever | Before | After | Verdict | What limited it |
|---|---|---|---|---|---|
| 12 | 64 stripes instead of 32 | 64 thr discard 11.00M (9.06-14.78M), file 10.56M | 8.94M (2.96-10.49M), 8.40M | reverted, inside the noise (p at least 0.056, medians lower at 64 thr) | 64 threads stay bound by the machine's CPU; a bigger ring did not help |
| 13 | Drainer idles with 16 spins then 50 us parks instead of spin, yield, 100 us parks | p99.9 at 1 thr 4.6 ms (2.0-4.8) | 2.4 ms (2.0-4.4) | reverted: p99.9 inside the noise in all 4 cells (p at least 0.31), so the drainer's spinning is not why Inkwell's p99.9 is in milliseconds | see the INFO-off control below |
| 14 | Per-thread cache of the line's fixed parts (thread, level, logger, MDC and literals between the date and the message), rendered once per thread, logger, level and layout; one copy per call | 1 thr discard 11.04M (8.92-11.77M), file 9.68M (9.26-11.26M); caller CPU 0.087 s/M | 15.81M (13.09-16.67M), 14.91M (13.68-15.92M); 0.062 s/M | **kept: +43% and +54% at 1 thread (p=0.008), caller CPU -29% and -35% (p=0.008)**, 4 thr file CPU -24% (p=0.048), other cells noise | before: 12 layout ops and 8 small copies per call. After: still the caller (61 ns CPU against 63 ns wall per call) |
| 15 | Long arguments written two digits per step from tables | 1 thr caller CPU 0.061 s/M | 0.064 s/M | reverted, inside the noise | |
| 16 | Line bound computed exactly from the cached fixed parts | 1 thr discard 14.41M | 16.75M | kept as a bug fix, speed inside the noise in every cell | **Bug found (measured):** the old bound assumed each pattern op once, so a pattern repeating `%msg` with a 600-character argument threw `StringIndexOutOfBoundsException` in the caller (scratchpad `BoundCheck`); fixed by this lever |
| 17 | Date text cached per millisecond | 1 thr discard 16.03M | 17.52M | reverted, inside the noise | a throwaway build that never wrote the date bounded the whole date write at 11% of caller CPU (p=0.079), so this could not show |

Sources: `bench/results/r2-lever12-64-stripes.txt`, `r2-lever13-drainer-parks-sooner-latency.txt`, `r2-lever14-line-cache.txt`, `r2-lever15-digit-pairs.txt`, `r2-lever16-exact-bound.txt`, `r2-lever17-ms-date-cache.txt`, `r2-diag-nostamp.txt`. Correctness checks for levers 10 and 14 to 17: a differential run of 50 messages (MDC put, remove and clear, two loggers, WARN and ERROR, a thread rename, 27 edge numbers) byte-identical before and after, and 730 date renderings identical across second and day boundaries.

**Gate bug found and fixed (measured):** the line checker never checked the timestamp text. The no-date diagnostic build wrote 2.4M lines whose 23-byte date was all NUL and passed. The checker now requires `dddd-dd-dd dd:dd:dd,ddd`, `GateControl` seeds a zeroed timestamp (FAIL), and the no-date build now fails with `unparseable=2400000`. A second harness bug hid that failure: problem text with NUL bytes made `run-one.sh`'s `grep` print "Binary file matches" instead of the result; fixed with `grep -a` and by replacing control characters in the problem text. Runs before the fix are not known to be affected: `check-text.sh` checked the exact line shape on a 400-line sample of every build. The final tables below were rerun with the fixed gate.

**INFO-off latency control including Log4j2 (measured, `bench/results/r2-latency-control-level-off.txt`, 3 rounds):** with logging disabled, so no backend does any work, p99.9 response time at 1 thread is 2.05 ms in Inkwell's process, 1.73 ms in logback's and 0.0025 ms in Log4j2's; at 4 threads 3.3, 1.9 and 0.005 ms. The p99.9 gap to Log4j2 is therefore not the cost of a log call. Something in a process with Log4j2 on the classpath and its async context running changes how the harness's calling thread is woken or scheduled; the cause was not found.

### Log4j2 2.24.3 (measured, probe)

A 3-round probe (`bench/results/r2-probe-log4j2.txt`) put Inkwell at 2.2x to 3.2x Log4j2 async in all 8 cells. **Log4j2 async lost exactly one line in 4 of 48 runs at its default 4,096-slot ring** (4 thr file and 64 thr discard; the gate saw one missing sequence number and nothing out of order). Giving `LoggerContext.stop` a 30 s timeout did not change it (2 of 24, `r2-log4j2-stop-timeout-check.txt`); a 262,144-slot ring passed 24 of 24 (`r2-log4j2-bigring-check.txt`). That points at the ring-full path, but 0 of 24 against 4 of 48 is not conclusive, and the cause inside Log4j2 was not traced. Failed runs are excluded from medians and counted in the tables.

### Final throughput, round two (measured)

Final build (`src/main/java`, identical to `bench/work/core-src-after-lever16`): levers 4 to 11, 14 and 16 plus the task-2 ordering design, with the fixed gate. 5 rounds per cell, competitors alternated round by round, 200 runs, 1-minute load 11 to 25. Cells are median (min-max) over runs that passed the gate. Columns as in round one, plus ordering: backward share / max backward step in ms. Log4j2 async runs at its defaults (4,096-slot ring, garbage-free thread-local translator, blocking when full, stopped with a 30 s timeout) with a `FileAppender` using `immediateFlush=false` and buffered I/O; logback `async-blocking-buffered` is the tuned logback.

| mode | sink | threads | competitor | lines/s | caller calls/s | CPU s per M lines | caller B/call | process B/line | backward share / max step ms | runs | load |
|---|---|---|---|---|---|---|---|---|---|---|---|
| throughput | discard | 1 | inkwell heap | 16.12M (14.29M-18.57M) | 16.16M (14.32M-18.65M) | 0.14 (0.11-0.16) | 24 (24-24) | 24 (24-24) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 12.7-23.3 |
| throughput | discard | 1 | inkwell mapped | 16.77M (14.19M-19.17M) | 17.03M (14.43M-19.29M) | 0.12 (0.11-0.16) | 24 (24-24) | 24 (24-24) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 12.7-23.3 |
| throughput | discard | 1 | log4j2 async | 5.24M (4.71M-6.48M) | 5.26M (4.73M-6.51M) | 0.39 (0.31-0.43) | 80 (80-92) | 80 (80-92) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 12.7-23.3 |
| throughput | discard | 1 | logback async-blocking | 4.43M (3.98M-5.34M) | 4.47M (4.01M-5.38M) | 0.37 (0.31-0.42) | 376 (376-400) | 1078 (1078-1102) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 12.7-23.4 |
| throughput | discard | 1 | logback async-blocking-buffered | 5.38M (3.74M-5.43M) | 5.43M (3.75M-5.48M) | 0.30 (0.29-0.38) | 376 (376-400) | 1078 (1078-1102) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 12.7-23.4 |
| throughput | discard | 4 | inkwell heap | 15.74M (15.55M-17.01M) | 15.78M (15.58M-17.06M) | 0.28 (0.26-0.31) | 24 (24-24) | 24 (24-24) | 0.000% (0.000%-0.000%) / 2 (1-4) | n=5 | 12.7-23.4 |
| throughput | discard | 4 | inkwell mapped | 14.82M (11.04M-17.06M) | 15.14M (11.21M-17.45M) | 0.34 (0.28-0.38) | 24 (24-24) | 24 (24-24) | 0.000% (0.000%-0.000%) / 1 (0-2) | n=5 | 12.7-23.4 |
| throughput | discard | 4 | log4j2 async | 4.30M (3.91M-5.12M) | 4.32M (3.92M-5.15M) | 0.88 (0.77-0.92) | 80 (80-104) | 80 (80-104) | 0.003% (0.002%-0.003%) / 3 (2-6) | n=5 | 12.7-23.4 |
| throughput | discard | 4 | logback async-blocking | 4.85M (3.85M-5.18M) | 4.88M (3.89M-5.20M) | 0.52 (0.51-0.55) | 377 (377-378) | 1080 (1079-1080) | 0.061% (0.055%-0.064%) / 7 (3-21) | n=5 | 12.7-23.4 |
| throughput | discard | 4 | logback async-blocking-buffered | 4.62M (4.58M-4.88M) | 4.66M (4.60M-4.89M) | 0.54 (0.51-0.61) | 378 (377-401) | 1081 (1080-1104) | 0.059% (0.055%-0.065%) / 8 (6-29) | n=5 | 12.7-23.4 |
| throughput | discard | 16 | inkwell heap | 12.28M (10.46M-15.21M) | 12.77M (10.48M-15.24M) | 0.38 (0.30-0.47) | 24 (24-24) | 24 (24-24) | 0.001% (0.001%-0.002%) / 9 (5-18) | n=5 | 12.8-22.7 |
| throughput | discard | 16 | inkwell mapped | 14.86M (12.80M-15.66M) | 15.19M (13.02M-16.04M) | 0.46 (0.43-0.50) | 24 (24-24) | 24 (24-24) | 0.001% (0.001%-0.001%) / 12 (5-63) | n=5 | 12.8-22.7 |
| throughput | discard | 16 | log4j2 async | 4.89M (4.59M-5.37M) | 4.91M (4.61M-5.39M) | 0.78 (0.72-0.82) | 82 (80-104) | 82 (80-104) | 0.003% (0.002%-0.003%) / 3 (2-11) | n=4 FAILED 1 | 12.8-23.4 |
| throughput | discard | 16 | logback async-blocking | 5.18M (3.53M-5.24M) | 5.22M (3.56M-5.28M) | 0.54 (0.53-0.63) | 377 (377-402) | 1072 (1071-1097) | 0.331% (0.323%-0.345%) / 8 (5-19) | n=5 | 12.8-22.7 |
| throughput | discard | 16 | logback async-blocking-buffered | 4.89M (4.38M-5.23M) | 4.94M (4.41M-5.26M) | 0.52 (0.48-0.54) | 401 (377-401) | 1095 (1071-1096) | 0.290% (0.258%-0.338%) / 22 (4-47) | n=5 | 12.8-22.7 |
| throughput | discard | 64 | inkwell heap | 11.74M (10.09M-15.61M) | 11.76M (10.10M-15.65M) | 0.49 (0.40-0.52) | 24 (24-24) | 24 (24-24) | 0.001% (0.001%-0.001%) / 21 (9-109) | n=5 | 12.8-22.7 |
| throughput | discard | 64 | inkwell mapped | 14.92M (8.51M-17.28M) | 15.25M (8.61M-17.65M) | 0.48 (0.42-0.60) | 24 (24-24) | 24 (24-24) | 0.001% (0.001%-0.003%) / 63 (25-156) | n=5 | 12.6-22.7 |
| throughput | discard | 64 | log4j2 async | 4.90M (4.48M-5.26M) | 4.92M (4.49M-5.28M) | 0.78 (0.72-0.79) | 80 (80-80) | 80 (80-80) | 0.004% (0.004%-0.006%) / 11 (10-16) | n=5 | 12.6-22.7 |
| throughput | discard | 64 | logback async-blocking | 4.77M (4.11M-5.09M) | 4.81M (4.12M-5.13M) | 0.60 (0.55-0.62) | 376 (376-400) | 1071 (1070-1096) | 1.274% (1.078%-1.417%) / 13 (9-26) | n=5 | 12.8-22.6 |
| throughput | discard | 64 | logback async-blocking-buffered | 4.97M (4.72M-5.14M) | 5.00M (4.77M-5.17M) | 0.58 (0.57-0.67) | 379 (376-400) | 1073 (1070-1094) | 1.312% (1.089%-1.416%) / 9 (7-30) | n=5 | 12.6-22.6 |
| throughput | file | 1 | inkwell heap | 14.32M (13.56M-15.53M) | 14.37M (13.61M-15.59M) | 0.13 (0.13-0.15) | 24 (24-24) | 24 (24-24) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 12.6-22.6 |
| throughput | file | 1 | inkwell mapped | 14.57M (14.20M-15.07M) | 15.19M (14.49M-15.47M) | 0.13 (0.12-0.15) | 24 (24-24) | 24 (24-24) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 11.8-22.6 |
| throughput | file | 1 | log4j2 async | 4.80M (3.92M-4.97M) | 4.83M (3.96M-4.99M) | 0.46 (0.40-0.50) | 80 (80-85) | 80 (80-85) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 11.8-22.6 |
| throughput | file | 1 | logback async-blocking | 0.32M (0.29M-0.35M) | 0.33M (0.29M-0.35M) | 3.09 (2.95-3.41) | 376 (376-376) | 1078 (1078-1078) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 12.6-22.6 |
| throughput | file | 1 | logback async-blocking-buffered | 3.88M (3.49M-4.17M) | 3.91M (3.51M-4.20M) | 0.37 (0.34-0.41) | 376 (376-400) | 1078 (1078-1102) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 11.8-19.5 |
| throughput | file | 4 | inkwell heap | 14.83M (11.66M-16.44M) | 15.31M (11.83M-16.49M) | 0.28 (0.23-0.41) | 24 (24-24) | 24 (24-24) | 0.000% (0.000%-0.000%) / 1 (1-4) | n=5 | 11.8-19.5 |
| throughput | file | 4 | inkwell mapped | 12.34M (12.00M-15.86M) | 12.71M (12.16M-16.66M) | 0.39 (0.30-0.48) | 24 (24-24) | 24 (24-24) | 0.000% (0.000%-0.000%) / 2 (1-4) | n=5 | 12.6-19.5 |
| throughput | file | 4 | log4j2 async | 4.36M (4.13M-4.75M) | 4.55M (4.14M-5.06M) | 0.85 (0.76-0.99) | 80 (80-80) | 80 (80-80) | 0.001% (0.001%-0.004%) / 2 (1-2) | n=4 FAILED 1 | 12.4-19.5 |
| throughput | file | 4 | logback async-blocking | 0.33M (0.30M-0.34M) | 0.33M (0.30M-0.34M) | 3.31 (3.19-3.50) | 377 (377-378) | 1080 (1080-1080) | 0.079% (0.072%-0.082%) / 79 (62-87) | n=5 | 12.6-19.5 |
| throughput | file | 4 | logback async-blocking-buffered | 3.82M (3.31M-4.23M) | 3.85M (3.34M-4.26M) | 0.58 (0.53-0.60) | 377 (377-402) | 1080 (1079-1104) | 0.068% (0.064%-0.069%) / 6 (5-9) | n=5 | 12.9-17.9 |
| throughput | file | 16 | inkwell heap | 14.88M (11.59M-16.76M) | 14.93M (11.77M-16.80M) | 0.41 (0.35-0.45) | 24 (24-24) | 24 (24-24) | 0.002% (0.001%-0.003%) / 22 (6-34) | n=5 | 12.2-17.0 |
| throughput | file | 16 | inkwell mapped | 14.48M (13.62M-16.82M) | 14.79M (14.05M-17.60M) | 0.41 (0.38-0.47) | 24 (24-24) | 24 (24-24) | 0.002% (0.002%-0.002%) / 19 (6-25) | n=5 | 12.2-17.0 |
| throughput | file | 16 | log4j2 async | 4.70M (4.46M-5.11M) | 4.72M (4.49M-5.13M) | 0.85 (0.77-0.92) | 80 (80-80) | 80 (80-80) | 0.002% (0.002%-0.003%) / 8 (2-21) | n=4 FAILED 1 | 11.2-17.9 |
| throughput | file | 16 | logback async-blocking | 0.33M (0.30M-0.34M) | 0.33M (0.30M-0.35M) | 3.30 (3.17-3.46) | 377 (377-378) | 1072 (1072-1073) | 0.382% (0.364%-0.412%) / 67 (46-135) | n=5 | 12.4-17.0 |
| throughput | file | 16 | logback async-blocking-buffered | 4.01M (3.46M-4.07M) | 4.04M (3.48M-4.13M) | 0.57 (0.56-0.67) | 377 (377-378) | 1072 (1072-1072) | 0.386% (0.382%-0.403%) / 7 (4-25) | n=5 | 11.2-16.3 |
| throughput | file | 64 | inkwell heap | 15.35M (11.24M-18.38M) | 15.39M (11.51M-18.44M) | 0.49 (0.46-0.50) | 24 (24-24) | 24 (24-24) | 0.002% (0.001%-0.002%) / 106 (42-174) | n=5 | 11.2-15.6 |
| throughput | file | 64 | inkwell mapped | 12.39M (8.92M-16.08M) | 12.71M (9.09M-16.40M) | 0.62 (0.45-0.70) | 24 (24-24) | 24 (24-24) | 0.002% (0.001%-0.002%) / 69 (41-133) | n=5 | 11.2-15.6 |
| throughput | file | 64 | log4j2 async | 4.38M (4.01M-4.70M) | 4.39M (4.03M-4.72M) | 0.85 (0.83-0.96) | 80 (80-80) | 80 (80-80) | 0.005% (0.003%-0.005%) / 11 (10-14) | n=4 FAILED 1 | 12.7-15.6 |
| throughput | file | 64 | logback async-blocking | 0.33M (0.31M-0.35M) | 0.33M (0.31M-0.35M) | 3.36 (3.19-3.53) | 377 (376-377) | 1072 (1071-1073) | 1.459% (1.336%-1.579%) / 92 (53-177) | n=5 | 11.2-25.1 |
| throughput | file | 64 | logback async-blocking-buffered | 3.94M (3.63M-4.30M) | 3.96M (3.65M-4.33M) | 0.62 (0.61-0.64) | 376 (376-400) | 1071 (1071-1095) | 1.610% (1.258%-1.661%) / 9 (5-71) | n=5 | 11.7-14.9 |

Source: `bench/results/r2-final-throughput.txt`. 196 of 200 runs passed. **All 4 failures are Log4j2 async losing lines** (one line each at 16 thr discard, 4 thr file and 64 thr file; three lines at 16 thr file). The same suite on the lever-11 build, before levers 14 and 16 and the gate fix, is kept as `r2-final-throughput-lever11-build.txt` (Inkwell 1.95x to 3.36x there, 6 Log4j2 failures). Over round two, Log4j2 async at its default ring lost lines in 14 of 128 runs; Inkwell and logback lost none in any run.

Calculated from the table: **Inkwell mapped beats the best competitor in every cell by 2.83x to 3.12x on lines/s, and in every one of the 8 cells every Inkwell run (mapped and heap) is faster than every competitor run.** Discard: 3.12x, 3.06x, 2.87x, 3.00x at 1, 4, 16, 64 threads (best competitor tuned logback at all four; Log4j2 async is 4.30M to 5.24M there). File: 3.04x, 2.83x, 3.08x, 2.83x (best competitor Log4j2 async at all four).

Where Inkwell does not win:

- **Largest backward step at 16 and 64 threads: Log4j2 is better.** Inkwell 9 to 22 ms at 16 threads and 21 to 106 ms at 64, Log4j2 async 3 to 11 ms (one Disruptor sequence orders events by claim). Inkwell's backward share is the lowest or tied lowest in every cell (at most 0.002%; tied with Log4j2 at 16 threads on file), 100x to 1,000x below logback's (0.06% to 1.61%).
- **CPU per line at 64 threads, mapped ring: a tie with tuned logback** (discard 0.48 (0.42-0.60) against 0.58 (0.57-0.67); file 0.62 (0.45-0.70) against 0.62 (0.61-0.64)). Lower than every competitor, with no overlap, in the other cells and for the heap ring at 64 threads.
- Mapped against heap: inside the noise of each other in every cell, as in round one.

What limits each cell now:

- **Inkwell, 1 thread: the calling thread's own CPU (measured, JFR run on the lever-14 build).** 61 to 69 ns of caller CPU per call against 63 to 74 ns of wall time per call; the drainer spends its samples polling for records that have aged past the window. The 1 MiB stripe holds about 0.5 ms of records at 16M lines/s against the 0.25 ms window (calculated), so a faster caller would meet stripe capacity again.
- **Inkwell, 4 and 16 threads: caller CPU and the cores left by other applications (inferred).** JFR at 4 threads: callers 73% of samples, drainer 12%. Caller CPU per call rises from about 60 ns at 1 thread to 200-400 ns at 4 to 16 threads; part of that is callers landing on the 6 slow cores (inferred, not measured).
- **Inkwell, 64 threads: the machine's CPU (measured in a JFR run: 9.6 of 10 cores busy machine-wide).** 64 callers on 10 cores, back-pressure on 32 shared stripes; run-to-run spread 8.5M to 17.3M on discard.
- **Log4j2 async: one consumer thread (inferred from shape).** Flat at 4.3M to 5.2M across 1 to 64 threads and both sinks; 80 bytes allocated per call.
- **logback async: one worker thread or its queue lock (inferred from shape)**, flat at 4.4M to 5.4M on discard; to a file with the default flush per line, one write per line (0.32M to 0.33M).

### Final latency at a fixed rate, round two (measured)

Same set and final build as the throughput table. 50,000 calls per second in total, file sink, 1 s warm-up, 3 s measured, 5 rounds, 100 of 100 runs passed. Microseconds, median (min-max) over rounds. Response time is from the scheduled start (no coordinated omission); service time (svc) is from the actual start of the call to its return.

| mode | sink | threads | competitor | p50 | p99 | p99.9 | svc p50 | svc p99 | svc p99.9 | caller B/call | achieved rate | backward share / max step ms | runs | load |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| latency | file | 1 | inkwell heap | 0.1 (0.1-0.1) | 0.3 (0.2-48643.8) | 2077.8 (1888.6-64788.6) | 0.1 (0.1-0.1) | 0.2 (0.2-0.4) | 1.8 (1.4-2.7) | 24 (24-24) | 50k (49k-50k) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 7.6-15.1 |
| latency | file | 1 | inkwell mapped | 0.1 (0.1-0.1) | 0.3 (0.2-0.5) | 2322.1 (1738.2-4619.2) | 0.1 (0.1-0.1) | 0.2 (0.2-0.4) | 2.0 (1.4-3.0) | 24 (24-24) | 50k (49k-50k) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 7.5-15.6 |
| latency | file | 1 | log4j2 async | 0.8 (0.8-0.9) | 3.1 (2.8-4.0) | 15.8 (14.4-549.3) | 0.8 (0.8-0.9) | 3.0 (2.7-3.4) | 11.9 (10.8-12.8) | 80 (80-80) | 50k (49k-50k) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 7.5-15.2 |
| latency | file | 1 | logback async-blocking | 0.8 (0.7-0.8) | 3.0 (2.8-3.2) | 2210.0 (1234.4-4080.4) | 0.8 (0.7-0.8) | 2.7 (2.5-2.9) | 10.3 (9.4-10.7) | 376 (376-376) | 50k (50k-50k) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 7.3-15.7 |
| latency | file | 1 | logback async-blocking-buffered | 0.8 (0.8-0.8) | 3.6 (2.8-5.0) | 2700.0 (1359.1-4431.7) | 0.8 (0.7-0.8) | 3.2 (2.5-3.4) | 11.6 (10.0-15.7) | 376 (376-376) | 50k (48k-50k) | 0.000% (0.000%-0.000%) / 0 (0-0) | n=5 | 8.1-15.4 |
| latency | file | 4 | inkwell heap | 0.6 (0.6-0.6) | 1.8 (1.5-1.8) | 2148.7 (1705.2-2617.8) | 0.5 (0.5-0.5) | 1.2 (1.1-1.3) | 6.7 (4.3-7.8) | 24 (24-24) | 49k (48k-49k) | 0.001% (0.000%-0.001%) / 1 (0-1) | n=5 | 7.9-14.8 |
| latency | file | 4 | inkwell mapped | 0.6 (0.6-0.7) | 2.0 (1.7-2.4) | 2642.4 (2217.3-3792.4) | 0.5 (0.4-0.5) | 1.5 (1.2-2.0) | 6.5 (5.6-9.6) | 24 (24-24) | 47k (47k-49k) | 0.000% (0.000%-0.001%) / 0 (0-1) | n=5 | 7.8-14.8 |
| latency | file | 4 | log4j2 async | 0.9 (0.8-1.0) | 5.4 (5.0-6.8) | 572.1 (62.3-1656.0) | 0.8 (0.7-0.8) | 4.7 (4.1-5.2) | 19.8 (17.4-24.4) | 80 (80-104) | 49k (48k-49k) | 0.002% (0.002%-0.003%) / 1 (1-5) | n=5 | 7.7-13.7 |
| latency | file | 4 | logback async-blocking | 0.7 (0.6-0.8) | 8.5 (7.8-12.0) | 4660.5 (2666.9-4829.2) | 0.5 (0.5-0.6) | 5.6 (5.2-6.7) | 20.5 (19.8-23.2) | 376 (376-377) | 49k (47k-49k) | 0.007% (0.007%-0.009%) / 5 (1-9) | n=5 | 9.8-14.3 |
| latency | file | 4 | logback async-blocking-buffered | 2.0 (1.8-2.0) | 12.8 (10.1-17.4) | 2598.6 (1516.4-11501.9) | 1.9 (1.6-1.9) | 8.2 (7.6-10.6) | 23.6 (19.9-28.3) | 377 (377-377) | 49k (48k-50k) | 0.008% (0.006%-0.021%) / 2 (1-7) | n=5 | 10.0-13.8 |
| latency | file | 16 | inkwell heap | 0.2 (0.2-0.3) | 6.3 (4.3-7.4) | 2885.9 (2648.8-3126.2) | 0.2 (0.2-0.2) | 2.8 (2.6-4.1) | 13.9 (12.7-16.3) | 24 (24-24) | 35k (35k-35k) | 0.001% (0.000%-0.003%) / 1 (0-1) | n=5 | 9.9-14.0 |
| latency | file | 16 | inkwell mapped | 0.3 (0.2-0.3) | 7.2 (4.8-9.1) | 3960.0 (3169.5-6929.0) | 0.2 (0.2-0.2) | 3.0 (2.3-5.9) | 14.0 (12.7-15.1) | 24 (24-24) | 35k (35k-35k) | 0.000% (0.000%-0.001%) / 0 (0-1) | n=5 | 9.9-13.9 |
| latency | file | 16 | log4j2 async | 1.2 (0.8-1.3) | 18.0 (14.2-21.2) | 437.6 (98.5-956.0) | 1.1 (0.8-1.2) | 15.5 (13.0-17.9) | 72.8 (39.4-90.5) | 80 (80-80) | 32k (32k-33k) | 0.012% (0.005%-0.015%) / 2 (1-5) | n=5 | 9.6-14.3 |
| latency | file | 16 | logback async-blocking | 0.6 (0.5-0.7) | 22.5 (21.3-27.5) | 4218.9 (3513.4-6394.2) | 0.5 (0.5-0.6) | 17.7 (16.5-21.8) | 51.0 (42.7-52.1) | 369 (369-369) | 33k (33k-34k) | 0.043% (0.037%-0.052%) / 4 (2-17) | n=5 | 9.6-14.1 |
| latency | file | 16 | logback async-blocking-buffered | 0.8 (0.7-1.0) | 27.2 (22.2-42.5) | 3080.0 (2795.1-6998.4) | 0.8 (0.6-0.9) | 20.9 (18.8-30.2) | 64.4 (45.4-83.1) | 369 (369-369) | 32k (31k-34k) | 0.034% (0.027%-0.059%) / 3 (2-11) | n=5 | 9.9-14.3 |
| latency | file | 64 | inkwell heap | 0.3 (0.3-0.3) | 9.0 (8.2-9.1) | 2937.7 (2283.7-4919.9) | 0.2 (0.2-0.2) | 4.8 (4.3-5.0) | 18.7 (17.3-19.7) | 24 (24-24) | 39k (39k-40k) | 0.001% (0.001%-0.008%) / 1 (1-3) | n=5 | 8.6-15.8 |
| latency | file | 64 | inkwell mapped | 0.3 (0.2-0.3) | 8.8 (8.2-9.0) | 3092.0 (2138.1-4375.8) | 0.2 (0.2-0.3) | 4.3 (3.8-5.8) | 18.4 (16.1-20.8) | 24 (24-24) | 40k (39k-40k) | 0.001% (0.000%-0.004%) / 2 (0-2) | n=5 | 9.1-16.6 |
| latency | file | 64 | log4j2 async | 2.2 (2.1-2.4) | 41.1 (31.5-54.2) | 2368.9 (771.8-5259.6) | 2.0 (2.0-2.2) | 30.2 (26.4-37.3) | 384.7 (231.9-604.5) | 80 (80-80) | 33k (31k-33k) | 0.019% (0.016%-0.025%) / 2 (2-8) | n=5 | 8.9-17.2 |
| latency | file | 64 | logback async-blocking | 0.9 (0.8-1.0) | 87.8 (46.0-146.4) | 9236.0 (6928.2-16286.5) | 0.8 (0.7-0.9) | 32.4 (22.0-60.1) | 150.8 (139.3-180.1) | 369 (369-369) | 35k (34k-35k) | 0.089% (0.073%-0.128%) / 6 (4-12) | n=5 | 8.0-15.8 |
| latency | file | 64 | logback async-blocking-buffered | 1.3 (1.2-1.4) | 87.5 (62.4-148.4) | 8971.0 (5563.5-11698.3) | 1.2 (1.1-1.2) | 44.3 (37.9-46.3) | 251.9 (189.6-359.4) | 369 (369-369) | 32k (31k-33k) | 0.093% (0.069%-0.118%) / 7 (4-15) | n=5 | 9.1-16.0 |

Source: `bench/results/r2-final-latency.txt` (the same suite on the lever-11 build: `r2-final-latency-lever11-build.txt`).

Reading (calculated from the table):

- **p50, p99 and every service-time column: Inkwell is lowest in every cell.** p99 response 0.3 to 9.0 us against Log4j2 async's 3.1 to 41.1 us and logback's 3.0 to 87.8 us; service p99.9 1.8 to 18.7 us against 11.9 to 384.7 us.
- **p99.9 response time: Inkwell loses to Log4j2 async at 1, 4 and 16 threads** (2.1 to 4.0 ms against 0.016, 0.57 and 0.44 ms) and ties it at 64 threads (2.9 to 3.1 ms against 2.4 ms, ranges overlap). Against logback it ties at 1 thread and wins at 4 to 64. The INFO-off control (`r2-latency-control-level-off.txt`) shows the same gap with logging disabled: 2.05 ms in Inkwell's process, 1.73 ms in logback's and 0.0025 ms in Log4j2's at 1 thread. So the millisecond tail is the calling thread not running on time in those processes, not the log call; lever 13 ruled out Inkwell's drainer spinning as the cause; the real cause was not found.
- Achieved rate at 16 and 64 threads is 33k to 40k per second for every backend: the harness's threads wake late from their parks between calls; the gate passed on every run.

### Kill test, round two (measured)

`bench/kill-test.sh 20 8` on the final build: **20 of 20 passed** (`bench/results/r2-kill-test.txt`). SIGKILL after 241 to 1,422 ms, exit 137 every time. Returned calls per iteration 0.84M to 22.1M; the first file was short of the returned calls in every iteration (by 3,346 to 101,205 lines) and recovery supplied 3,346 to 170,603 records, so without recovery all 20 would have failed (calculated).

**Harness bug found (measured):** the first attempt on the final build stopped after 4 passing iterations with `OutOfMemoryError: Required array size too large` in `KillTest.check`, which read each output file into one string. The faster build wrote over 2 GiB in 1.4 s. The checker now streams both files and ignores a trailing partial line; seeded faults (a missing returned line, lines out of order in the recovery file) still fail it and a line recovered in the second file passes (scratchpad `KillCheckControl`). The lever-11 build's 20 of 20 pass is kept in `r2-kill-test-lever11-build.txt`. `bench/work/kill` was deleted as briefed after each kill-test run (20 GB, 7.3 GB and 21 GB).

## Design findings beyond the numbers

- **Bug found by the gate (fixed):** with the claim rule "space up to clean + stripe size", an exactly full stripe let the drainer read the slot at the tail, which still held the previous lap's record. The run re-emitted a stale line and then hung. Fixed by keeping one 8-byte slot free (`Ring.claim`).
- **The design's claim protocol was changed (inferred, not demonstrated by a failing run):** a compare-and-set on the record's length field can succeed on a stale tail hint after the stripe wraps a full lap, because a zeroed slot looks free. Inkwell claims with a compare-and-set on a 64-bit stripe tail, then writes a negative length as the claimed marker. Recovery walks from head to the persisted tail and skips any zero header by scanning to the next non-zero word. That is safe because a claimer writes nothing before its marker.
- **Callers that share a stripe block each other** when one is descheduled between claim and commit. This is the design's third hazard, and at 64 threads it is the measured limiter.
- **Round two, timestamp semantics changed:** the caller now reads the clock after it has claimed space in the ring, not on entry to the call. Under back-pressure the printed time is when the record got into the ring, so a caller that waited 200 ms on a full stripe prints the later time. This is what removed most of the large backward steps (task 2).
- **Round two, the merge exposed shared-stripe inversions:** a time-ordered drain must still emit a stripe in claim order, so two threads that stamp in one order and claim in the other produce a backward line. The old 65,536-record sort hid these and created a whole drainer lap of disorder instead. Stamping after the claim removes the cause.
- **Round two, latent bug removed (calculated, never triggered):** the old drain's sort key `(timestamp - start) << 16` overflows after 2^47 ns, about 39 hours of uptime.
- **Round two, open bug (inferred from code, not run):** a record larger than a stripe (1 MiB of formatted text) can never be claimed; `Ring.claim` loops forever. Not fixed.
- **Round two, bug fixed (measured):** the line bound assumed each pattern op once, so a pattern that repeats `%msg` with a long argument threw `StringIndexOutOfBoundsException` in the calling thread. Fixed by lever 16.
- **Round two, gate bug fixed (measured):** the gate did not check the timestamp text, so lines with a zeroed date passed; it now requires the exact date shape on every line, and a seeded case proves it fails.
- **Round two, recovery order:** `Recovery.emit` replays the ring stripe by stripe, so recovered lines are in per-thread order but not merged by time across stripes (by reading, not measured).
- **Round two, Log4j2 async lost lines in 14 of 128 runs** at its default 4,096-slot ring (one line in 13 runs, three in one): 2 of 24 in the probe with `stop()`, 12 of 104 with a 30 s stop timeout; 0 of 24 with a 262,144-slot ring, and 0 of 80 latency runs at 50,000 lines per second. That points at the ring-full path; not traced inside Log4j2.
- **Per-thread scratch (lever 5) and per-thread formatting (lever 7) are per-thread state on the hot path,** 1 KiB per thread. That goes against the design's goal 7 (virtual threads). A million virtual threads would hold about 1 GiB of scratch (calculated). Not measured with virtual threads.

## How to rerun

All from the repository root. Each run is one JVM. `bench/run-one.sh <backend> <variant> <mode> <sink> <threads> [-D...]` prints one `RESULT` line with the load.

```
bench/build.sh
BUILD_OUT=$PWD/bench/out/a bench/build.sh
CORE_SRC=$PWD/bench/work/core-src-after-lever6 BUILD_OUT=$PWD/bench/out/binary bench/build.sh
bench/check-text.sh
java -cp bench/out/main/bench:bench/lib/slf4j-api-2.0.20.jar bench.GateControl
bench/suite.sh 5 throughput bench/results/final-throughput.txt "1 4 16 64" "discard file" "logback:sync logback:async-blocking logback:async-blocking-buffered logback:async-lossy inkwell:heap inkwell:mapped inkwell-binary:heap" -Dbench.warm=400000 -Dbench.lines=2000000 -Dbench.timeoutSeconds=90
bench/suite.sh 5 latency bench/results/final-latency.txt "1 4 16 64" "file" "logback:sync logback:async-blocking logback:async-lossy inkwell:heap inkwell:mapped inkwell-binary:heap" -Dbench.rate=50000 -Dbench.warmSeconds=1 -Dbench.seconds=3 -Dbench.timeoutSeconds=60
bench/suite.sh 3 latency bench/results/service-time.txt "1 4 16 64" "file" "logback:async-blocking inkwell:mapped" -Dbench.rate=50000 -Dbench.warmSeconds=1 -Dbench.seconds=3
bench/suite.sh 2 latency bench/results/control-level-off.txt "1 64" "file" "logback:async-blocking inkwell:mapped" -Dbench.level=off -Dbench.rate=50000 -Dbench.warmSeconds=1 -Dbench.seconds=3
bench/kill-test.sh 20 8
python3 bench/summarize.py bench/results/final-throughput.txt
bench/profile.sh inkwell heap discard 4 -Dbench.warm=400000 -Dbench.lines=4000000
```

Round two (the final build is `src/main/java`; snapshots per step are in `bench/work/core-src-*`, e.g. `core-src-after-lever8`, `core-src-lever9-1mib`, `core-src-merge-1mib`, `core-src-merge-stamp-after-claim`, `core-src-after-lever10`, `core-src-after-lever11`, `core-src-after-lever14`, `core-src-after-lever16`):

```
bench/build.sh && bench/check-text.sh && java -cp bench/out/main/bench:bench/lib/slf4j-api-2.0.20.jar bench.GateControl
bench/suite.sh 5 throughput bench/results/r2-final-throughput.txt "1 4 16 64" "discard file" "logback:async-blocking logback:async-blocking-buffered log4j2:async inkwell:mapped inkwell:heap" -Dbench.warm=400000 -Dbench.lines=2000000 -Dbench.timeoutSeconds=90
bench/suite.sh 5 latency bench/results/r2-final-latency.txt "1 4 16 64" "file" "logback:async-blocking logback:async-blocking-buffered log4j2:async inkwell:mapped inkwell:heap" -Dbench.rate=50000 -Dbench.warmSeconds=1 -Dbench.seconds=3 -Dbench.timeoutSeconds=60
bench/kill-test.sh 20 8 && rm -rf bench/work/kill
python3 bench/summarize.py bench/results/r2-final-throughput.txt
CORE_SRC=$PWD/bench/work/core-src-after-lever16 BUILD_OUT=$PWD/bench/out/a bench/build.sh && BUILD_OUT=$PWD/bench/out/b bench/build.sh
bench/suite.sh 5 throughput bench/results/<name>.txt "1 4 16 64" "discard file" "inkwell-a:mapped inkwell-b:mapped" -Dbench.warm=400000 -Dbench.lines=2000000 -Dbench.timeoutSeconds=90
python3 bench/ab.py bench/results/<name>.txt [lines_per_s|caller_cpu_s_per_M|backward_share_pct|max_backward_ms]
bench/profile.sh inkwell mapped file 4 -Dbench.warm=400000 -Dbench.lines=4000000
```

A lever A/B (round one): build the base into `bench/out/a` and the change into `bench/out/b`, then `bench/suite.sh 5 throughput bench/results/<name>.txt "1 4 64" "discard" "inkwell-a:heap inkwell-b:heap" -Dbench.warm=400000 -Dbench.lines=2000000`. Source snapshots after each kept lever are in `bench/work/core-src-after-lever{4,5,6,7}`.

## Not verified or skipped

- Linux: no run at all. Durability of the mapped pages after SIGKILL is shown on macOS only.
- Log4j2 (round two): only async loggers at defaults were measured, with one larger-ring check. Not tuned further (wait strategy, ring size for speed, `AsyncAppender` instead of async loggers, a `RandomAccessFile` appender). Its sync variant is text-checked but not in the tables. The cause of its lost lines was not traced.
- Round two latency: file sink only, as in round one; no INFO-off control was rerun.
- Round two levers: stopped when levers 15, 16 and 17 were inside the noise, three in a row. JFR attributes 15% to 28% of caller samples to `PatternLayout.stamp`, but removing the date write entirely moved caller CPU by only 11% (not significant), so that attribution is imprecise. Best next idea: the p99.9 gap to Log4j2, which the INFO-off control shows is in the process environment, not the log call.
- Round two: why 4 MiB stripes lose to 1 MiB at 64 threads even with the merge is not established.
- Round two: virtual threads, very long messages and the shorter 0.25 ms ordering window under heavy preemption were not tested beyond the gate runs above.
- The end-to-end service benchmark from the design (a Spring Boot service with PostgreSQL) was not run. Every number here is a logging microbenchmark through the SLF4J API.
- Virtual threads, throwables, markers, more than two arguments, non-ASCII text and very long messages: implemented on simple paths, not benchmarked, not checked by the gate.
- CRC on records, the dictionary, the `DROP` overload policies, counters, the clock's drift correction, rotation, JSON and stdout sinks: skipped (stdout sink exists, not measured).
- Placing the ring on a memory-backed volume, and `force()`: not measured.
- No hardware counters: the cache-miss and starvation explanations are inferences from A/B results and JFR samples, not counter readings.
- Round one's hillclimb stopped on the time budget. Its suggested next lever (drainer wakes waiting callers) became round two's lever 8.
- Kill test: 20 iterations, 8 threads. The design asks for thousands.
- The `this.` field rule and the other code rules were applied by hand. A heuristic scan was too noisy to serve as proof.

