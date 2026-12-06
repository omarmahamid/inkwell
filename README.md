# Inkwell

An SLF4J 2 logging backend built for throughput. Each calling thread formats its own line and places it in shared memory without a lock; one background thread merges the lines by time and writes them out. The shared memory can be a memory-mapped file, so lines that were accepted but not yet written survive a killed process.

**Status: prototype.** It is measured on one laptop running macOS. It has not been run on Linux, and it lacks features a production backend needs (see [Limits](#limits)).

## Measured

Lines per second, end to end, median of 3 rounds (range). Same message, same pattern and byte-identical output for every backend, all called through `org.slf4j.Logger`. Every run is checked: all lines present, each thread's lines in order.

| Sink | Threads | Inkwell, mapped ring | Log4j2 2.24.3 async | Logback 1.6.5 async, buffered |
|---|---|---|---|---|
| discard | 1 | 16.83M (16.33-18.43) | 5.02M | 4.51M |
| discard | 4 | 16.91M (14.59-17.83) | 4.95M | 5.19M |
| discard | 64 | 11.68M (9.43-14.26) | 5.40M | 4.89M |
| file | 1 | 13.74M (13.25-14.31) | 4.53M | 3.76M |
| file | 4 | 12.80M (12.64-13.77) | 4.79M | 3.57M |
| file | 64 | 15.65M (13.79-16.68) | 5.02M | 3.68M |

JDK 25, a 10-core Apple laptop under other load (1-minute load 13 to 15). Logback is set to never drop (`queueSize` 8192, `discardingThreshold` 0, `immediateFlush` false). Log4j2 runs all loggers asynchronous at its defaults.

Where Inkwell loses in the full run: p99.9 call latency against Log4j2 at 1 to 16 threads, and the largest out-of-order timestamp step at 16 and 64 threads. Method, every table, every change tried and everything not verified are in [docs/benchmarks.md](docs/benchmarks.md).

## Use

Requires Java 25. Put Inkwell on the classpath as the only SLF4J provider.

```xml
<dependency>
    <groupId>io.github.omarmahamid</groupId>
    <artifactId>inkwell</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

Configure it before the first logger is created:

```java
Inkwell.configure(InkwellConfig.builder()
        .ring(RingKind.MAPPED)
        .ringFile(Path.of("/var/run/app/inkwell-ring.bin"))
        .sink(Sinks.stdout())
        .pattern("%d{ISO8601} [%thread] %-5level %logger %X - %msg%n")
        .build());
```

Or with system properties and no code:

| Property | Default | Meaning |
|---|---|---|
| `inkwell.ring` | `heap` | `heap` or `mapped` |
| `inkwell.file` | none | ring file, required for `mapped` |
| `inkwell.sink` | `stdout` | `stdout`, `discard` or `file:<path>` |
| `inkwell.stripes` | next power of two at or above 2 x cores | number of stripes |
| `inkwell.stripeBytes` | 1048576 | bytes per stripe |
| `inkwell.windowNanos` | 250000 | how long a line is held back so lines from other threads can be ordered before it |

## How it works

1. The calling thread formats the full text line into a private buffer.
2. It reserves space in one stripe of the ring with a single compare-and-set.
3. It reads the clock, writes the timestamp, copies the line into the stripe and marks it committed.
4. The drainer thread repeatedly takes the committed line with the smallest timestamp across all stripes, batches the bytes and writes them to the sink.
5. When a stripe is full the caller waits for the drainer. No line is dropped.
6. On start, a mapped ring left by a killed process is read and its committed lines are written out first.

[docs/architecture.md](docs/architecture.md) is the original design. It predates the measurements: it describes binary records formatted by the drainer, which measured slower than the text records used now.

## Build

```
mvn verify
```

Benchmarks:

```
bench/fetch-libs.sh
bench/build.sh
bench/check-text.sh
bench/suite.sh 3 throughput bench/results/my-run.txt "1 4 64" "discard file" "logback:async-blocking-buffered log4j2:async inkwell:mapped" -Dbench.warm=400000 -Dbench.lines=2000000
python3 bench/summarize.py bench/results/my-run.txt
```

## Limits

- Not run on Linux. Crash recovery is shown on macOS only, over 20 kill tests.
- A single line larger than one stripe blocks its caller forever.
- No file rotation, no JSON output, no drop policy, no checksums on records.
- Virtual threads, exceptions, markers and very long messages are not benchmarked.
- The timestamp is taken when the line enters the ring, so a caller that waited for space prints the later time.
- After a crash, delivery is at least once: a line can appear twice.

## License

Apache License 2.0.
